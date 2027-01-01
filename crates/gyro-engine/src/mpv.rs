//! libmpv FFI bindings, dynamic loading and safe lifecycle wrappers

#![cfg_attr(not(target_os = "android"), allow(dead_code))]

use jni::sys::jint;
use libloading::{Library, Symbol};
use std::ffi::{c_char, c_double, c_int, c_void};
use std::sync::atomic::{AtomicBool, AtomicPtr, Ordering};
use std::sync::{Mutex, OnceLock, RwLock, RwLockReadGuard};

use crate::nlog;

// ---------- libmpv constants and types ----------

pub const MPV_FORMAT_NONE: c_int = 0;
pub const MPV_FORMAT_STRING: c_int = 1;
pub const MPV_FORMAT_FLAG: c_int = 3;
pub const MPV_FORMAT_INT64: c_int = 4;
pub const MPV_FORMAT_DOUBLE: c_int = 5;

pub const MPV_EVENT_SHUTDOWN: c_int = 1;
pub const MPV_EVENT_LOG_MESSAGE: c_int = 2;
pub const MPV_EVENT_START_FILE: c_int = 6;
pub const MPV_EVENT_FILE_LOADED: c_int = 8;
pub const MPV_EVENT_END_FILE: c_int = 7;
pub const MPV_END_FILE_REASON_EOF: c_int = 0;
pub const MPV_END_FILE_REASON_STOP: c_int = 2;
pub const MPV_END_FILE_REASON_QUIT: c_int = 3;
pub const MPV_END_FILE_REASON_ERROR: c_int = 4;
pub const MPV_END_FILE_REASON_REDIRECT: c_int = 5;
pub const MPV_EVENT_PLAYBACK_RESTART: c_int = 21;
pub const MPV_EVENT_PROPERTY_CHANGE: c_int = 22;

pub const MPV_AUDIO_TAP_EVENT_PACKET: c_int = 0;
pub const MPV_AUDIO_TAP_EVENT_RESET: c_int = 1;
pub const MPV_AUDIO_TAP_EVENT_EOF: c_int = 2;

#[repr(C)]
pub struct MpvAudioTapPacket {
    pub event: c_int,
    pub stream_index: c_int,
    pub codec_id: c_int,
    pub codec_name: *const c_char,
    pub lav_codecpar: *const c_void,
    pub extradata: *const u8,
    pub extradata_size: c_int,
    pub sample_rate: c_int,
    pub channels: c_int,
    pub block_align: c_int,
    pub pts: c_double,
    pub dts: c_double,
    pub duration: c_double,
    pub data: *const u8,
    pub size: usize,
}

pub type MpvAudioPacketTapFn = unsafe extern "C" fn(*mut c_void, *const MpvAudioTapPacket);

/// Java-side event id for "the first frame of the current file is on screen".
///
/// mpv's own ids stop well below 1000, so the app-defined range is free above it; the Kotlin side
/// declares the same constant.
pub const JAVA_EVENT_FIRST_FRAME: jint = 1002;
/// Publishes the actual backend and failure fact once `mpv_render_context` creation completes; the UI refreshes from it instead of polling.
pub const JAVA_EVENT_RENDER_BACKEND: jint = 1003;

pub const MPV_ERROR_SUCCESS: c_int = 0;
/// Generic mpv failure code. Only for fallback cases such as '`mpv_render_context_create` returned success but gave no context',
/// which must be reported but for which mpv provides no specific error code.
pub const MPV_ERROR_GENERIC: c_int = -20;
pub const MPV_RENDER_PARAM_API_TYPE: c_int = 1;
pub const MPV_RENDER_PARAM_OPENGL_INIT_PARAMS: c_int = 2;
pub const MPV_RENDER_PARAM_OPENGL_FBO: c_int = 3;
pub const MPV_RENDER_PARAM_FLIP_Y: c_int = 4;
pub const MPV_RENDER_PARAM_NEXT_FRAME_INFO: c_int = 11;
pub const MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME: c_int = 12;
pub const MPV_RENDER_PARAM_SKIP_RENDERING: c_int = 13;
pub const MPV_RENDER_PARAM_RENDERER: c_int = 23;
pub const MPV_RENDER_PARAM_OUTPUT_TRANSFORM: c_int = 100;
pub const MPV_RENDER_PARAM_SKIP_USER_SHADERS: c_int = 101;
pub const MPV_RENDER_PARAM_SKIP_SUBTITLES: c_int = 102;

/// `mpv_render_frame_info.flags` bit: the queued "frame" is a redraw, not a new picture.
///
/// render.h: "If set, the frame is not an actual new video frame, but a redraw request. For example
/// if the video is paused, and an option that affects video rendering was changed (or any other
/// reason)". Loading a file is such a reason: mpv redraws the previous file's last frame.
pub const MPV_RENDER_FRAME_INFO_REDRAW: u64 = 1 << 1;
pub const MPV_RENDER_UPDATE_FRAME: u64 = 1;

#[repr(C)]
pub struct MpvEvent {
    pub event_id: c_int,
    pub error: c_int,
    pub reply_userdata: u64,
    pub data: *mut c_void,
}

#[repr(C)]
pub struct MpvEventEndFile {
    pub reason: c_int,
    pub error: c_int,
    pub playlist_entry_id: i64,
    pub playlist_insert_id: i64,
    pub playlist_insert_num_entries: c_int,
}

#[repr(C)]
pub struct MpvRenderParam {
    pub param_type: c_int,
    pub data: *mut c_void,
}

/// Layout of `mpv_render_frame_info` (render.h): `flags`, then the target display time.
#[repr(C)]
pub struct MpvRenderFrameInfo {
    pub flags: u64,
    pub target_time: i64,
}

#[repr(C)]
pub struct MpvOpenGLInitParams {
    pub get_proc_address: unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_void,
    pub get_proc_address_ctx: *mut c_void,
}

#[repr(C)]
pub struct MpvOpenGLFbo {
    pub fbo: c_int,
    pub w: c_int,
    pub h: c_int,
    pub internal_format: c_int,
}

macro_rules! sym {
    ($lib:expr, $name:ident, $ty:ty) => {{
        let s: Symbol<$ty> = match unsafe { $lib.get(stringify!($name).as_bytes()) } {
            Ok(s) => s,
            Err(_) => return Err(format!("symbol {} not found", stringify!($name))),
        };
        *s
    }};
}

pub struct MpvApi {
    pub mpv_create: unsafe extern "C" fn() -> *mut c_void,
    pub mpv_initialize: unsafe extern "C" fn(*mut c_void) -> c_int,
    pub mpv_terminate_destroy: unsafe extern "C" fn(*mut c_void),
    pub mpv_set_option_string:
        unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int,
    pub mpv_command: unsafe extern "C" fn(*mut c_void, *mut *mut c_char) -> c_int,
    pub mpv_get_property:
        unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int,
    pub mpv_set_property:
        unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int,
    pub mpv_observe_property: unsafe extern "C" fn(*mut c_void, u64, *const c_char, c_int) -> c_int,
    pub mpv_unobserve_property: unsafe extern "C" fn(*mut c_void, u64) -> c_int,
    pub mpv_request_log_messages: unsafe extern "C" fn(*mut c_void, *const c_char) -> c_int,
    pub mpv_wait_event: unsafe extern "C" fn(*mut c_void, c_double) -> *mut c_void,
    pub mpv_wakeup: unsafe extern "C" fn(*mut c_void),
    pub mpv_get_time_us: unsafe extern "C" fn(*mut c_void) -> i64,
    pub mpv_render_context_create:
        unsafe extern "C" fn(*mut *mut c_void, *mut c_void, *mut MpvRenderParam) -> c_int,
    pub mpv_render_context_render: unsafe extern "C" fn(*mut c_void, *mut MpvRenderParam) -> c_int,
    pub mpv_render_context_report_swap: unsafe extern "C" fn(*mut c_void),
    pub mpv_render_context_update: unsafe extern "C" fn(*mut c_void) -> u64,
    pub mpv_render_context_get_info: unsafe extern "C" fn(*mut c_void, MpvRenderParam) -> c_int,
    pub mpv_render_context_set_update_callback:
        unsafe extern "C" fn(*mut c_void, Option<unsafe extern "C" fn(*mut c_void)>, *mut c_void),
    pub mpv_render_context_free: unsafe extern "C" fn(*mut c_void),
    pub mpv_free: unsafe extern "C" fn(*mut c_void),
    pub mpv_set_audio_packet_tap: Option<
        unsafe extern "C" fn(*mut c_void, Option<MpvAudioPacketTapFn>, *mut c_void) -> c_int,
    >,
}

unsafe impl Send for MpvApi {}
unsafe impl Sync for MpvApi {}

// ---------- Global state and symbol resolution ----------

pub static G_MPVP: AtomicPtr<c_void> = AtomicPtr::new(std::ptr::null_mut());
/// Protects synchronous JNI operations (`command`, `setOptionString`, `getProperty*`,
/// `setProperty*`, `observeProperty`) against racing with `destroy()` / `create()`'s
/// `safe_terminate_mpv`.
///
/// Short synchronous JNI calls acquire a read lock around their `mpv_*` invocation, while
/// `create()` and `destroy()` take a write lock to atomically swap `G_MPVP` to null and wait for
/// all in-flight synchronous JNI calls to finish before invoking `safe_terminate_mpv`.
/// Note: `event_thread` and `render_thread` do NOT hold this read lock across blocking waits
/// (`mpv_wait_event` / `mpv_render_context_render`), because `safe_terminate_mpv` synchronizes
/// with those two threads explicitly via `mpv_wakeup` + `join` and `RenderCommand::DestroyContext`.
pub static G_MPV_LIFECYCLE: RwLock<usize> = RwLock::new(0);
pub static HANDLE_VALID: AtomicBool = AtomicBool::new(false);

static MPV_LIB: OnceLock<Mutex<Option<Library>>> = OnceLock::new();
static API: OnceLock<MpvApi> = OnceLock::new();

fn mpv_lib() -> Result<&'static Mutex<Option<Library>>, String> {
    let lock = MPV_LIB.get_or_init(|| {
        unsafe {
            if let Ok(avutil) = Library::new("libavutil.so") {
                std::mem::forget(avutil);
            }
        }
        Mutex::new(unsafe { Library::new("libmpv.so").ok() })
    });
    let loaded = lock.lock().map(|g| g.is_some()).unwrap_or(false);
    if !loaded {
        return Err("dlopen libmpv.so failed".into());
    }
    Ok(lock)
}

pub fn cached_api() -> Result<&'static MpvApi, String> {
    if let Some(api) = API.get() {
        return Ok(api);
    }
    let lock = mpv_lib()?;
    let guard = lock.lock().map_err(|_| "mpv lib mutex poisoned")?;
    let lib = match guard.as_ref() {
        Some(l) => l,
        None => return Err("mpv lib unloaded".into()),
    };
    let api = MpvApi {
        mpv_create: sym!(lib, mpv_create, unsafe extern "C" fn() -> *mut c_void),
        mpv_initialize: sym!(
            lib,
            mpv_initialize,
            unsafe extern "C" fn(*mut c_void) -> c_int
        ),
        mpv_terminate_destroy: sym!(
            lib,
            mpv_terminate_destroy,
            unsafe extern "C" fn(*mut c_void)
        ),
        mpv_set_option_string: sym!(
            lib,
            mpv_set_option_string,
            unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int
        ),
        mpv_command: sym!(
            lib,
            mpv_command,
            unsafe extern "C" fn(*mut c_void, *mut *mut c_char) -> c_int
        ),
        mpv_get_property: sym!(
            lib,
            mpv_get_property,
            unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int
        ),
        mpv_set_property: sym!(
            lib,
            mpv_set_property,
            unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int
        ),
        mpv_observe_property: sym!(
            lib,
            mpv_observe_property,
            unsafe extern "C" fn(*mut c_void, u64, *const c_char, c_int) -> c_int
        ),
        mpv_unobserve_property: sym!(
            lib,
            mpv_unobserve_property,
            unsafe extern "C" fn(*mut c_void, u64) -> c_int
        ),
        mpv_request_log_messages: sym!(
            lib,
            mpv_request_log_messages,
            unsafe extern "C" fn(*mut c_void, *const c_char) -> c_int
        ),
        mpv_wait_event: sym!(
            lib,
            mpv_wait_event,
            unsafe extern "C" fn(*mut c_void, c_double) -> *mut c_void
        ),
        mpv_wakeup: sym!(lib, mpv_wakeup, unsafe extern "C" fn(*mut c_void)),
        mpv_get_time_us: sym!(
            lib,
            mpv_get_time_us,
            unsafe extern "C" fn(*mut c_void) -> i64
        ),
        mpv_render_context_create: sym!(
            lib,
            mpv_render_context_create,
            unsafe extern "C" fn(*mut *mut c_void, *mut c_void, *mut MpvRenderParam) -> c_int
        ),
        mpv_render_context_render: sym!(
            lib,
            mpv_render_context_render,
            unsafe extern "C" fn(*mut c_void, *mut MpvRenderParam) -> c_int
        ),
        mpv_render_context_report_swap: sym!(
            lib,
            mpv_render_context_report_swap,
            unsafe extern "C" fn(*mut c_void)
        ),
        mpv_render_context_update: sym!(
            lib,
            mpv_render_context_update,
            unsafe extern "C" fn(*mut c_void) -> u64
        ),
        mpv_render_context_get_info: sym!(
            lib,
            mpv_render_context_get_info,
            unsafe extern "C" fn(*mut c_void, MpvRenderParam) -> c_int
        ),
        mpv_render_context_set_update_callback: sym!(
            lib,
            mpv_render_context_set_update_callback,
            unsafe extern "C" fn(
                *mut c_void,
                Option<unsafe extern "C" fn(*mut c_void)>,
                *mut c_void,
            )
        ),
        mpv_render_context_free: sym!(
            lib,
            mpv_render_context_free,
            unsafe extern "C" fn(*mut c_void)
        ),
        mpv_free: sym!(lib, mpv_free, unsafe extern "C" fn(*mut c_void)),
        mpv_set_audio_packet_tap: unsafe {
            lib.get::<unsafe extern "C" fn(
                *mut c_void,
                Option<MpvAudioPacketTapFn>,
                *mut c_void,
            ) -> c_int>(b"mpv_set_audio_packet_tap")
                .ok()
                .map(|s| *s)
        },
    };
    let _ = API.set(api);
    API.get().ok_or_else(|| "api cache init failed".to_string())
}

pub fn with_api<T>(f: impl FnOnce(&MpvApi) -> T) -> Result<T, String> {
    Ok(f(cached_api()?))
}

/// Runs an mpv call whose result cannot be acted on, but whose failure must not vanish.
///
/// The only way these fail is a missing symbol in libmpv, which used to surface as a silently
/// dead code path: the pipeline kept running with no render context and no explanation.
pub fn with_api_logged(what: &str, f: impl FnOnce(&MpvApi)) {
    if let Err(err) = with_api(f) {
        nlog(&format!("mpv: {what} 无法执行 ({err})"));
    }
}

/// Returns the active raw mpv handle if non-null.
///
/// # Safety
/// The caller must ensure the returned handle outlives its FFI use or hold the lifecycle guard.
pub unsafe fn mpv_handle() -> Result<*mut c_void, String> {
    let p = G_MPVP.load(Ordering::Acquire);
    if p.is_null() {
        Err("mpv handle is null".into())
    } else {
        Ok(p)
    }
}

/// Acquires the lifecycle read guard and returns the active mpv handle if valid.
///
/// Holding the returned [`RwLockReadGuard`] guarantees that `destroy()` / `create()` cannot reach
/// `safe_terminate_mpv` (`mpv_terminate_destroy`) until the caller finishes its `mpv_*` FFI call.
///
/// # Safety
/// The caller must keep the returned guard alive for the duration of any FFI call using the handle.
pub unsafe fn mpv_handle_guarded() -> Result<(RwLockReadGuard<'static, usize>, *mut c_void), String>
{
    let guard = G_MPV_LIFECYCLE
        .read()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let p = G_MPVP.load(Ordering::Acquire);
    if p.is_null() || !HANDLE_VALID.load(Ordering::Acquire) {
        Err("mpv handle is null or invalid".into())
    } else {
        Ok((guard, p))
    }
}

/// How long teardown/create wait for the lifecycle write lock before giving up on the instance.
pub const LIFECYCLE_LOCK_TIMEOUT_MS: u64 = 500;

/// Acquires the lifecycle write lock within [LIFECYCLE_LOCK_TIMEOUT_MS].
///
/// The lock only exists to keep `mpv_terminate_destroy` away from a handle that a JNI call is
/// still using. When a vendor decoder wedges the core, that call never returns and holds the read
/// guard forever — waiting for the write lock would hang the caller for the same reason
/// `mpv_terminate_destroy` would hang. Callers must therefore treat `None` as "abandon", not
/// retry indefinitely.
pub fn try_lock_lifecycle_for_swap() -> Option<std::sync::RwLockWriteGuard<'static, usize>> {
    let deadline =
        std::time::Instant::now() + std::time::Duration::from_millis(LIFECYCLE_LOCK_TIMEOUT_MS);
    loop {
        match G_MPV_LIFECYCLE.try_write() {
            Ok(guard) => return Some(guard),
            Err(_) => {
                if std::time::Instant::now() >= deadline {
                    return None;
                }
                std::thread::sleep(std::time::Duration::from_millis(5));
            }
        }
    }
}

/// Atomically detaches the current mpv handle under the lifecycle write lock so no new guarded
/// JNI call can start and all in-flight guarded JNI calls have completed.
///
/// Returns null when the lock could not be acquired: the instance is wedged by a call that never
/// returns, so it is detached and leaked instead of waiting forever. The caller must skip
/// `mpv_terminate_destroy` in that case.
pub fn take_mpv_handle_for_teardown() -> *mut c_void {
    match try_lock_lifecycle_for_swap() {
        Some(mut guard) => {
            HANDLE_VALID.store(false, Ordering::Release);
            let old = G_MPVP.swap(std::ptr::null_mut(), Ordering::AcqRel);
            *guard = 0;
            old
        }
        None => {
            HANDLE_VALID.store(false, Ordering::Release);
            let _ = G_MPVP.swap(std::ptr::null_mut(), Ordering::AcqRel);
            nlog("teardown: 生命周期锁被卡在 mpv 内的调用占用，放弃等待并泄漏该实例（进程可继续）");
            std::ptr::null_mut()
        }
    }
}
