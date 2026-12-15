//! Persistent single-connection FFmpeg audio stream wrapper (`c/ffmpeg_audio_stream.c`).
//!
//! Decodes and resamples an arbitrary media stream (local path, `fd`, or HTTP/WebDAV)
//! into 16kHz mono s16le PCM chunks with exact `AVFrame.pts` timestamps.

#![cfg_attr(not(gyro_ffmpeg_stream), allow(dead_code, unused_imports))]

use std::collections::HashMap;
use std::ffi::{c_char, CStr, CString};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};

#[cfg(gyro_ffmpeg_stream)]
extern "C" {
    fn gyro_ff_audio_open(
        uri: *const c_char,
        fd: i32,
        audio_track_1based: i32,
        start_ms: i64,
        headers_crlf: *const c_char,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> *mut std::ffi::c_void;

    fn gyro_ff_audio_seek(
        s: *mut std::ffi::c_void,
        target_ms: i64,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;

    fn gyro_ff_audio_read(
        s: *mut std::ffi::c_void,
        out_buf: *mut i16,
        max_samples: i32,
        out_start_ms: *mut i64,
        out_end_ms: *mut i64,
        err_buf: *mut c_char,
        err_cap: usize,
    ) -> i32;

    fn gyro_ff_audio_cancel(s: *mut std::ffi::c_void);
    fn gyro_ff_audio_close(s: *mut std::ffi::c_void);
}

struct StreamEntry {
    op_mutex: Mutex<()>,
    raw_ptr: RwLock<usize>,
}

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static STREAMS: OnceLock<Mutex<HashMap<i64, Arc<StreamEntry>>>> = OnceLock::new();

fn streams_map() -> &'static Mutex<HashMap<i64, Arc<StreamEntry>>> {
    STREAMS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn get_entry(handle: i64) -> Option<Arc<StreamEntry>> {
    streams_map().lock().ok()?.get(&handle).cloned()
}

/// Converts mpv length-prefixed `%len%Key: Value,...` or raw newline headers
/// into FFmpeg CRLF-terminated `Key: Value\r\n` format.
pub fn format_ffmpeg_headers(raw: Option<&str>) -> Option<String> {
    let trimmed = raw?.trim();
    if trimmed.is_empty() {
        return None;
    }

    let mut lines = Vec::new();
    if trimmed.starts_with('%') {
        let bytes = trimmed.as_bytes();
        let mut idx = 0usize;
        while idx < bytes.len() {
            if bytes[idx] != b'%' {
                idx += 1;
                continue;
            }
            let len_start = idx + 1;
            let Some(rel_end) = bytes[len_start..].iter().position(|&b| b == b'%') else {
                break;
            };
            let len_str = std::str::from_utf8(&bytes[len_start..len_start + rel_end]).ok()?;
            let Ok(byte_len) = len_str.parse::<usize>() else {
                break;
            };
            let val_start = len_start + rel_end + 1;
            let val_end = val_start.saturating_add(byte_len).min(bytes.len());
            if let Ok(item) = std::str::from_utf8(&bytes[val_start..val_end]) {
                let clean = item.trim();
                if !clean.is_empty() {
                    lines.push(clean.to_string());
                }
            }
            idx = val_end;
            if idx < bytes.len() && bytes[idx] == b',' {
                idx += 1;
            }
        }
    } else {
        for line in trimmed.lines() {
            let clean = line.trim();
            if !clean.is_empty() {
                lines.push(clean.to_string());
            }
        }
    }

    if lines.is_empty() {
        None
    } else {
        Some(format!("{}\r\n", lines.join("\r\n")))
    }
}

fn err_buf_to_string(buf: &[c_char]) -> String {
    unsafe { CStr::from_ptr(buf.as_ptr()) }
        .to_string_lossy()
        .into_owned()
}

pub enum ReadChunk {
    Samples {
        pcm_le: Vec<u8>,
        start_ms: i64,
        end_ms: i64,
    },
    Eof,
}

#[cfg(gyro_ffmpeg_stream)]
pub fn open_stream(
    uri: &str,
    fd: i32,
    audio_track_index: i32,
    start_ms: i64,
    http_headers: Option<&str>,
) -> Result<i64, String> {
    let uri_cstr = CString::new(uri).map_err(|_| "invalid URI".to_string())?;
    let headers_fmt = format_ffmpeg_headers(http_headers);
    let headers_cstr = headers_fmt
        .as_deref()
        .map(CString::new)
        .transpose()
        .map_err(|_| "invalid HTTP headers".to_string())?;
    let mut err_buf = [0 as c_char; 256];

    let ptr = unsafe {
        gyro_ff_audio_open(
            uri_cstr.as_ptr(),
            fd,
            audio_track_index,
            start_ms,
            headers_cstr
                .as_ref()
                .map_or(std::ptr::null(), |c| c.as_ptr()),
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if ptr.is_null() {
        return Err(err_buf_to_string(&err_buf));
    }

    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    let entry = Arc::new(StreamEntry {
        op_mutex: Mutex::new(()),
        raw_ptr: RwLock::new(ptr as usize),
    });
    if let Ok(mut map) = streams_map().lock() {
        map.insert(handle, entry);
        Ok(handle)
    } else {
        unsafe { gyro_ff_audio_close(ptr) };
        Err("stream registry poisoned".into())
    }
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn open_stream(
    _uri: &str,
    _fd: i32,
    _audio_track_index: i32,
    _start_ms: i64,
    _http_headers: Option<&str>,
) -> Result<i64, String> {
    Err("FFmpeg audio stream is unavailable in this build".into())
}

#[cfg(gyro_ffmpeg_stream)]
pub fn read_stream(handle: i64, max_samples: i32) -> Result<ReadChunk, String> {
    if max_samples <= 0 {
        return Err("max_samples must be positive".into());
    }
    let entry = get_entry(handle).ok_or_else(|| "invalid stream handle".to_string())?;
    let _op = entry
        .op_mutex
        .lock()
        .map_err(|_| "stream op_mutex poisoned".to_string())?;
    let ptr = {
        let guard = entry
            .raw_ptr
            .read()
            .map_err(|_| "stream raw_ptr poisoned".to_string())?;
        *guard as *mut std::ffi::c_void
    };
    if ptr.is_null() {
        return Err("stream is closed".into());
    }

    let mut samples = vec![0i16; max_samples as usize];
    let mut start_ms = 0i64;
    let mut end_ms = 0i64;
    let mut err_buf = [0 as c_char; 256];

    let n = unsafe {
        gyro_ff_audio_read(
            ptr,
            samples.as_mut_ptr(),
            max_samples,
            &mut start_ms,
            &mut end_ms,
            err_buf.as_mut_ptr(),
            err_buf.len(),
        )
    };
    if n < 0 {
        return Err(err_buf_to_string(&err_buf));
    }
    if n == 0 {
        return Ok(ReadChunk::Eof);
    }

    let count = n as usize;
    let mut pcm_le = Vec::with_capacity(count * 2);
    for &sample in &samples[..count] {
        pcm_le.extend_from_slice(&sample.to_le_bytes());
    }
    Ok(ReadChunk::Samples {
        pcm_le,
        start_ms,
        end_ms,
    })
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn read_stream(_handle: i64, _max_samples: i32) -> Result<ReadChunk, String> {
    Err("FFmpeg audio stream is unavailable in this build".into())
}

#[cfg(gyro_ffmpeg_stream)]
pub fn seek_stream(handle: i64, position_ms: i64) -> Result<(), String> {
    let entry = get_entry(handle).ok_or_else(|| "invalid stream handle".to_string())?;
    let _op = entry
        .op_mutex
        .lock()
        .map_err(|_| "stream op_mutex poisoned".to_string())?;
    let ptr = {
        let guard = entry
            .raw_ptr
            .read()
            .map_err(|_| "stream raw_ptr poisoned".to_string())?;
        *guard as *mut std::ffi::c_void
    };
    if ptr.is_null() {
        return Err("stream is closed".into());
    }

    let mut err_buf = [0 as c_char; 256];
    let rc = unsafe { gyro_ff_audio_seek(ptr, position_ms, err_buf.as_mut_ptr(), err_buf.len()) };
    if rc < 0 {
        Err(err_buf_to_string(&err_buf))
    } else {
        Ok(())
    }
}

#[cfg(not(gyro_ffmpeg_stream))]
pub fn seek_stream(_handle: i64, _position_ms: i64) -> Result<(), String> {
    Err("FFmpeg audio stream is unavailable in this build".into())
}

pub fn cancel_stream(handle: i64) {
    #[cfg(gyro_ffmpeg_stream)]
    if let Some(entry) = get_entry(handle) {
        if let Ok(guard) = entry.raw_ptr.read() {
            let ptr = *guard as *mut std::ffi::c_void;
            if !ptr.is_null() {
                unsafe { gyro_ff_audio_cancel(ptr) };
            }
        }
    }
    #[cfg(not(gyro_ffmpeg_stream))]
    let _ = handle;
}

pub fn close_stream(handle: i64) {
    let removed = streams_map()
        .lock()
        .ok()
        .and_then(|mut m| m.remove(&handle));
    let Some(entry) = removed else {
        return;
    };
    let _op = entry.op_mutex.lock();
    if let Ok(mut guard) = entry.raw_ptr.write() {
        let ptr = *guard as *mut std::ffi::c_void;
        *guard = 0;
        #[cfg(gyro_ffmpeg_stream)]
        if !ptr.is_null() {
            unsafe { gyro_ff_audio_close(ptr) };
        }
        #[cfg(not(gyro_ffmpeg_stream))]
        let _ = ptr;
    };
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_ffmpeg_headers_handles_mpv_prefixed_and_raw_lines() {
        assert_eq!(format_ffmpeg_headers(None), None);
        assert_eq!(format_ffmpeg_headers(Some("   ")), None);
        assert_eq!(
            format_ffmpeg_headers(Some("%25%Authorization: Bearer abc,%11%Cookie: a=1")),
            Some("Authorization: Bearer abc\r\nCookie: a=1\r\n".to_string())
        );
        assert_eq!(
            format_ffmpeg_headers(Some("Authorization: Bearer xyz\nUser-Agent: Gyro\r\n")),
            Some("Authorization: Bearer xyz\r\nUser-Agent: Gyro\r\n".to_string())
        );
    }

    #[test]
    fn close_and_cancel_invalid_handle_are_safe() {
        cancel_stream(999_999);
        close_stream(999_999);
    }
}
