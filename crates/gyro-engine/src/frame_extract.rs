//! Native FFmpeg single-frame video thumbnail extractor (`c/ffmpeg_audio_stream.c`).
//!
//! Decodes one representative frame from any local container supported by the bundled FFmpeg
//! libraries (including MPEG-TS H.264/HEVC, MKV, MP4, MOV, WebM, FLV, AVI) and returns tightly
//! packed RGBA8888 pixels scaled to fit within `(max_width, max_height)`.

#![cfg_attr(not(gyro_ffmpeg_stream), allow(dead_code, unused_imports))]

use std::ffi::{c_char, CStr, CString};

#[cfg(gyro_ffmpeg_stream)]
extern "C" {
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
}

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
    if rc != 0 || out_rgba.is_null() || out_w <= 0 || out_h <= 0 {
        if !out_rgba.is_null() {
            unsafe { gyro_ff_free_frame_buf(out_rgba) };
        }
        let msg = unsafe { CStr::from_ptr(err_buf.as_ptr()) }
            .to_string_lossy()
            .into_owned();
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

#[cfg(not(gyro_ffmpeg_stream))]
pub fn extract_video_frame(
    _path: &str,
    _max_width: i32,
    _max_height: i32,
) -> Result<ExtractedFrame, String> {
    Err("native FFmpeg frame extraction unavailable".to_string())
}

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
}
