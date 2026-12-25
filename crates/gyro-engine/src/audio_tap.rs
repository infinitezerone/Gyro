//! Demuxer audio packet tap queue and standalone FFmpeg codec decoder.
//!
//! Receives read-only compressed audio packets pushed by `mpv_set_audio_packet_tap`,
//! buffers them in a bounded non-blocking queue, and decodes them to 16kHz mono s16le
//! PCM chunks on the consumer thread using the FFmpeg codec helpers in `c/ffmpeg_audio_stream.c`.

#![cfg_attr(not(gyro_ffmpeg_stream), allow(dead_code, unused_imports))]

use std::collections::{HashMap, VecDeque};
use std::ffi::c_void;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::time::Duration;

/// Decoded PCM16 chunk or end-of-stream marker returned by [`read_tap`].
pub enum ReadChunk {
    Samples {
        pcm_le: Vec<u8>,
        start_ms: i64,
        end_ms: i64,
    },
    Eof,
}

#[cfg(gyro_ffmpeg_stream)]
use crate::mpv::{
    self, MpvAudioTapPacket, MPV_AUDIO_TAP_EVENT_EOF, MPV_AUDIO_TAP_EVENT_PACKET,
    MPV_AUDIO_TAP_EVENT_RESET,
};

pub const MAX_QUEUED_BYTES: usize = 16 * 1024 * 1024;
pub const MAX_QUEUED_PACKETS: usize = 4096;
pub const TARGET_SAMPLE_RATE_HZ: i64 = 16_000;
const WAIT_POLL_TIMEOUT: Duration = Duration::from_millis(200);

#[cfg(gyro_ffmpeg_stream)]
extern "C" {
    fn gyro_tap_clone_codecpar(src_ptr: *const c_void) -> *mut c_void;
    fn gyro_tap_free_codecpar(par_ptr: *mut c_void);
    fn gyro_tap_dec_create(
        codec_id: i32,
        codec_name: *const std::ffi::c_char,
        lav_codecpar_ptr: *const c_void,
        extradata: *const u8,
        extradata_size: i32,
        sample_rate: i32,
        channels: i32,
        block_align: i32,
        err_buf: *mut std::ffi::c_char,
        err_cap: usize,
    ) -> *mut c_void;
    fn gyro_tap_dec_drain_pcm(
        dec_ptr: *mut c_void,
        out_buf: *mut i16,
        max_samples: i32,
        out_start_ms: *mut i64,
        out_end_ms: *mut i64,
    ) -> i32;
    fn gyro_tap_dec_decode(
        dec_ptr: *mut c_void,
        data: *const u8,
        size: usize,
        pts_sec: f64,
        duration_sec: f64,
        out_buf: *mut i16,
        max_samples: i32,
        out_start_ms: *mut i64,
        out_end_ms: *mut i64,
        err_buf: *mut std::ffi::c_char,
        err_cap: usize,
    ) -> i32;
    fn gyro_tap_dec_flush(dec_ptr: *mut c_void);
    fn gyro_tap_dec_destroy(dec_ptr: *mut c_void);
}

/// Owned wrapper around a cloned `AVCodecParameters*`.
struct ClonedCodecPar(*mut c_void);

unsafe impl Send for ClonedCodecPar {}
unsafe impl Sync for ClonedCodecPar {}

impl Drop for ClonedCodecPar {
    fn drop(&mut self) {
        if !self.0.is_null() {
            #[cfg(gyro_ffmpeg_stream)]
            unsafe {
                gyro_tap_free_codecpar(self.0);
            }
            self.0 = std::ptr::null_mut();
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TapCodecKey {
    pub stream_index: i32,
    pub codec_id: i32,
    pub codec_name: String,
    pub sample_rate: i32,
    pub channels: i32,
    pub block_align: i32,
    pub extradata: Vec<u8>,
}

pub struct TapPacket {
    pub key: TapCodecKey,
    lav_codecpar: Option<Arc<ClonedCodecPar>>,
    pub pts_sec: f64,
    pub duration_sec: f64,
    pub data: Vec<u8>,
}

impl TapPacket {
    pub fn from_raw_fields(
        key: TapCodecKey,
        pts_sec: f64,
        duration_sec: f64,
        data: Vec<u8>,
    ) -> Self {
        Self {
            key,
            lav_codecpar: None,
            pts_sec,
            duration_sec,
            data,
        }
    }
}

pub enum TapPop {
    Reset { generation: u64 },
    Packet(TapPacket),
    NeedReplay,
    Eof,
    Cancelled,
    Empty,
}

/// Bounded non-blocking packet queue shared between `mpv`'s demuxer callback and the reader thread.
pub struct TapQueue {
    packets: VecDeque<TapPacket>,
    queued_bytes: usize,
    max_bytes: usize,
    max_packets: usize,
    generation: u64,
    needs_flush: bool,
    ignore_next_reset: bool,
    tail_dropped: bool,
    min_pts_sec: f64,
    eof: bool,
    cancelled: bool,
    closed: bool,
    dropped_packets: u64,
    cached_codec_key: Option<TapCodecKey>,
    cached_raw_codecpar: usize,
    cached_codecpar: Option<Arc<ClonedCodecPar>>,
}

impl TapQueue {
    pub fn new(max_bytes: usize, max_packets: usize) -> Self {
        Self {
            packets: VecDeque::new(),
            queued_bytes: 0,
            max_bytes: max_bytes.max(1),
            max_packets: max_packets.max(1),
            generation: 0,
            needs_flush: false,
            ignore_next_reset: false,
            tail_dropped: false,
            min_pts_sec: 0.0,
            eof: false,
            cancelled: false,
            closed: false,
            dropped_packets: 0,
            cached_codec_key: None,
            cached_raw_codecpar: 0,
            cached_codecpar: None,
        }
    }

    pub fn prepare_attach(&mut self, start_ms: i64) {
        self.packets.clear();
        self.queued_bytes = 0;
        self.eof = false;
        self.tail_dropped = false;
        self.needs_flush = false;
        self.min_pts_sec = ((start_ms - 1000).max(0) as f64) / 1000.0;
        self.ignore_next_reset = true;
    }

    /// Reuses a single cloned `AVCodecParameters` per `(key, raw_ptr)` instead of allocating
    /// and copying on every compressed audio packet (~46x/sec for 48kHz AAC).
    fn resolve_or_cache_codecpar(
        &mut self,
        key: &TapCodecKey,
        raw_ptr: usize,
        clone_fn: impl FnOnce() -> Option<ClonedCodecPar>,
    ) -> Option<Arc<ClonedCodecPar>> {
        if raw_ptr == 0 {
            return None;
        }
        if self.cached_raw_codecpar == raw_ptr && self.cached_codec_key.as_ref() == Some(key) {
            if let Some(ref cached) = self.cached_codecpar {
                return Some(Arc::clone(cached));
            }
        }
        let cloned = Arc::new(clone_fn()?);
        self.cached_codec_key = Some(key.clone());
        self.cached_raw_codecpar = raw_ptr;
        self.cached_codecpar = Some(Arc::clone(&cloned));
        Some(cloned)
    }

    /// Enqueues a compressed packet without blocking. When the queue exceeds capacity,
    /// the tail is dropped and `NeedReplay` is requested after draining so `mpv`'s
    /// demuxer cache replay never discards the audio right at the playhead.
    pub fn push_packet(&mut self, pkt: TapPacket) {
        if self.closed || self.cancelled {
            return;
        }
        if self.min_pts_sec > 0.0 && pkt.pts_sec.is_finite() && pkt.pts_sec + 1.0 < self.min_pts_sec
        {
            return;
        }
        let pkt_len = pkt.data.len();
        if pkt_len > self.max_bytes {
            self.dropped_packets = self.dropped_packets.saturating_add(1);
            return;
        }
        if self.tail_dropped
            || self.packets.len() >= self.max_packets
            || self.queued_bytes.saturating_add(pkt_len) > self.max_bytes
        {
            self.tail_dropped = true;
            self.dropped_packets = self.dropped_packets.saturating_add(1);
            return;
        }
        self.queued_bytes = self.queued_bytes.saturating_add(pkt_len);
        self.eof = false;
        self.packets.push_back(pkt);
    }

    /// Clears pending packets, bumps the generation counter, and schedules a decoder flush
    /// unless this reset was triggered by our own `prepare_attach` call.
    pub fn reset(&mut self) {
        self.packets.clear();
        self.queued_bytes = 0;
        self.eof = false;
        self.tail_dropped = false;
        self.generation = self.generation.wrapping_add(1);
        self.cached_codec_key = None;
        self.cached_raw_codecpar = 0;
        self.cached_codecpar = None;
        if self.ignore_next_reset {
            self.ignore_next_reset = false;
            self.needs_flush = false;
        } else {
            self.min_pts_sec = 0.0;
            self.needs_flush = true;
        }
    }

    pub fn mark_eof(&mut self) {
        if !self.tail_dropped {
            self.eof = true;
        }
    }

    pub fn cancel(&mut self) {
        self.cancelled = true;
    }

    pub fn close(&mut self) {
        self.cancelled = true;
        self.closed = true;
        self.packets.clear();
        self.queued_bytes = 0;
        self.cached_codec_key = None;
        self.cached_raw_codecpar = 0;
        self.cached_codecpar = None;
    }

    pub fn try_pop(&mut self) -> TapPop {
        if self.cancelled || self.closed {
            return TapPop::Cancelled;
        }
        if self.needs_flush {
            self.needs_flush = false;
            return TapPop::Reset {
                generation: self.generation,
            };
        }
        if let Some(pkt) = self.packets.pop_front() {
            self.queued_bytes = self.queued_bytes.saturating_sub(pkt.data.len());
            return TapPop::Packet(pkt);
        }
        if self.tail_dropped {
            self.tail_dropped = false;
            return TapPop::NeedReplay;
        }
        if self.eof {
            return TapPop::Eof;
        }
        TapPop::Empty
    }

    pub fn queued_packets(&self) -> usize {
        self.packets.len()
    }

    pub fn queued_bytes(&self) -> usize {
        self.queued_bytes
    }

    pub fn generation(&self) -> u64 {
        self.generation
    }

    pub fn dropped_packets(&self) -> u64 {
        self.dropped_packets
    }
}

/// Trims samples earlier than `discard_before_ms` from a 16kHz mono s16 chunk.
/// Returns `Some((trimmed_samples, adjusted_start_ms, adjusted_end_ms, remaining_discard_ms))`
/// or `None` if the entire chunk fell before `discard_before_ms`.
pub fn trim_before_ms(
    samples: &[i16],
    start_ms: i64,
    end_ms: i64,
    discard_before_ms: i64,
) -> Option<(&[i16], i64, i64, i64)> {
    if samples.is_empty() {
        return None;
    }
    if discard_before_ms <= 0 {
        return Some((samples, start_ms, end_ms, 0));
    }
    let dur_ms = (samples.len() as i64 * 1000) / TARGET_SAMPLE_RATE_HZ;
    let computed_end = end_ms.max(start_ms + dur_ms.max(1));
    if computed_end <= discard_before_ms {
        return None;
    }
    if start_ms >= discard_before_ms {
        return Some((samples, start_ms, computed_end, 0));
    }
    let skip_ms = discard_before_ms - start_ms;
    let skip_samples = ((skip_ms * TARGET_SAMPLE_RATE_HZ) / 1000) as usize;
    if skip_samples >= samples.len() {
        return None;
    }
    let kept = &samples[skip_samples..];
    let kept_dur_ms = (kept.len() as i64 * 1000) / TARGET_SAMPLE_RATE_HZ;
    Some((
        kept,
        discard_before_ms,
        discard_before_ms + kept_dur_ms.max(1),
        0,
    ))
}

struct TapDecoderState {
    raw_dec: *mut c_void,
    codec_key: Option<TapCodecKey>,
    discard_before_ms: i64,
    last_emitted_end_ms: i64,
    decoder_flushed_for_eof: bool,
}

unsafe impl Send for TapDecoderState {}

impl TapDecoderState {
    fn new(discard_before_ms: i64) -> Self {
        let start = discard_before_ms.max(0);
        Self {
            raw_dec: std::ptr::null_mut(),
            codec_key: None,
            discard_before_ms: start,
            last_emitted_end_ms: start,
            decoder_flushed_for_eof: false,
        }
    }

    fn flush(&mut self) {
        if !self.raw_dec.is_null() {
            #[cfg(gyro_ffmpeg_stream)]
            unsafe {
                gyro_tap_dec_flush(self.raw_dec);
            }
        }
        self.decoder_flushed_for_eof = false;
    }

    fn destroy(&mut self) {
        if !self.raw_dec.is_null() {
            #[cfg(gyro_ffmpeg_stream)]
            unsafe {
                gyro_tap_dec_destroy(self.raw_dec);
            }
            self.raw_dec = std::ptr::null_mut();
        }
        self.codec_key = None;
        self.decoder_flushed_for_eof = false;
    }
}

impl Drop for TapDecoderState {
    fn drop(&mut self) {
        self.destroy();
    }
}

struct TapSession {
    queue: Mutex<TapQueue>,
    cv: Condvar,
    decoder: Mutex<TapDecoderState>,
}

struct ActiveTapRegistration {
    handle: i64,
    mpvp: usize,
    raw_session: *const TapSession,
}

unsafe impl Send for ActiveTapRegistration {}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static TAPS: OnceLock<Mutex<HashMap<i64, Arc<TapSession>>>> = OnceLock::new();
static ACTIVE_TAP: OnceLock<Mutex<Option<ActiveTapRegistration>>> = OnceLock::new();

fn taps_map() -> &'static Mutex<HashMap<i64, Arc<TapSession>>> {
    TAPS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn active_tap_slot() -> &'static Mutex<Option<ActiveTapRegistration>> {
    ACTIVE_TAP.get_or_init(|| Mutex::new(None))
}

fn get_session(handle: i64) -> Option<Arc<TapSession>> {
    taps_map().lock().ok()?.get(&handle).cloned()
}

fn samples_to_le_bytes(samples: &[i16]) -> Vec<u8> {
    let mut out = Vec::with_capacity(samples.len() * 2);
    for &s in samples {
        out.extend_from_slice(&s.to_le_bytes());
    }
    out
}

#[cfg(gyro_ffmpeg_stream)]
unsafe extern "C" fn mpv_tap_trampoline(userdata: *mut c_void, pkt_ptr: *const MpvAudioTapPacket) {
    if userdata.is_null() || pkt_ptr.is_null() {
        return;
    }
    let session = &*(userdata as *const TapSession);
    let pkt = &*pkt_ptr;
    let Ok(mut q) = session.queue.lock() else {
        return;
    };
    match pkt.event {
        MPV_AUDIO_TAP_EVENT_PACKET => {
            if pkt.data.is_null() || pkt.size == 0 {
                return;
            }
            let codec_name = if pkt.codec_name.is_null() {
                String::new()
            } else {
                std::ffi::CStr::from_ptr(pkt.codec_name)
                    .to_string_lossy()
                    .into_owned()
            };
            let extradata = if !pkt.extradata.is_null() && pkt.extradata_size > 0 {
                std::slice::from_raw_parts(pkt.extradata, pkt.extradata_size as usize).to_vec()
            } else {
                Vec::new()
            };
            let data = std::slice::from_raw_parts(pkt.data, pkt.size).to_vec();
            let key = TapCodecKey {
                stream_index: pkt.stream_index,
                codec_id: pkt.codec_id,
                codec_name,
                sample_rate: pkt.sample_rate,
                channels: pkt.channels,
                block_align: pkt.block_align,
                extradata,
            };
            let cloned_par = q.resolve_or_cache_codecpar(&key, pkt.lav_codecpar as usize, || {
                let p = gyro_tap_clone_codecpar(pkt.lav_codecpar);
                if p.is_null() {
                    None
                } else {
                    Some(ClonedCodecPar(p))
                }
            });
            q.push_packet(TapPacket {
                key,
                lav_codecpar: cloned_par,
                pts_sec: pkt.pts,
                duration_sec: pkt.duration,
                data,
            });
            session.cv.notify_one();
        }
        MPV_AUDIO_TAP_EVENT_RESET => {
            q.reset();
            session.cv.notify_one();
        }
        MPV_AUDIO_TAP_EVENT_EOF => {
            q.mark_eof();
            session.cv.notify_one();
        }
        _ => {}
    }
}

/// Returns `true` when the loaded `libmpv.so` exports `mpv_set_audio_packet_tap`
/// and this build includes the FFmpeg codec helper library.
pub fn is_available() -> bool {
    #[cfg(gyro_ffmpeg_stream)]
    {
        mpv::with_api(|api| api.mpv_set_audio_packet_tap.is_some()).unwrap_or(false)
    }
    #[cfg(not(gyro_ffmpeg_stream))]
    {
        false
    }
}

#[cfg(gyro_ffmpeg_stream)]
fn release_registration(reg: ActiveTapRegistration, detach_from_mpv: bool) {
    if detach_from_mpv && reg.mpvp != 0 {
        if let Ok(Some(set_tap)) = mpv::with_api(|api| api.mpv_set_audio_packet_tap) {
            unsafe {
                let _ = set_tap(reg.mpvp as *mut c_void, None, std::ptr::null_mut());
            }
        }
    }
    // Safe only after mpv_set_audio_packet_tap(..., None, null) has returned (or mpv teardown owns it).
    if !reg.raw_session.is_null() {
        let session = unsafe { Arc::from_raw(reg.raw_session) };
        if let Ok(mut q) = session.queue.lock() {
            q.close();
        }
        session.cv.notify_all();
    }
}

/// Detaches any active tap registered on `mpvp`. Called from `safe_terminate_engine`
/// right before `mpv_terminate_destroy(mpvp)`.
pub fn detach_all_for_mpv(mpvp: *mut c_void) {
    #[cfg(gyro_ffmpeg_stream)]
    {
        let target = mpvp as usize;
        let reg = active_tap_slot().lock().ok().and_then(|mut slot| {
            if slot.as_ref().is_some_and(|r| r.mpvp == target) {
                slot.take()
            } else {
                None
            }
        });
        if let Some(reg) = reg {
            if let Ok(mut map) = taps_map().lock() {
                map.remove(&reg.handle);
            }
            release_registration(reg, true);
        }
    }
    #[cfg(not(gyro_ffmpeg_stream))]
    {
        let _ = mpvp;
    }
}

/// Registers a passive demuxer audio packet tap on the active `libmpv` instance.
#[cfg(gyro_ffmpeg_stream)]
pub fn open_tap(start_ms: i64) -> Result<i64, String> {
    let set_tap = mpv::with_api(|api| api.mpv_set_audio_packet_tap)?
        .ok_or_else(|| "mpv_set_audio_packet_tap unavailable in libmpv".to_string())?;

    // Detach any prior tap before registering the new one.
    let prior = active_tap_slot()
        .lock()
        .ok()
        .and_then(|mut slot| slot.take());
    if let Some(old_reg) = prior {
        if let Ok(mut map) = taps_map().lock() {
            map.remove(&old_reg.handle);
        }
        release_registration(old_reg, true);
    }

    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    let (_guard, mpvp) = unsafe { mpv::mpv_handle_guarded()? };
    let session = Arc::new(TapSession {
        queue: Mutex::new(TapQueue::new(MAX_QUEUED_BYTES, MAX_QUEUED_PACKETS)),
        cv: Condvar::new(),
        decoder: Mutex::new(TapDecoderState::new(start_ms)),
    });
    if let Ok(mut q) = session.queue.lock() {
        q.prepare_attach(start_ms);
    }
    let raw_session = Arc::into_raw(Arc::clone(&session));
    let rc = unsafe { set_tap(mpvp, Some(mpv_tap_trampoline), raw_session as *mut c_void) };
    if rc < 0 {
        let _ = unsafe { Arc::from_raw(raw_session) };
        return Err(format!("mpv_set_audio_packet_tap failed: {rc}"));
    }

    if let Ok(mut map) = taps_map().lock() {
        map.insert(handle, Arc::clone(&session));
    }
    if let Ok(mut slot) = active_tap_slot().lock() {
        *slot = Some(ActiveTapRegistration {
            handle,
            mpvp: mpvp as usize,
            raw_session,
        });
    }
    Ok(handle)
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn open_tap(_start_ms: i64) -> Result<i64, String> {
    Err("mpv audio packet tap is unavailable in this build".into())
}

#[cfg(gyro_ffmpeg_stream)]
fn c_err_string(buf: &[std::ffi::c_char]) -> String {
    unsafe { std::ffi::CStr::from_ptr(buf.as_ptr()) }
        .to_string_lossy()
        .into_owned()
}

/// Reads up to `max_samples` 16kHz mono s16le samples from the tap session.
#[cfg(gyro_ffmpeg_stream)]
pub fn read_tap(handle: i64, max_samples: i32) -> Result<ReadChunk, String> {
    if max_samples <= 0 {
        return Err("max_samples must be positive".into());
    }
    let session = get_session(handle).ok_or_else(|| "invalid tap handle".to_string())?;
    let mut pcm_out = vec![0i16; max_samples as usize];
    let mut out_start_ms: i64 = 0;
    let mut out_end_ms: i64 = 0;
    let mut err_buf = [0 as std::ffi::c_char; 256];

    loop {
        // 1. Drain any already-buffered PCM from the C decoder staging buffer first.
        {
            let mut dec = session
                .decoder
                .lock()
                .map_err(|_| "tap decoder mutex poisoned".to_string())?;
            if !dec.raw_dec.is_null() {
                let drained = unsafe {
                    gyro_tap_dec_drain_pcm(
                        dec.raw_dec,
                        pcm_out.as_mut_ptr(),
                        max_samples,
                        &mut out_start_ms,
                        &mut out_end_ms,
                    )
                };
                if drained > 0 {
                    if let Some((kept, s_ms, e_ms, next_discard)) = trim_before_ms(
                        &pcm_out[..drained as usize],
                        out_start_ms,
                        out_end_ms,
                        dec.discard_before_ms,
                    ) {
                        dec.discard_before_ms = next_discard;
                        dec.last_emitted_end_ms = dec.last_emitted_end_ms.max(e_ms);
                        return Ok(ReadChunk::Samples {
                            pcm_le: samples_to_le_bytes(kept),
                            start_ms: s_ms,
                            end_ms: e_ms,
                        });
                    }
                    continue;
                }
            }
        }

        // 2. Pop the next packet or control event, waiting briefly when idle.
        let pop = {
            let mut q = session
                .queue
                .lock()
                .map_err(|_| "tap queue mutex poisoned".to_string())?;
            let item = q.try_pop();
            if matches!(item, TapPop::Empty) {
                let (mut q2, _) = session
                    .cv
                    .wait_timeout(q, WAIT_POLL_TIMEOUT)
                    .map_err(|_| "tap queue condvar poisoned".to_string())?;
                q2.try_pop()
            } else {
                item
            }
        };

        match pop {
            TapPop::Cancelled => return Err("cancelled".into()),
            TapPop::Empty => continue,
            TapPop::Reset { .. } => {
                if let Ok(mut dec) = session.decoder.lock() {
                    dec.flush();
                    dec.discard_before_ms = 0;
                    dec.last_emitted_end_ms = 0;
                }
                continue;
            }
            TapPop::NeedReplay => {
                let resume_ms = {
                    let mut dec = session
                        .decoder
                        .lock()
                        .map_err(|_| "tap decoder mutex poisoned".to_string())?;
                    let resume = dec.last_emitted_end_ms.max(dec.discard_before_ms);
                    dec.flush();
                    dec.discard_before_ms = resume;
                    resume
                };
                if let Ok(slot) = active_tap_slot().lock() {
                    if let Some(reg) = slot.as_ref().filter(|r| r.handle == handle) {
                        if reg.mpvp != 0 && !reg.raw_session.is_null() {
                            if let Ok(mut q) = session.queue.lock() {
                                if q.cancelled || q.closed {
                                    return Err("cancelled".into());
                                }
                                q.prepare_attach(resume_ms);
                            }
                            if let Ok(Some(set_tap)) =
                                mpv::with_api(|api| api.mpv_set_audio_packet_tap)
                            {
                                let rc = unsafe {
                                    set_tap(
                                        reg.mpvp as *mut c_void,
                                        Some(mpv_tap_trampoline),
                                        reg.raw_session as *mut c_void,
                                    )
                                };
                                if rc < 0 {
                                    return Err(format!(
                                        "mpv_set_audio_packet_tap replay failed: {rc}"
                                    ));
                                }
                            }
                        }
                    }
                }
                continue;
            }
            TapPop::Eof => {
                let mut dec = session
                    .decoder
                    .lock()
                    .map_err(|_| "tap decoder mutex poisoned".to_string())?;
                if !dec.raw_dec.is_null() && !dec.decoder_flushed_for_eof {
                    dec.decoder_flushed_for_eof = true;
                    let n = unsafe {
                        gyro_tap_dec_decode(
                            dec.raw_dec,
                            std::ptr::null(),
                            0,
                            f64::NAN,
                            f64::NAN,
                            pcm_out.as_mut_ptr(),
                            max_samples,
                            &mut out_start_ms,
                            &mut out_end_ms,
                            err_buf.as_mut_ptr(),
                            err_buf.len(),
                        )
                    };
                    if n > 0 {
                        if let Some((kept, s_ms, e_ms, next_discard)) = trim_before_ms(
                            &pcm_out[..n as usize],
                            out_start_ms,
                            out_end_ms,
                            dec.discard_before_ms,
                        ) {
                            dec.discard_before_ms = next_discard;
                            dec.last_emitted_end_ms = dec.last_emitted_end_ms.max(e_ms);
                            return Ok(ReadChunk::Samples {
                                pcm_le: samples_to_le_bytes(kept),
                                start_ms: s_ms,
                                end_ms: e_ms,
                            });
                        }
                        continue;
                    }
                }
                return Ok(ReadChunk::Eof);
            }
            TapPop::Packet(pkt) => {
                let mut dec = session
                    .decoder
                    .lock()
                    .map_err(|_| "tap decoder mutex poisoned".to_string())?;
                dec.decoder_flushed_for_eof = false;
                if dec.codec_key.as_ref() != Some(&pkt.key) {
                    dec.destroy();
                    let cname = std::ffi::CString::new(pkt.key.codec_name.as_str()).ok();
                    let par_ptr = pkt
                        .lav_codecpar
                        .as_ref()
                        .map_or(std::ptr::null(), |p| p.0 as *const c_void);
                    let extra_ptr = if pkt.key.extradata.is_empty() {
                        std::ptr::null()
                    } else {
                        pkt.key.extradata.as_ptr()
                    };
                    let created = unsafe {
                        gyro_tap_dec_create(
                            pkt.key.codec_id,
                            cname.as_ref().map_or(std::ptr::null(), |c| c.as_ptr()),
                            par_ptr,
                            extra_ptr,
                            pkt.key.extradata.len() as i32,
                            pkt.key.sample_rate,
                            pkt.key.channels,
                            pkt.key.block_align,
                            err_buf.as_mut_ptr(),
                            err_buf.len(),
                        )
                    };
                    if created.is_null() {
                        return Err(c_err_string(&err_buf));
                    }
                    dec.raw_dec = created;
                    dec.codec_key = Some(pkt.key.clone());
                }
                let n = unsafe {
                    gyro_tap_dec_decode(
                        dec.raw_dec,
                        pkt.data.as_ptr(),
                        pkt.data.len(),
                        pkt.pts_sec,
                        pkt.duration_sec,
                        pcm_out.as_mut_ptr(),
                        max_samples,
                        &mut out_start_ms,
                        &mut out_end_ms,
                        err_buf.as_mut_ptr(),
                        err_buf.len(),
                    )
                };
                if n < 0 {
                    return Err(c_err_string(&err_buf));
                }
                if n > 0 {
                    if let Some((kept, s_ms, e_ms, next_discard)) = trim_before_ms(
                        &pcm_out[..n as usize],
                        out_start_ms,
                        out_end_ms,
                        dec.discard_before_ms,
                    ) {
                        dec.discard_before_ms = next_discard;
                        dec.last_emitted_end_ms = dec.last_emitted_end_ms.max(e_ms);
                        return Ok(ReadChunk::Samples {
                            pcm_le: samples_to_le_bytes(kept),
                            start_ms: s_ms,
                            end_ms: e_ms,
                        });
                    }
                }
            }
        }
    }
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn read_tap(_handle: i64, _max_samples: i32) -> Result<ReadChunk, String> {
    Err("mpv audio packet tap is unavailable in this build".into())
}

pub fn cancel_tap(handle: i64) {
    if let Some(session) = get_session(handle) {
        if let Ok(mut q) = session.queue.lock() {
            q.cancel();
        }
        session.cv.notify_all();
    }
}

pub fn close_tap(handle: i64) {
    let removed = taps_map()
        .lock()
        .ok()
        .and_then(|mut map| map.remove(&handle));
    if let Some(session) = removed {
        if let Ok(mut q) = session.queue.lock() {
            q.close();
        }
        session.cv.notify_all();
    }
    #[cfg(gyro_ffmpeg_stream)]
    {
        let reg = active_tap_slot().lock().ok().and_then(|mut slot| {
            if slot.as_ref().is_some_and(|r| r.handle == handle) {
                slot.take()
            } else {
                None
            }
        });
        if let Some(reg) = reg {
            release_registration(reg, true);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_key(stream_index: i32, codec_id: i32, sample_rate: i32) -> TapCodecKey {
        TapCodecKey {
            stream_index,
            codec_id,
            codec_name: "aac".into(),
            sample_rate,
            channels: 2,
            block_align: 0,
            extradata: vec![0x11, 0x90],
        }
    }

    fn sample_pkt(stream_index: i32, codec_id: i32, payload: Vec<u8>, pts_sec: f64) -> TapPacket {
        TapPacket::from_raw_fields(
            sample_key(stream_index, codec_id, 48_000),
            pts_sec,
            0.021,
            payload,
        )
    }

    #[test]
    fn enqueue_and_dequeue_preserves_fifo_order() {
        let mut q = TapQueue::new(1024, 16);
        q.push_packet(sample_pkt(1, 86018, vec![1, 2, 3], 1.0));
        q.push_packet(sample_pkt(1, 86018, vec![4, 5], 2.0));
        assert_eq!(q.queued_packets(), 2);
        assert_eq!(q.queued_bytes(), 5);

        match q.try_pop() {
            TapPop::Packet(p) => {
                assert_eq!(p.data, vec![1, 2, 3]);
                assert!((p.pts_sec - 1.0).abs() < 1e-9);
            }
            _ => panic!("expected first packet"),
        }
        match q.try_pop() {
            TapPop::Packet(p) => {
                assert_eq!(p.data, vec![4, 5]);
                assert!((p.pts_sec - 2.0).abs() < 1e-9);
            }
            _ => panic!("expected second packet"),
        }
        assert!(matches!(q.try_pop(), TapPop::Empty));
        assert_eq!(q.queued_bytes(), 0);
    }

    #[test]
    fn overflow_keeps_earliest_packets_and_requests_replay() {
        let mut q = TapQueue::new(6, 2);
        q.push_packet(sample_pkt(1, 1, vec![1, 2, 3], 0.0));
        q.push_packet(sample_pkt(1, 1, vec![4, 5, 6], 1.0));
        q.push_packet(sample_pkt(1, 1, vec![7, 8], 2.0));
        // Premature EOF after tail drop must not hide remaining audio.
        q.mark_eof();

        assert_eq!(q.dropped_packets(), 1);
        assert_eq!(q.queued_packets(), 2);
        assert_eq!(q.queued_bytes(), 6);
        match q.try_pop() {
            TapPop::Packet(p) => assert_eq!(p.data, vec![1, 2, 3]),
            _ => panic!("expected earliest packet first"),
        }
        match q.try_pop() {
            TapPop::Packet(p) => assert_eq!(p.data, vec![4, 5, 6]),
            _ => panic!("expected second packet"),
        }
        assert!(matches!(q.try_pop(), TapPop::NeedReplay));
        assert!(matches!(q.try_pop(), TapPop::Empty));
    }

    #[test]
    fn prepare_attach_skips_pre_start_packets_and_suppresses_initial_reset() {
        let mut q = TapQueue::new(1024, 16);
        q.prepare_attach(50_000);
        // Synchronous MPV_AUDIO_TAP_EVENT_RESET emitted by demux_set_audio_packet_tap.
        q.reset();
        // Packets earlier than start_ms - 2000ms are skipped.
        q.push_packet(sample_pkt(1, 1, vec![1], 10.0));
        q.push_packet(sample_pkt(1, 1, vec![2], 47.5));
        // Packet near start_ms is kept.
        q.push_packet(sample_pkt(1, 1, vec![3], 49.5));

        assert_eq!(q.dropped_packets(), 0);
        match q.try_pop() {
            TapPop::Packet(p) => assert_eq!(p.data, vec![3]),
            _ => panic!("expected packet near start_ms without Reset"),
        }

        // Subsequent genuine reset clears min_pts_sec and emits TapPop::Reset.
        q.reset();
        assert!(matches!(q.try_pop(), TapPop::Reset { .. }));
        q.push_packet(sample_pkt(1, 1, vec![4], 5.0));
        match q.try_pop() {
            TapPop::Packet(p) => assert_eq!(p.data, vec![4]),
            _ => panic!("expected packet at 5.0s after genuine reset"),
        }
    }

    #[test]
    fn reset_clears_packets_and_bumps_generation() {
        let mut q = TapQueue::new(1024, 16);
        q.push_packet(sample_pkt(1, 1, vec![9, 9], 3.0));
        q.mark_eof();
        let g0 = q.generation();
        q.reset();

        assert_eq!(q.generation(), g0 + 1);
        assert_eq!(q.queued_packets(), 0);
        assert_eq!(q.queued_bytes(), 0);
        match q.try_pop() {
            TapPop::Reset { generation } => assert_eq!(generation, g0 + 1),
            _ => panic!("expected reset signal"),
        }
        assert!(matches!(q.try_pop(), TapPop::Empty));
    }

    #[test]
    fn eof_delivered_only_after_queued_packets() {
        let mut q = TapQueue::new(1024, 16);
        q.push_packet(sample_pkt(1, 1, vec![42], 0.5));
        q.mark_eof();

        assert!(matches!(q.try_pop(), TapPop::Packet(_)));
        assert!(matches!(q.try_pop(), TapPop::Eof));
    }

    #[test]
    fn cancel_unblocks_condvar_waiter() {
        let session = Arc::new(TapSession {
            queue: Mutex::new(TapQueue::new(1024, 16)),
            cv: Condvar::new(),
            decoder: Mutex::new(TapDecoderState::new(0)),
        });
        let s2 = Arc::clone(&session);
        let waiter = std::thread::spawn(move || {
            let mut q = s2.queue.lock().unwrap();
            loop {
                match q.try_pop() {
                    TapPop::Cancelled => return true,
                    TapPop::Empty => {
                        q = s2.cv.wait(q).unwrap();
                    }
                    _ => {}
                }
            }
        });
        std::thread::sleep(Duration::from_millis(20));
        {
            let mut q = session.queue.lock().unwrap();
            q.cancel();
            session.cv.notify_all();
        }
        assert!(waiter.join().unwrap());
    }

    #[test]
    fn codec_key_detects_stream_and_codec_changes() {
        let base = sample_key(1, 86018, 48_000);
        assert_eq!(base, sample_key(1, 86018, 48_000));
        assert_ne!(base, sample_key(2, 86018, 48_000));
        assert_ne!(base, sample_key(1, 86019, 48_000));
        assert_ne!(base, sample_key(1, 86018, 44_100));
    }

    #[test]
    fn trim_before_ms_discards_early_prefix() {
        let samples = vec![1i16; 16_000]; // 1000ms at 16kHz
        assert!(trim_before_ms(&samples, 1000, 2000, 2500).is_none());

        let (kept, start, end, rem) = trim_before_ms(&samples, 1000, 2000, 1250).unwrap();
        assert_eq!(kept.len(), 12_000);
        assert_eq!(start, 1250);
        assert_eq!(end, 2000);
        assert_eq!(rem, 0);

        let (kept2, start2, end2, rem2) = trim_before_ms(&samples, 2000, 3000, 1500).unwrap();
        assert_eq!(kept2.len(), 16_000);
        assert_eq!(start2, 2000);
        assert_eq!(end2, 3000);
        assert_eq!(rem2, 0);
    }

    #[test]
    fn resolve_or_cache_codecpar_clones_once_per_key_until_reset_or_change() {
        let mut q = TapQueue::new(1024, 16);
        let key_a = sample_key(1, 86018, 48_000);
        let key_b = sample_key(2, 86018, 48_000);
        let mut clone_calls = 0usize;

        let p1 = q.resolve_or_cache_codecpar(&key_a, 0x1000, || {
            clone_calls += 1;
            Some(ClonedCodecPar(std::ptr::null_mut()))
        });
        let p2 = q.resolve_or_cache_codecpar(&key_a, 0x1000, || {
            clone_calls += 1;
            Some(ClonedCodecPar(std::ptr::null_mut()))
        });
        assert!(p1.is_some() && p2.is_some());
        assert!(Arc::ptr_eq(p1.as_ref().unwrap(), p2.as_ref().unwrap()));
        assert_eq!(clone_calls, 1);

        // Stream change triggers a fresh clone.
        let p3 = q.resolve_or_cache_codecpar(&key_b, 0x2000, || {
            clone_calls += 1;
            Some(ClonedCodecPar(std::ptr::null_mut()))
        });
        assert!(p3.is_some());
        assert_eq!(clone_calls, 2);

        // Reset invalidates cached codecpar.
        q.reset();
        let p4 = q.resolve_or_cache_codecpar(&key_b, 0x2000, || {
            clone_calls += 1;
            Some(ClonedCodecPar(std::ptr::null_mut()))
        });
        assert!(p4.is_some());
        assert_eq!(clone_calls, 3);
    }
}
