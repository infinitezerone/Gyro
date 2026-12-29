//! Native FFmpeg video thumbnail extractor (`c/ffmpeg_audio_stream.c`).
//!
//! Supports both one-shot representative cover extraction and a cached single-session extractor
//! for smooth filmstrip scrubbing across any local container supported by the bundled FFmpeg
//! libraries (including HLS `.m3u8`, MPEG-TS `.ts`, MKV, MP4, MOV, WebM, FLV, AVI).

#![cfg_attr(not(gyro_ffmpeg_stream), allow(dead_code, unused_imports))]

use std::ffi::{c_char, c_void, CStr, CString};
use std::sync::Mutex;

#[cfg(gyro_ffmpeg_stream)]
extern "C" {
    fn gyro_ff_frame_extractor_open(
        path: *const c_char,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> *mut c_void;

    fn gyro_ff_frame_extractor_decode_at(
        handle: *mut c_void,
        time_ms: i64,
        max_width: i32,
        max_height: i32,
        out_rgba: *mut *mut u8,
        out_width: *mut i32,
        out_height: *mut i32,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;

    fn gyro_ff_frame_extractor_close(handle: *mut c_void);

    fn gyro_ff_extract_video_frame(
        path: *const c_char,
        max_width: i32,
        max_height: i32,
        out_rgba: *mut *mut u8,
        out_width: *mut i32,
        out_height: *mut i32,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;

    fn gyro_ff_free_frame_buf(ptr: *mut u8);

    fn gyro_ff_extract_subtitle_to_srt(
        input: *const c_char,
        subtitle_ordinal: i32,
        out_path: *const c_char,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;

    fn gyro_ff_list_text_subtitles(
        input: *const c_char,
        out_buf: *mut c_char,
        out_cap: usize,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;
}

#[cfg(gyro_ffmpeg_stream)]
struct FrameExtractorHandle(*mut c_void);

#[cfg(gyro_ffmpeg_stream)]
unsafe impl Send for FrameExtractorHandle {}

#[cfg(gyro_ffmpeg_stream)]
impl Drop for FrameExtractorHandle {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe { gyro_ff_frame_extractor_close(self.0) };
            self.0 = std::ptr::null_mut();
        }
    }
}

#[cfg(gyro_ffmpeg_stream)]
struct CachedExtractor {
    path: String,
    handle: FrameExtractorHandle,
}

#[cfg(gyro_ffmpeg_stream)]
static CACHED_EXTRACTOR: Mutex<Option<CachedExtractor>> = Mutex::new(None);

pub struct ExtractedFrame {
    pub width: u32,
    pub height: u32,
    pub rgba: Vec<u8>,
}

const MIN_DIM: i32 = 2;
const MAX_DIM: i32 = 1024;

/// Normalizes a local path or `file://` URI and rejects network/content schemes.
pub(crate) fn normalize_local_path(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some(rest) = trimmed.strip_prefix("file://") {
        return (!rest.is_empty()).then(|| rest.to_string());
    }
    if trimmed.contains("://") {
        return None;
    }
    Some(trimmed.to_string())
}

/// Clamps requested thumbnail bounds to a safe range.
pub(crate) fn clamp_bounds(max_width: i32, max_height: i32) -> (i32, i32) {
    let w = max_width.clamp(MIN_DIM, MAX_DIM);
    let h = max_height.clamp(MIN_DIM, MAX_DIM);
    (w, h)
}

/// Clamps seek timestamp for filmstrip extraction so negative values never trigger cover mode.
pub(crate) fn clamp_seek_time_ms(time_ms: i64) -> i64 {
    time_ms.max(0)
}

#[cfg(gyro_ffmpeg_stream)]
fn read_c_error(err_buf: &[c_char]) -> String {
    unsafe { CStr::from_ptr(err_buf.as_ptr()) }
        .to_string_lossy()
        .into_owned()
}

#[cfg(gyro_ffmpeg_stream)]
fn finalize_frame(
    rc: i32,
    out_rgba: *mut u8,
    out_w: i32,
    out_h: i32,
    err_buf: &[c_char],
) -> Result<ExtractedFrame, String> {
    if rc != 0 || out_rgba.is_null() || out_w <= 0 || out_h <= 0 {
        if !out_rgba.is_null() {
            unsafe { gyro_ff_free_frame_buf(out_rgba) };
        }
        let msg = read_c_error(err_buf);
        return Err(if msg.is_empty() {
            format!("frame extraction failed rc={rc}")
        } else {
            msg
        });
    }

    let byte_len = (out_w as usize)
        .checked_mul(out_h as usize)
        .and_then(|px| px.checked_mul(4));
    let Some(byte_len) = byte_len else {
        unsafe { gyro_ff_free_frame_buf(out_rgba) };
        return Err("extracted frame size overflow".to_string());
    };

    let rgba = unsafe { std::slice::from_raw_parts(out_rgba, byte_len).to_vec() };
    unsafe { gyro_ff_free_frame_buf(out_rgba) };
    Ok(ExtractedFrame {
        width: out_w as u32,
        height: out_h as u32,
        rgba,
    })
}

#[cfg(gyro_ffmpeg_stream)]
pub fn extract_video_frame(
    path: &str,
    max_width: i32,
    max_height: i32,
) -> Result<ExtractedFrame, String> {
    let local_path =
        normalize_local_path(path).ok_or_else(|| "non-local or empty path".to_string())?;
    let path_cstr = CString::new(local_path).map_err(|_| "invalid path".to_string())?;
    let (w, h) = clamp_bounds(max_width, max_height);

    let mut out_rgba: *mut u8 = std::ptr::null_mut();
    let mut out_w: i32 = 0;
    let mut out_h: i32 = 0;
    let mut err_buf = [0 as c_char; 256];

    let rc = unsafe {
        gyro_ff_extract_video_frame(
            path_cstr.as_ptr(),
            w,
            h,
            &mut out_rgba,
            &mut out_w,
            &mut out_h,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    finalize_frame(rc, out_rgba, out_w, out_h, &err_buf)
}

#[cfg(gyro_ffmpeg_stream)]
pub fn extract_video_frame_at(
    path: &str,
    time_ms: i64,
    max_width: i32,
    max_height: i32,
) -> Result<ExtractedFrame, String> {
    let local_path =
        normalize_local_path(path).ok_or_else(|| "non-local or empty path".to_string())?;
    let (w, h) = clamp_bounds(max_width, max_height);
    let clamped_ms = clamp_seek_time_ms(time_ms);

    let mut guard = CACHED_EXTRACTOR
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let needs_open = guard
        .as_ref()
        .map(|entry| entry.path != local_path)
        .unwrap_or(true);
    if needs_open {
        *guard = None;
        let path_cstr =
            CString::new(local_path.as_str()).map_err(|_| "invalid path".to_string())?;
        let mut err_buf = [0 as c_char; 256];
        let raw = unsafe {
            gyro_ff_frame_extractor_open(path_cstr.as_ptr(), err_buf.as_mut_ptr(), err_buf.len())
        };
        if raw.is_null() {
            let msg = read_c_error(&err_buf);
            return Err(if msg.is_empty() {
                "frame extractor open failed".to_string()
            } else {
                msg
            });
        }
        *guard = Some(CachedExtractor {
            path: local_path,
            handle: FrameExtractorHandle(raw),
        });
    }

    let entry = guard.as_ref().expect("extractor initialized");
    let mut out_rgba: *mut u8 = std::ptr::null_mut();
    let mut out_w: i32 = 0;
    let mut out_h: i32 = 0;
    let mut err_buf = [0 as c_char; 256];

    let rc = unsafe {
        gyro_ff_frame_extractor_decode_at(
            entry.handle.0,
            clamped_ms,
            w,
            h,
            &mut out_rgba,
            &mut out_w,
            &mut out_h,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    finalize_frame(rc, out_rgba, out_w, out_h, &err_buf)
}

#[cfg(gyro_ffmpeg_stream)]
pub fn release_frame_extractor() {
    let mut guard = CACHED_EXTRACTOR
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    *guard = None;
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn extract_video_frame(
    _path: &str,
    _max_width: i32,
    _max_height: i32,
) -> Result<ExtractedFrame, String> {
    Err("native FFmpeg frame extraction unavailable".to_string())
}

#[cfg(gyro_ffmpeg_stream)]
pub fn extract_subtitle_track_to_srt(
    input: &str,
    subtitle_ordinal: i32,
    out_path: &str,
) -> Result<i32, String> {
    let normalized = normalize_local_path(input)
        .ok_or_else(|| "subtitle extraction requires a local path".to_string())?;
    let input_c = CString::new(normalized).map_err(|_| "invalid input path".to_string())?;
    let out_c = CString::new(out_path).map_err(|_| "invalid output path".to_string())?;
    let mut err_buf = [0 as c_char; 256];
    let count = unsafe {
        gyro_ff_extract_subtitle_to_srt(
            input_c.as_ptr(),
            subtitle_ordinal,
            out_c.as_ptr(),
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if count < 0 {
        let err = read_c_error(&err_buf);
        crate::nlog(&format!("subtitle track extraction failed: {err}"));
        return Err(err);
    }
    if count == 0 {
        crate::nlog("subtitle track extraction decoded zero events");
    }
    Ok(count)
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn extract_subtitle_track_to_srt(
    _input: &str,
    _subtitle_ordinal: i32,
    _out_path: &str,
) -> Result<i32, String> {
    Err("native FFmpeg subtitle extraction unavailable".to_string())
}

#[cfg(gyro_ffmpeg_stream)]
pub fn list_text_subtitles(input: &str) -> Result<String, String> {
    let normalized = normalize_local_path(input)
        .ok_or_else(|| "subtitle probing requires a local path".to_string())?;
    let input_c = CString::new(normalized).map_err(|_| "invalid input path".to_string())?;
    let mut out_buf = vec![0u8; 8192];
    let mut err_buf = [0 as c_char; 256];
    let count = unsafe {
        gyro_ff_list_text_subtitles(
            input_c.as_ptr(),
            out_buf.as_mut_ptr() as *mut c_char,
            out_buf.len(),
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if count < 0 {
        let err = read_c_error(&err_buf);
        crate::nlog(&format!("subtitle track listing failed: {err}"));
        return Err(err);
    }
    let nul_pos = out_buf
        .iter()
        .position(|&b| b == 0)
        .unwrap_or(out_buf.len());
    Ok(String::from_utf8_lossy(&out_buf[..nul_pos]).into_owned())
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn list_text_subtitles(_input: &str) -> Result<String, String> {
    Err("native FFmpeg subtitle listing unavailable".to_string())
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn extract_video_frame_at(
    _path: &str,
    _time_ms: i64,
    _max_width: i32,
    _max_height: i32,
) -> Result<ExtractedFrame, String> {
    Err("native FFmpeg frame extraction unavailable".to_string())
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn release_frame_extractor() {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_local_path_accepts_paths_and_file_uris_only() {
        assert_eq!(
            normalize_local_path("/storage/emulated/0/a.ts").as_deref(),
            Some("/storage/emulated/0/a.ts")
        );
        assert_eq!(
            normalize_local_path("file:///storage/a.mkv").as_deref(),
            Some("/storage/a.mkv")
        );
        assert_eq!(normalize_local_path("https://example.com/a.mp4"), None);
        assert_eq!(
            normalize_local_path("content://media/external/video/1"),
            None
        );
        assert_eq!(normalize_local_path("   "), None);
    }

    #[test]
    fn clamp_bounds_restricts_dimensions() {
        assert_eq!(clamp_bounds(0, -10), (2, 2));
        assert_eq!(clamp_bounds(320, 180), (320, 180));
        assert_eq!(clamp_bounds(4096, 2048), (1024, 1024));
    }

    #[test]
    fn clamp_seek_time_ms_prevents_cover_mode_sentinel() {
        assert_eq!(clamp_seek_time_ms(-500), 0);
        assert_eq!(clamp_seek_time_ms(0), 0);
        assert_eq!(clamp_seek_time_ms(12_345), 12_345);
    }
}
