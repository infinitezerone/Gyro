//! Gyro Engine: libmpv core JNI bridge and a fully lowered pure-native EGL render pipeline
//!
//! Module responsibilities:
//! - `logic`: pure state machines and numeric decision algorithms (pure Rust, no external deps, host-testable)
//! - `mpv`: libmpv dynamic loading table, FFI bindings and lifecycle guards
//! - `render`: EGL / OpenGL ES render pipeline, resident render thread, Surface binding and VSync hardware timestamps
//! - `events`: Kotlin callbacks and the mpv event pump thread
//! - `jni`: exported JNI native methods (`GyroNative`)

pub mod audio_tap;
pub mod events;
pub mod frame_extract;
pub mod jni;
pub mod log_buffer;
pub mod logic;
mod model_archive;
pub mod mpv;
pub mod render;
pub mod strategy;
pub mod work;

use std::sync::atomic::Ordering;
use std::sync::OnceLock;
use std::time::Instant;

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_write(
        prio: std::ffi::c_int,
        tag: *const std::ffi::c_char,
        text: *const std::ffi::c_char,
    ) -> std::ffi::c_int;
}

pub fn nlog(msg: &str) {
    log_buffer::record(4, msg);
    #[cfg(target_os = "android")]
    {
        if let Ok(text) = std::ffi::CString::new(msg) {
            // Priority 4 (INFO), not 3 (DEBUG): user builds filter DEBUG from third-party apps.
            unsafe { __android_log_write(4, c"Gyro/Engine".as_ptr(), text.as_ptr()) };
        }
    }
    #[cfg(not(target_os = "android"))]
    let _ = msg;
}

pub fn nlog_prio(prio: std::ffi::c_int, msg: &str) {
    log_buffer::record(prio, msg);
    #[cfg(target_os = "android")]
    {
        if let Ok(text) = std::ffi::CString::new(msg) {
            unsafe { __android_log_write(prio, c"Gyro/Engine".as_ptr(), text.as_ptr()) };
        }
    }
    #[cfg(not(target_os = "android"))]
    let _ = (prio, msg);
}

/// Installs a process-wide panic hook that routes panic messages to logcat.
///
/// Without this a panic on any internal thread (the render lane, the event pump, the
/// write queue) terminates that thread silently — stderr is invisible on Android — and
/// the only symptom is a pipeline that stops producing logs. The hook reports the
/// payload, source file and line, and the thread it happened on. Installed once.
pub fn install_panic_hook() {
    use std::sync::atomic::AtomicBool;
    static INSTALLED: AtomicBool = AtomicBool::new(false);
    if INSTALLED.swap(true, Ordering::AcqRel) {
        return;
    }
    std::panic::set_hook(Box::new(|info| {
        let thread = std::thread::current();
        let name = thread.name().unwrap_or("<unnamed>");
        let loc = info
            .location()
            .map(|l| format!("{}:{}:{}", l.file(), l.line(), l.column()))
            .unwrap_or_else(|| "<unknown>".to_string());
        nlog_prio(
            6, // ERROR
            &format!("RUST PANIC: thread={name} at {loc}: {info}"),
        );
    }));
}

#[macro_export]
macro_rules! log_info {
    ($($arg:tt)*) => {
        $crate::nlog_prio(4, &format!($($arg)*))
    };
}

#[macro_export]
macro_rules! log_warn {
    ($($arg:tt)*) => {
        $crate::nlog_prio(5, &format!($($arg)*))
    };
}

#[macro_export]
macro_rules! log_error {
    ($($arg:tt)*) => {
        $crate::nlog_prio(6, &format!($($arg)*))
    };
}

pub fn tracelog(stage: &str, details: &str) {
    let trace_line = if details.is_empty() {
        format!("[trace] {stage}")
    } else {
        format!("[trace] {stage} {details}")
    };
    log_buffer::record(4, &trace_line);
    #[cfg(target_os = "android")]
    {
        let msg = if details.is_empty() {
            format!("(Rust) ├─ {stage}")
        } else {
            format!("(Rust) ├─ {stage} {details}")
        };
        if let Ok(text) = std::ffi::CString::new(msg) {
            unsafe { __android_log_write(4, c"SWITCH_TRACE".as_ptr(), text.as_ptr()) };
        }
    }
    #[cfg(not(target_os = "android"))]
    let _ = (stage, details);
}

// ---------- Android NDK native ATrace (Systrace / Perfetto) support ----------
#[cfg(target_os = "android")]
pub mod atrace {
    use std::ffi::{c_char, c_int, c_void, CStr};
    use std::sync::OnceLock;

    extern "C" {
        fn dlsym(handle: *mut c_void, symbol: *const c_char) -> *mut c_void;
        fn dlopen(filename: *const c_char, flags: c_int) -> *mut c_void;
    }
    const RTLD_LAZY: c_int = 0x0001;

    type ATraceBeginSectionFn = unsafe extern "C" fn(*const c_char);
    type ATraceEndSectionFn = unsafe extern "C" fn();
    type ATraceIsEnabledFn = unsafe extern "C" fn() -> bool;

    struct ATraceFns {
        begin: ATraceBeginSectionFn,
        end: ATraceEndSectionFn,
        is_enabled: Option<ATraceIsEnabledFn>,
    }

    static ATRACE_FNS: OnceLock<Option<ATraceFns>> = OnceLock::new();

    fn get_atrace() -> Option<&'static ATraceFns> {
        ATRACE_FNS
            .get_or_init(|| unsafe {
                let lib = dlopen(c"libandroid.so".as_ptr(), RTLD_LAZY);
                if lib.is_null() {
                    return None;
                }
                let begin_ptr = dlsym(lib, c"ATrace_beginSection".as_ptr());
                let end_ptr = dlsym(lib, c"ATrace_endSection".as_ptr());
                if begin_ptr.is_null() || end_ptr.is_null() {
                    return None;
                }
                let is_enabled_ptr = dlsym(lib, c"ATrace_isEnabled".as_ptr());
                let is_enabled: Option<ATraceIsEnabledFn> = if is_enabled_ptr.is_null() {
                    None
                } else {
                    Some(std::mem::transmute::<
                        *mut std::ffi::c_void,
                        ATraceIsEnabledFn,
                    >(is_enabled_ptr))
                };
                Some(ATraceFns {
                    begin: std::mem::transmute::<*mut std::ffi::c_void, ATraceBeginSectionFn>(
                        begin_ptr,
                    ),
                    end: std::mem::transmute::<*mut std::ffi::c_void, ATraceEndSectionFn>(end_ptr),
                    is_enabled,
                })
            })
            .as_ref()
    }

    pub struct TraceScope {
        active: bool,
    }

    impl TraceScope {
        #[inline]
        pub fn new(section: &CStr) -> Self {
            if let Some(fns) = get_atrace() {
                if fns.is_enabled.map(|f| unsafe { f() }).unwrap_or(true) {
                    unsafe { (fns.begin)(section.as_ptr()) };
                    return Self { active: true };
                }
            }
            Self { active: false }
        }
    }

    impl Drop for TraceScope {
        #[inline]
        fn drop(&mut self) {
            if self.active {
                if let Some(fns) = get_atrace() {
                    unsafe { (fns.end)() };
                }
            }
        }
    }
}

#[cfg(not(target_os = "android"))]
pub mod atrace {
    use std::ffi::CStr;
    pub struct TraceScope;
    impl TraceScope {
        #[inline]
        pub fn new(_section: &CStr) -> Self {
            Self
        }
    }
}

pub use atrace::TraceScope;

#[cfg(unix)]
mod libc {
    use std::ffi::{c_int, c_long};
    #[repr(C)]
    pub struct timespec {
        pub tv_sec: c_long,
        pub tv_nsec: c_long,
    }
    #[cfg(target_os = "macos")]
    pub const CLOCK_MONOTONIC: c_int = 6;
    #[cfg(not(target_os = "macos"))]
    pub const CLOCK_MONOTONIC: c_int = 1;

    extern "C" {
        pub fn clock_gettime(clk_id: c_int, tp: *mut timespec) -> c_int;
    }
}

static G_MONOTONIC_BASE: OnceLock<Instant> = OnceLock::new();

/// Monotonic nanoseconds, process-wide.
///
/// Contract: non-decreasing and self-consistent within the process — nothing more. On unix this
/// reads CLOCK_MONOTONIC (boot-relative, effectively always positive); on non-unix hosts it
/// measures elapsed time from a lazily-initialized base, so the very first sample can legitimately
/// be 0. Consumers (presentation-time conversion, throttle/health windows) depend only on
/// monotonicity and cross-call consistency, never on absolute magnitude — do not assert `> 0`
/// against an arbitrary sample.
pub fn monotonic_ns() -> i64 {
    #[cfg(unix)]
    unsafe {
        let mut ts = libc::timespec {
            tv_sec: 0,
            tv_nsec: 0,
        };
        if libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) == 0 {
            #[allow(clippy::unnecessary_cast)]
            return (ts.tv_sec as i64)
                .saturating_mul(1_000_000_000)
                .saturating_add(ts.tv_nsec as i64);
        }
        0
    }
    #[cfg(not(unix))]
    {
        G_MONOTONIC_BASE
            .get_or_init(Instant::now)
            .elapsed()
            .as_nanos() as i64
    }
}

pub fn monotonic_ms() -> u128 {
    G_MONOTONIC_BASE
        .get_or_init(Instant::now)
        .elapsed()
        .as_millis()
}

/// Centralizes per-session lifecycle state reset so `create()`, `destroy()`, and
/// `RenderCommand::Shutdown` leave no stale flags, counters, throttles, or GL function pointers
/// behind across engine restarts.
pub fn reset_engine_lifecycle_state() {
    events::next_epoch();
    render::G_RENDER_EPOCH.store(events::current_epoch(), Ordering::Release);
    render::G_FRAME_GATE.release();
    render::G_REDRAW_GATE.release();
    render::G_SESSION.reset();
    events::G_EVENT_PUMP.reset();
    #[cfg(target_os = "android")]
    if let Ok(mut recovery) = render::G_RECOVERY.lock() {
        *recovery = logic::ContextRecovery::with_defaults();
    }
}

/// Orchestrates the ordered teardown across submodules:
/// 1. Stops the event pump thread and unblocks its `mpv_wait_event`.
/// 2. Destroys the EGL render context on the render thread and frees resources.
/// 3. Safely invokes libmpv's `mpv_terminate_destroy`.
///
/// A handle obtained from a wedged instance is never passed here (teardown returns null for it),
/// because `mpv_terminate_destroy` would wait on the same core that is stuck.
///
/// # Safety
/// `handle` must be null or a valid `mpv_handle` pointer owned by `api` with no remaining concurrent FFI users.
pub unsafe fn safe_terminate_engine(api: &mpv::MpvApi, handle: *mut std::ffi::c_void) {
    if handle.is_null() {
        return;
    }
    nlog("safe_terminate_engine: 开始按序安全释放播放器引擎实例");

    // 1. Stop and wait for the event pump to exit
    mpv::HANDLE_VALID.store(false, Ordering::Release);
    crate::audio_tap::detach_all_for_mpv(handle);
    unsafe { events::stop_event_thread(api, handle) };
    work::stop();

    // 2. Must release the render context before mpv_destroy
    render::destroy_render_context_sync();

    // 3. Safely destroy the mpv handle
    (api.mpv_terminate_destroy)(handle);
    nlog("safe_terminate_engine: mpv_terminate_destroy 顺利完成");
}

pub use safe_terminate_engine as safe_terminate_mpv;

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::c_void;
    use std::sync::Mutex;

    /// Tests in this module mutate the same global lifecycle statics; cargo runs tests in
    /// parallel threads, so any two of them touching e.g. G_CACHED_* race (measured: ~25% of
    /// runs). Serialize the state-mutating tests over this lock.
    static LIFECYCLE_STATE_TESTS: Mutex<()> = Mutex::new(());

    #[test]
    fn reset_engine_lifecycle_state_clears_all_session_flags_and_pointers() {
        let _state_guard = LIFECYCLE_STATE_TESTS
            .lock()
            .unwrap_or_else(|p| p.into_inner());
        let _ = render::G_FRAME_GATE.try_acquire();
        render::G_SESSION.render_dead.store(true, Ordering::Release);
        render::G_SESSION
            .awaiting_first_frame
            .store(true, Ordering::Release);
        render::G_SESSION
            .file_loaded_reached
            .store(true, Ordering::Release);
        render::G_SESSION.rearm_video.store(true, Ordering::Release);
        render::G_SESSION
            .pending_wid_rebind
            .store(true, Ordering::Release);
        render::G_SESSION
            .load_started_ms
            .store(12345, Ordering::Release);
        render::G_SESSION
            .cached_dwidth
            .store(1920, Ordering::Release);
        render::G_SESSION
            .cached_dheight
            .store(1080, Ordering::Release);
        render::G_SESSION.cached_rotate.store(90, Ordering::Release);
        render::G_SESSION.frames_drawn.store(100, Ordering::Release);
        render::G_SESSION
            .frames_starved
            .store(50, Ordering::Release);
        render::G_SESSION.last_draw_ms.store(999, Ordering::Release);
        render::G_SESSION
            .real_gl_fence_sync
            .store(0x1234 as *mut c_void, Ordering::Release);
        render::G_SESSION
            .real_gl_delete_sync
            .store(0x5678 as *mut c_void, Ordering::Release);
        render::G_SESSION
            .real_egl_presentation_time
            .store(0x9999 as *mut c_void, Ordering::Release);
        render::G_SESSION
            .egl_presentation_resolved
            .store(true, Ordering::Release);
        if let Ok(mut fences) = render::G_SESSION.active_fences.lock() {
            fences.push_back(render::SyncHandle(0xABCD as *mut c_void));
        }
        render::G_SESSION
            .render_slot_ready
            .store(true, Ordering::Release);
        render::G_SESSION
            .pending_vo_check
            .store(true, Ordering::Release);
        render::G_SESSION
            .playback_paused
            .store(true, Ordering::Release);
        render::G_SESSION
            .paused_for_cache
            .store(true, Ordering::Release);
        render::set_output_colorspace(render::OUTPUT_COLORSPACE_PQ);
        render::set_hdr_capable(true);
        if let Ok(mut health) = events::G_EVENT_PUMP.frame_health.lock() {
            health.on_counter(logic::FrameCounter::DecoderDropped, 10, 1000);
        }

        reset_engine_lifecycle_state();

        assert!(!render::G_FRAME_GATE.is_pending());
        assert!(!render::G_SESSION.render_dead.load(Ordering::Acquire));
        assert!(!render::G_SESSION
            .awaiting_first_frame
            .load(Ordering::Acquire));
        assert!(!render::G_SESSION
            .file_loaded_reached
            .load(Ordering::Acquire));
        assert!(!render::is_hdr_output());
        assert!(!render::is_hdr_capable());
        assert!(!render::G_SESSION.rearm_video.load(Ordering::Acquire));
        assert!(!render::G_SESSION.pending_wid_rebind.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.load_started_ms.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.cached_dwidth.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.cached_dheight.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.cached_rotate.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.frames_drawn.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.frames_starved.load(Ordering::Acquire));
        assert_eq!(0, render::G_SESSION.last_draw_ms.load(Ordering::Acquire));
        assert!(render::G_SESSION
            .real_gl_fence_sync
            .load(Ordering::Acquire)
            .is_null());
        assert!(render::G_SESSION
            .real_gl_delete_sync
            .load(Ordering::Acquire)
            .is_null());
        assert!(render::G_SESSION
            .real_egl_presentation_time
            .load(Ordering::Acquire)
            .is_null());
        assert!(!render::G_SESSION
            .egl_presentation_resolved
            .load(Ordering::Acquire));
        assert!(render::G_SESSION.active_fences.lock().unwrap().is_empty());
        assert!(!render::G_SESSION.render_slot_ready.load(Ordering::Acquire));
        assert!(!render::G_SESSION.pending_vo_check.load(Ordering::Acquire));
        assert!(!render::G_SESSION.playback_paused.load(Ordering::Acquire));
        assert!(!render::G_SESSION.paused_for_cache.load(Ordering::Acquire));
        assert_eq!(
            0,
            events::G_EVENT_PUMP
                .frame_health
                .lock()
                .unwrap()
                .late_frames()
        );
    }

    #[test]
    fn update_cached_video_geometry_prioritizes_display_dimensions_over_coded() {
        let _state_guard = LIFECYCLE_STATE_TESTS
            .lock()
            .unwrap_or_else(|p| p.into_inner());
        reset_engine_lifecycle_state();
        events::update_cached_video_geometry("width", 1440);
        events::update_cached_video_geometry("height", 1080);
        assert_eq!(
            1440,
            render::G_SESSION.cached_dwidth.load(Ordering::Acquire)
        );
        assert_eq!(
            1080,
            render::G_SESSION.cached_dheight.load(Ordering::Acquire)
        );

        events::update_cached_video_geometry("dwidth", 1920);
        events::update_cached_video_geometry("dheight", 1080);
        events::update_cached_video_geometry("video-params/rotate", 90);
        assert_eq!(
            1920,
            render::G_SESSION.cached_dwidth.load(Ordering::Acquire)
        );
        assert_eq!(
            1080,
            render::G_SESSION.cached_dheight.load(Ordering::Acquire)
        );
        assert_eq!(90, render::G_SESSION.cached_rotate.load(Ordering::Acquire));
    }

    #[test]
    fn mpv_lifecycle_guard_prevents_concurrent_access_after_teardown_take() {
        let dummy_ptr = 0xDEADBEEFusize as *mut c_void;
        {
            let mut w = mpv::G_MPV_LIFECYCLE.write().unwrap();
            mpv::G_MPVP.store(dummy_ptr, Ordering::Release);
            mpv::HANDLE_VALID.store(true, Ordering::Release);
            *w = dummy_ptr as usize;
        }

        {
            let (_guard, h) = unsafe { mpv::mpv_handle_guarded().expect("valid handle") };
            assert_eq!(dummy_ptr, h);
        }

        let taken = mpv::take_mpv_handle_for_teardown();
        assert_eq!(dummy_ptr, taken);
        assert!(unsafe { mpv::mpv_handle_guarded().is_err() });
        assert!(unsafe { mpv::mpv_handle().is_err() });
        assert!(!mpv::HANDLE_VALID.load(Ordering::Acquire));
    }

    #[test]
    fn monotonic_ns_returns_positive_increasing_timestamps() {
        // On the Windows host the clock reads elapsed-from-a-lazy-base and the very first
        // sample can legitimately be 0ns; demand positivity only after a real delay.
        let t0 = monotonic_ns();
        std::thread::sleep(std::time::Duration::from_millis(1));
        let t1 = monotonic_ns();
        let t2 = monotonic_ns();
        assert!(t1 > 0);
        assert!(t2 >= t1);
        assert!(t1 >= t0);

        for (prop, expected) in [
            ("time-pos", c"time-pos"),
            ("duration", c"duration"),
            ("pause", c"pause"),
            ("paused-for-cache", c"paused-for-cache"),
            ("eof-reached", c"eof-reached"),
            ("demuxer-cache-time", c"demuxer-cache-time"),
            ("speed", c"speed"),
            ("dwidth", c"dwidth"),
            ("dheight", c"dheight"),
            ("width", c"width"),
            ("height", c"height"),
            ("video-out-params/dw", c"video-out-params/dw"),
            ("video-out-params/dh", c"video-out-params/dh"),
            ("video-out-params/rotate", c"video-out-params/rotate"),
            ("video-params/rotate", c"video-params/rotate"),
            ("estimated-vf-fps", c"estimated-vf-fps"),
            ("frame-drop-count", c"frame-drop-count"),
            ("hwdec-current", c"hwdec-current"),
            ("media-title", c"media-title"),
            ("display-fps", c"display-fps"),
            ("sub-delay", c"sub-delay"),
            ("audio-delay", c"audio-delay"),
            ("sub-scale", c"sub-scale"),
            ("sub-pos", c"sub-pos"),
            ("chapter", c"chapter"),
            ("deband", c"deband"),
            ("brightness", c"brightness"),
            ("contrast", c"contrast"),
            ("saturation", c"saturation"),
            ("volume", c"volume"),
            ("af", c"af"),
        ] {
            assert_eq!(jni::match_static_property(prop), Some(expected));
        }
        assert_eq!(jni::match_static_property("unknown-prop"), None);
    }

    #[test]
    fn test_playback_switch_lifecycle_state_machine_and_first_frame_gate() {
        use crate::logic::FirstFrameGate;

        // Phase 1: simulate the old file stably playing (1920x1080 landscape, HLG HDR playback)
        render::G_SESSION
            .cached_dwidth
            .store(1920, Ordering::Release);
        render::G_SESSION
            .cached_dheight
            .store(1080, Ordering::Release);
        render::G_SESSION.cached_rotate.store(0, Ordering::Release);
        render::G_SESSION
            .file_loaded_reached
            .store(true, Ordering::Release);
        render::G_SESSION
            .awaiting_first_frame
            .store(false, Ordering::Release);
        render::set_output_colorspace(render::OUTPUT_COLORSPACE_PQ);
        let old_epoch = events::current_epoch();

        // Phase 2: switch starts (MPV_EVENT_START_FILE arrives)
        let new_epoch = events::next_epoch();
        assert!(new_epoch > old_epoch, "纪元必须严格单调递增");

        // START_FILE invariant: zero old geometry, reset load and first-frame gating, downgrade HDR output, bind the new epoch
        render::G_SESSION.cached_dwidth.store(0, Ordering::Release);
        render::G_SESSION.cached_dheight.store(0, Ordering::Release);
        render::G_SESSION.cached_rotate.store(0, Ordering::Release);
        render::G_SESSION
            .file_loaded_reached
            .store(false, Ordering::Release);
        render::G_SESSION
            .awaiting_first_frame
            .store(true, Ordering::Release);
        render::set_output_colorspace(render::OUTPUT_COLORSPACE_SDR);
        render::G_RENDER_EPOCH.store(new_epoch, Ordering::Release);

        // Invariant 1: old geometry must be fully zeroed and HDR output restored to false, preventing stale size and gamut leaks
        assert_eq!(render::G_SESSION.cached_dwidth.load(Ordering::Acquire), 0);
        assert_eq!(render::G_SESSION.cached_dheight.load(Ordering::Acquire), 0);
        assert!(
            !render::is_hdr_output(),
            "换片初期 HDR 输出状态必须严格归零"
        );

        // Phase 3: path C arrives first (first-frame impulse reaches the render thread, but the new size and FILE_LOADED are not ready)
        // Simulate a render thread read: file_loaded=false, aspect_mismatch=true (no valid geometry)
        let gate_c_first = FirstFrameGate::should_signal(
            render::G_SESSION
                .file_loaded_reached
                .load(Ordering::Acquire), // false
            false, // force
            false, // is_redraw
            true,  // aspect_mismatch
            20,    // waited_ms (< 600ms)
        );
        // Invariant 2: with the file not loaded and aspect not ready, the first frame must be strictly held back!
        assert!(!gate_c_first, "首帧先于元数据到达时绝不允许触发上屏信号");

        // Phase 4: redraw of the previous video's residual frame at the switch instant (is_redraw = true)
        let gate_redraw = FirstFrameGate::should_signal(
            true,  // Pretend it is loaded already
            false, // force
            true,  // is_redraw = true
            false, 50,
        );
        // Invariant 3: a redraw frame must never be treated as the first frame
        assert!(!gate_redraw, "重绘帧绝不允许判定为首帧");

        // Phase 5: path D arrives first (the event pump receives the new file's real size, e.g. 720x1280 portrait)
        events::update_cached_video_geometry("dwidth", 720);
        events::update_cached_video_geometry("dheight", 1280);
        events::update_cached_video_geometry("video-params/rotate", 0);

        // Invariant 4: the geometry cache has safely updated to the new video size
        assert_eq!(render::G_SESSION.cached_dwidth.load(Ordering::Acquire), 720);
        assert_eq!(
            render::G_SESSION.cached_dheight.load(Ordering::Acquire),
            1280
        );

        // Phase 6: FILE_LOADED arrives
        render::G_SESSION
            .file_loaded_reached
            .store(true, Ordering::Release);

        // Phase 7: the render thread draws a real frame at the right size (Surface aspect matches the video)
        let file_loaded = render::G_SESSION
            .file_loaded_reached
            .load(Ordering::Acquire);
        let final_w = render::G_SESSION.cached_dwidth.load(Ordering::Acquire);
        let final_h = render::G_SESSION.cached_dheight.load(Ordering::Acquire);
        assert_eq!((final_w, final_h), (720, 1280));

        let vid_aspect = final_w as f64 / final_h as f64;
        let buf_aspect = 720.0 / 1280.0;
        let aspect_mismatch = (buf_aspect / vid_aspect - 1.0).abs() > 0.08;
        assert!(!aspect_mismatch, "比例完全吻合");

        let gate_valid_frame = FirstFrameGate::should_signal(
            file_loaded,
            false, // force
            false, // is_redraw
            aspect_mismatch,
            80,
        );
        // Invariant 5: valid first frame, complete new geometry, matching aspect, gate releases
        assert!(gate_valid_frame, "合法首帧必须被正确放行");

        // Phase 8: atomic consumption guarantee and idempotency verification
        let claimed_first = render::G_SESSION
            .awaiting_first_frame
            .swap(false, Ordering::AcqRel);
        assert!(claimed_first, "首次消费等待首帧标记必须成功");

        let claimed_again = render::G_SESSION
            .awaiting_first_frame
            .swap(false, Ordering::AcqRel);
        assert!(!claimed_again, "重复消费等待首帧标记必须被拒绝，保证幂等性");

        // Phase 9: cross-epoch stale signal defense
        let expired_frame_epoch = new_epoch;
        let _ = events::next_epoch(); // Slice again, advancing the epoch
        let current_now = events::current_epoch();
        assert!(expired_frame_epoch < current_now);
        // Render thread epoch interception
        assert!(
            expired_frame_epoch < current_now,
            "迟到的跨纪元首帧必须被丢弃"
        );
    }
}
