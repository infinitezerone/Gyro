//! Headless `libmpv` audio extraction (`--vid=no --ao=pcm`) for AI live subtitle lookahead.
//!
//! Creates a short-lived, isolated mpv instance per extraction window that shares `with_api`
//! dynamic bindings without touching the active player handle `G_MPVP`, EGL render thread,
//! or main event pump.

#![cfg_attr(not(target_os = "android"), allow(dead_code))]

use std::ffi::{c_char, c_void, CString};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use crate::mpv::{
    with_api, MpvApi, MpvEvent, MpvEventEndFile, MPV_END_FILE_REASON_ERROR, MPV_ERROR_SUCCESS,
    MPV_EVENT_END_FILE, MPV_EVENT_SHUTDOWN,
};

pub(crate) const TARGET_SAMPLE_RATE: u32 = 16_000;

struct ActiveExtractor {
    handle: usize,
    cancelled: Arc<AtomicBool>,
}

static ACTIVE_EXTRACTOR: Mutex<Option<ActiveExtractor>> = Mutex::new(None);

/// Builds the libmpv option key-value pairs for a headless 16kHz mono s16 PCM extraction pass.
pub(crate) fn build_extract_options(
    output_path: &str,
    from_ms: i64,
    max_duration_ms: i64,
    audio_track_index: i32,
    http_headers: Option<&str>,
) -> Vec<(&'static str, String)> {
    let start_sec = (from_ms.max(0) as f64) / 1000.0;
    let length_sec = (max_duration_ms.max(1) as f64) / 1000.0;

    let mut opts = vec![
        ("vid", "no".to_string()),
        ("sub", "no".to_string()),
        ("ao", "pcm".to_string()),
        ("ao-pcm-waveheader", "no".to_string()),
        ("ao-pcm-file", output_path.to_string()),
        ("ao-pcm-append", "no".to_string()),
        ("audio-channels", "mono".to_string()),
        ("audio-samplerate", TARGET_SAMPLE_RATE.to_string()),
        ("audio-format", "s16".to_string()),
        (
            "af",
            "lavfi=[highpass=f=85,lowpass=f=7500]".to_string(),
        ),
        ("untimed", "yes".to_string()),
        ("audio-pitch-correction", "no".to_string()),
        ("gapless-audio", "no".to_string()),
        ("idle", "no".to_string()),
        ("keep-open", "no".to_string()),
        ("config", "no".to_string()),
        ("load-scripts", "no".to_string()),
        ("ytdl", "no".to_string()),
        ("demuxer-max-bytes", "4MiB".to_string()),
        ("demuxer-max-back-bytes", "0".to_string()),
        ("hr-seek", "yes".to_string()),
        ("hr-seek-framedrop", "no".to_string()),
        ("start", format!("{start_sec:.3}")),
        ("length", format!("{length_sec:.3}")),
    ];

    if audio_track_index > 0 {
        opts.push(("aid", audio_track_index.to_string()));
    }
    if let Some(headers) = http_headers.map(str::trim).filter(|s| !s.is_empty()) {
        opts.push(("http-header-fields", headers.to_string()));
    }
    opts
}

/// Signals any active headless extractor to stop and immediately wakes its `mpv_wait_event` loop.
pub fn cancel_audio_extraction() {
    let Ok(guard) = ACTIVE_EXTRACTOR.lock() else {
        return;
    };
    let Some(active) = guard.as_ref() else {
        return;
    };
    active.cancelled.store(true, Ordering::Release);
    // Hold `ACTIVE_EXTRACTOR` while calling non-blocking `mpv_wakeup` so `HeadlessMpvGuard::drop`
    // cannot terminate and free `handle` concurrently.
    let handle = active.handle as *mut c_void;
    if !handle.is_null() {
        let _ = with_api(|api| unsafe {
            (api.mpv_wakeup)(handle);
        });
    }
}

struct HeadlessMpvGuard<'a> {
    handle: *mut c_void,
    api: &'a MpvApi,
    registered: bool,
}

impl<'a> HeadlessMpvGuard<'a> {
    fn new(api: &'a MpvApi) -> Result<Self, String> {
        let handle = unsafe { (api.mpv_create)() };
        if handle.is_null() {
            return Err("mpv_create returned null for audio extraction".into());
        }
        Ok(Self {
            handle,
            api,
            registered: false,
        })
    }

    fn register(&mut self, cancelled: Arc<AtomicBool>) {
        if let Ok(mut slot) = ACTIVE_EXTRACTOR.lock() {
            *slot = Some(ActiveExtractor {
                handle: self.handle as usize,
                cancelled,
            });
            self.registered = true;
        }
    }
}

impl Drop for HeadlessMpvGuard<'_> {
    fn drop(&mut self) {
        if self.registered {
            if let Ok(mut slot) = ACTIVE_EXTRACTOR.lock() {
                if slot
                    .as_ref()
                    .is_some_and(|a| a.handle == self.handle as usize)
                {
                    *slot = None;
                }
            }
        }
        unsafe {
            (self.api.mpv_terminate_destroy)(self.handle);
        }
    }
}

/// Extracts up to `max_duration_ms` starting from `from_ms` into raw headerless 16kHz mono s16le PCM.
pub fn extract_pcm_to_file(
    media_uri: &str,
    output_path: &str,
    audio_track_index: i32,
    from_ms: i64,
    max_duration_ms: i64,
    http_headers: Option<&str>,
) -> Result<(), String> {
    with_api(|api| {
        run_headless_extract(
            api,
            media_uri,
            output_path,
            audio_track_index,
            from_ms,
            max_duration_ms,
            http_headers,
        )
    })?
}

fn run_headless_extract(
    api: &MpvApi,
    media_uri: &str,
    output_path: &str,
    audio_track_index: i32,
    from_ms: i64,
    max_duration_ms: i64,
    http_headers: Option<&str>,
) -> Result<(), String> {
    let mut guard = HeadlessMpvGuard::new(api)?;
    let options = build_extract_options(
        output_path,
        from_ms,
        max_duration_ms,
        audio_track_index,
        http_headers,
    );
    for (key, value) in options {
        let k_cstr = CString::new(key).map_err(|_| format!("invalid option key {key}"))?;
        let v_cstr = CString::new(value).map_err(|_| format!("invalid option value for {key}"))?;
        let rc =
            unsafe { (api.mpv_set_option_string)(guard.handle, k_cstr.as_ptr(), v_cstr.as_ptr()) };
        if rc < MPV_ERROR_SUCCESS {
            return Err(format!("mpv_set_option_string({key}) failed rc={rc}"));
        }
    }

    let init_rc = unsafe { (api.mpv_initialize)(guard.handle) };
    if init_rc < MPV_ERROR_SUCCESS {
        return Err(format!("mpv_initialize failed rc={init_rc}"));
    }

    let cancelled = Arc::new(AtomicBool::new(false));
    guard.register(Arc::clone(&cancelled));

    let uri_cstr = CString::new(media_uri).map_err(|_| "invalid media URI".to_string())?;
    let mut cmd: [*mut c_char; 4] = [
        c"loadfile".as_ptr() as *mut c_char,
        uri_cstr.as_ptr() as *mut c_char,
        c"replace".as_ptr() as *mut c_char,
        std::ptr::null_mut(),
    ];
    let cmd_rc = unsafe { (api.mpv_command)(guard.handle, cmd.as_mut_ptr()) };
    if cmd_rc < MPV_ERROR_SUCCESS {
        return Err(format!("loadfile failed rc={cmd_rc}"));
    }

    loop {
        if cancelled.load(Ordering::Acquire) {
            return Err("audio extraction cancelled".into());
        }
        let event_ptr = unsafe { (api.mpv_wait_event)(guard.handle, 0.2) };
        if event_ptr.is_null() {
            continue;
        }
        let ev = unsafe { &*(event_ptr as *const MpvEvent) };
        match ev.event_id {
            MPV_EVENT_END_FILE => {
                if !ev.data.is_null() {
                    let ef = unsafe { &*(ev.data as *const MpvEventEndFile) };
                    if ef.reason == MPV_END_FILE_REASON_ERROR {
                        return Err(format!(
                            "headless mpv end-file error: reason={}, error={}",
                            ef.reason, ef.error
                        ));
                    }
                }
                break;
            }
            MPV_EVENT_SHUTDOWN => break,
            _ => {}
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn build_extract_options_includes_pcm_and_timing_defaults() {
        let opts = build_extract_options("/tmp/chunk.pcm", 12_500, 10_000, 0, None);
        let lookup = |k: &str| -> Option<&str> {
            opts.iter()
                .find(|(key, _)| *key == k)
                .map(|(_, val)| val.as_str())
        };

        assert_eq!(lookup("vid"), Some("no"));
        assert_eq!(lookup("sub"), Some("no"));
        assert_eq!(lookup("ao"), Some("pcm"));
        assert_eq!(lookup("ao-pcm-waveheader"), Some("no"));
        assert_eq!(lookup("ao-pcm-file"), Some("/tmp/chunk.pcm"));
        assert_eq!(lookup("audio-channels"), Some("mono"));
        assert_eq!(lookup("audio-samplerate"), Some("16000"));
        assert_eq!(lookup("audio-format"), Some("s16"));
        assert_eq!(
            lookup("af"),
            Some("lavfi=[highpass=f=85,lowpass=f=7500]")
        );
        assert_eq!(lookup("hr-seek"), Some("yes"));
        assert_eq!(lookup("start"), Some("12.500"));
        assert_eq!(lookup("length"), Some("10.000"));
        assert_eq!(lookup("aid"), None);
        assert_eq!(lookup("http-header-fields"), None);
    }

    #[test]
    fn build_extract_options_adds_aid_and_http_headers_when_present() {
        let opts = build_extract_options(
            "/tmp/chunk.pcm",
            -50,
            0,
            2,
            Some("  %22%Authorization: Bearer x "),
        );
        let lookup = |k: &str| -> Option<&str> {
            opts.iter()
                .find(|(key, _)| *key == k)
                .map(|(_, val)| val.as_str())
        };

        assert_eq!(lookup("start"), Some("0.000"));
        assert_eq!(lookup("length"), Some("0.001"));
        assert_eq!(lookup("aid"), Some("2"));
        assert_eq!(
            lookup("http-header-fields"),
            Some("%22%Authorization: Bearer x")
        );
    }

    #[test]
    fn cancel_audio_extraction_is_safe_when_idle() {
        cancel_audio_extraction();
    }
}
