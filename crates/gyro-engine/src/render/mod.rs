//! Gyro Engine native render subsystem
//!
//! Module layout:
//! - `types`: EGL / NDK base types, constants and FFI extern linkage
//! - `egl`: EGL context, SurfaceSlot and the EglRenderStrategy implementation
//! - `frame`: frame drawing, eglPresentationTime hardware phase-lock, Fence management and context-loss recovery
//! - `probe`: offscreen GPU driver environment probe (vendor, model, zero-copy capability)
//! - `thread`: resident render thread `gyro-render`, command queue and strategy dispatch loop

pub mod blit;
pub mod egl;
pub mod frame;
pub mod probe;
pub mod thread;
pub mod transform;
pub mod types;

use std::collections::VecDeque;
use std::ffi::c_void;
use std::sync::atomic::{
    AtomicBool, AtomicI32, AtomicI64, AtomicPtr, AtomicU64, AtomicU8, Ordering,
};
use std::sync::Mutex;

// ---------- Re-export public API, keeping full backward compatibility ----------

pub use self::egl::{
    choose_egl_config, egl_error_name, window_ref, EglRenderStrategy, SurfaceSlot,
    WINDOW_REF_BALANCE,
};
pub use self::frame::{
    compute_monotonic_presentation_ns, drain_active_fences, draw_frame_native,
    ensure_render_context, free_render_context, get_egl_presentation_time_fn, mpv_update_callback,
    skip_frame_native, EglPresentationTimeAndroidFn, SyncHandle, G_RECOVERY, MAX_TRACKED_FENCES,
};
pub use self::probe::{G_GPU_RENDERER, G_GPU_VENDOR, G_ZERO_COPY_SAFE};
pub use self::thread::{
    capture_frame_sync, clear_render_thread, destroy_render_context_sync, detach_surface_sync,
    ensure_render_thread, native_render_loop, render_sender, request_redraw, RenderCommand,
    G_FRAME_GATE, G_REDRAW_GATE,
};
pub use self::transform::{get_content_transform, set_content_transform, ContentTransform};
pub use self::types::*;
pub use crate::strategy::{DrawOutcome, RenderBackend, RenderStrategy};

// ---------- Render thread session state ----------

pub struct SessionState {
    pub frames_drawn: AtomicU64,
    pub frames_starved: AtomicU64,
    pub last_draw_ms: AtomicU64,
    pub rearm_video: AtomicBool,
    pub pending_wid_rebind: AtomicBool,
    pub awaiting_first_frame: AtomicBool,
    pub file_loaded_reached: AtomicBool,
    pub load_started_ms: AtomicU64,
    pub cached_dwidth: AtomicI64,
    pub cached_dheight: AtomicI64,
    pub cached_rotate: AtomicI64,
    pub render_dead: AtomicBool,
    pub real_gl_fence_sync: AtomicPtr<c_void>,
    pub real_gl_delete_sync: AtomicPtr<c_void>,
    pub real_egl_presentation_time: AtomicPtr<c_void>,
    pub egl_presentation_resolved: AtomicBool,
    pub active_fences: Mutex<VecDeque<SyncHandle>>,
    pub render_slot_ready: AtomicBool,
    pub pending_vo_check: AtomicBool,
    pub playback_paused: AtomicBool,
    pub paused_for_cache: AtomicBool,
    pub pending_shader_restore: AtomicBool,
    pub shader_restore_due: AtomicBool,
    /// Output colorspace, see `OUTPUT_COLORSPACE_*`. Replaces the old `hdr_output` boolean: HLG and PQ
    /// need different window surface colorspaces, which one bool cannot express.
    pub output_colorspace: AtomicU8,
    pub hdr_capable: AtomicBool,
    /// EGL extension probe bitmask: bits other than `COLORSPACE_PROBED_BIT` are meaningless until it is set.
    pub hdr_colorspace_support: AtomicU8,
    /// Desired mpv render backend from the user (`MPV_RENDERER_GPU` = 0, `MPV_RENDERER_GPU_NEXT` = 1).
    pub desired_mpv_renderer: AtomicU8,
    /// Backend actually used by the currently active mpv_render_context.
    pub active_mpv_renderer: AtomicU8,
    /// Config value actually attempted at the last context creation (success or failure).
    ///
    /// Named 'attempted' rather than 'applied': it is also written when creation fails, recording that 'this config value has been tried',
    /// to avoid tearing down and recreating the same failing tier on every attach.
    pub attempted_mpv_renderer: AtomicU8,
    /// mpv error code of the last context creation for the desired backend; 0 means no failure.
    pub last_renderer_error: AtomicI32,
    /// Whether `mpv_render_context` has been created.
    ///
    /// loadfile must wait for it to be true: mpv's render API requires a context before vo can initialize, and
    /// `AttachSurface` is posted asynchronously to the render thread while `gpu-next` takes 20+ms to create the context; that window
    /// is enough for the main thread to dispatch loadfile, making vo init fail and rearm retry (one black frame).
    pub render_context_ready: AtomicBool,
}

impl Default for SessionState {
    fn default() -> Self {
        Self::new()
    }
}

impl SessionState {
    pub const fn new() -> Self {
        Self {
            frames_drawn: AtomicU64::new(0),
            frames_starved: AtomicU64::new(0),
            last_draw_ms: AtomicU64::new(0),
            rearm_video: AtomicBool::new(false),
            pending_wid_rebind: AtomicBool::new(false),
            awaiting_first_frame: AtomicBool::new(false),
            file_loaded_reached: AtomicBool::new(false),
            load_started_ms: AtomicU64::new(0),
            cached_dwidth: AtomicI64::new(0),
            cached_dheight: AtomicI64::new(0),
            cached_rotate: AtomicI64::new(0),
            render_dead: AtomicBool::new(false),
            real_gl_fence_sync: AtomicPtr::new(std::ptr::null_mut()),
            real_gl_delete_sync: AtomicPtr::new(std::ptr::null_mut()),
            real_egl_presentation_time: AtomicPtr::new(std::ptr::null_mut()),
            egl_presentation_resolved: AtomicBool::new(false),
            active_fences: Mutex::new(VecDeque::new()),
            render_slot_ready: AtomicBool::new(false),
            pending_vo_check: AtomicBool::new(false),
            playback_paused: AtomicBool::new(false),
            paused_for_cache: AtomicBool::new(false),
            pending_shader_restore: AtomicBool::new(false),
            shader_restore_due: AtomicBool::new(false),
            output_colorspace: AtomicU8::new(OUTPUT_COLORSPACE_SDR),
            hdr_capable: AtomicBool::new(false),
            hdr_colorspace_support: AtomicU8::new(0),
            desired_mpv_renderer: AtomicU8::new(MPV_RENDERER_GPU),
            active_mpv_renderer: AtomicU8::new(MPV_RENDERER_GPU),
            attempted_mpv_renderer: AtomicU8::new(MPV_RENDERER_UNKNOWN),
            last_renderer_error: AtomicI32::new(0),
            render_context_ready: AtomicBool::new(false),
        }
    }

    pub fn reset(&self) {
        self.frames_drawn.store(0, Ordering::Release);
        self.frames_starved.store(0, Ordering::Release);
        self.last_draw_ms.store(0, Ordering::Release);
        self.rearm_video.store(false, Ordering::Release);
        self.pending_wid_rebind.store(false, Ordering::Release);
        self.awaiting_first_frame.store(false, Ordering::Release);
        self.file_loaded_reached.store(false, Ordering::Release);
        self.load_started_ms.store(0, Ordering::Release);
        self.cached_dwidth.store(0, Ordering::Release);
        self.cached_dheight.store(0, Ordering::Release);
        self.cached_rotate.store(0, Ordering::Release);
        self.render_dead.store(false, Ordering::Release);
        self.real_gl_fence_sync
            .store(std::ptr::null_mut(), Ordering::Release);
        self.real_gl_delete_sync
            .store(std::ptr::null_mut(), Ordering::Release);
        self.real_egl_presentation_time
            .store(std::ptr::null_mut(), Ordering::Release);
        self.egl_presentation_resolved
            .store(false, Ordering::Release);
        if let Ok(mut fences) = self.active_fences.lock() {
            fences.clear();
        }
        self.render_slot_ready.store(false, Ordering::Release);
        self.pending_vo_check.store(false, Ordering::Release);
        self.playback_paused.store(false, Ordering::Release);
        self.paused_for_cache.store(false, Ordering::Release);
        self.pending_shader_restore.store(false, Ordering::Release);
        self.shader_restore_due.store(false, Ordering::Release);
        self.output_colorspace
            .store(OUTPUT_COLORSPACE_SDR, Ordering::Release);
        self.hdr_capable.store(false, Ordering::Release);
        self.desired_mpv_renderer
            .store(MPV_RENDERER_GPU, Ordering::Release);
        self.active_mpv_renderer
            .store(MPV_RENDERER_GPU, Ordering::Release);
        self.attempted_mpv_renderer
            .store(MPV_RENDERER_UNKNOWN, Ordering::Release);
        self.last_renderer_error.store(0, Ordering::Release);
        self.render_context_ready.store(false, Ordering::Release);
    }
}

// ---------- mpv_render_context backend selection ----------

pub const MPV_RENDERER_GPU: u8 = 0;
pub const MPV_RENDERER_GPU_NEXT: u8 = 1;
/// No config value attempted yet (initial value after a session reset), distinct from 'tried gpu'.
pub const MPV_RENDERER_UNKNOWN: u8 = 2;

fn normalize_mpv_renderer(backend: u8) -> u8 {
    match backend {
        MPV_RENDERER_GPU_NEXT => MPV_RENDERER_GPU_NEXT,
        _ => MPV_RENDERER_GPU,
    }
}

/// One consistent read of the render backend and render-context state.
///
/// These five fields are five sides of one fact, but they live in five separate atomics. The writer
/// orders them active -> attempted -> error and the reader used to have to trust that order across
/// four separate JNI calls; a context creation landing between two of those calls
/// (attach followed immediately by a backend switch) yielded a half-new snapshot. Reads go through
/// [render_backend_snapshot] and writes through [update_render_backend], both under one lock.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct RenderBackendSnapshot {
    pub desired: u8,
    pub active: u8,
    pub attempted: u8,
    pub error: i32,
    pub context_ready: bool,
}

/// Guards batch reads and batch writes only. `active_mpv_renderer()` is read every frame from the
/// render thread and must never take a lock: the field it reads changes at most once per batch, so
/// a single load always observes one completed write.
static RENDER_BACKEND_LOCK: Mutex<()> = Mutex::new(());

fn read_render_backend_unlocked() -> RenderBackendSnapshot {
    RenderBackendSnapshot {
        desired: G_SESSION.desired_mpv_renderer.load(Ordering::Acquire),
        active: G_SESSION.active_mpv_renderer.load(Ordering::Acquire),
        attempted: G_SESSION.attempted_mpv_renderer.load(Ordering::Acquire),
        error: G_SESSION.last_renderer_error.load(Ordering::Acquire),
        context_ready: G_SESSION.render_context_ready.load(Ordering::Acquire),
    }
}

/// Read every backend field in one batch, so the caller never sees a creation in progress.
pub fn render_backend_snapshot() -> RenderBackendSnapshot {
    let _guard = RENDER_BACKEND_LOCK
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    read_render_backend_unlocked()
}

/// Write a batch of backend fields at once. `update` receives the current snapshot, so a caller
/// only names the fields it owns.
pub fn update_render_backend(update: impl FnOnce(&mut RenderBackendSnapshot)) {
    let _guard = RENDER_BACKEND_LOCK
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    let mut snapshot = read_render_backend_unlocked();
    update(&mut snapshot);
    G_SESSION
        .desired_mpv_renderer
        .store(snapshot.desired, Ordering::Release);
    G_SESSION
        .attempted_mpv_renderer
        .store(snapshot.attempted, Ordering::Release);
    G_SESSION
        .last_renderer_error
        .store(snapshot.error, Ordering::Release);
    // `active` and `context_ready` are published last: they are what the UI acts on, so by the
    // time a reader sees them move, the rest of the batch is already in place.
    G_SESSION
        .active_mpv_renderer
        .store(snapshot.active, Ordering::Release);
    G_SESSION
        .render_context_ready
        .store(snapshot.context_ready, Ordering::Release);
}

/// Records the mpv render backend configured by the user.
///
/// Backend is a creation parameter and cannot change at runtime: the config is only stored here, and real application happens uniformly
/// when `AttachSurface` creates/reuses `mpv_render_context`. After changing it in settings, returning to the player re-attaches and takes effect;
/// failure never switches tier automatically and waits for an explicit user switch.
pub fn set_desired_mpv_renderer(backend: u8) {
    let normalized = normalize_mpv_renderer(backend);
    update_render_backend(|snapshot| snapshot.desired = normalized);
}

pub fn desired_mpv_renderer() -> u8 {
    G_SESSION.desired_mpv_renderer.load(Ordering::Acquire)
}

pub fn set_active_mpv_renderer(backend: u8) {
    // active can only be a backend that was really created (gpu / gpu-next).
    let actual = if backend == MPV_RENDERER_GPU_NEXT {
        MPV_RENDERER_GPU_NEXT
    } else {
        MPV_RENDERER_GPU
    };
    update_render_backend(|snapshot| snapshot.active = actual);
}

pub fn active_mpv_renderer() -> u8 {
    G_SESSION.active_mpv_renderer.load(Ordering::Acquire)
}

/// Records the config value actually attempted in this creation (success or failure both count as an attempt).
pub fn set_attempted_mpv_renderer(backend: u8) {
    update_render_backend(|snapshot| snapshot.attempted = backend);
}

pub fn attempted_mpv_renderer() -> u8 {
    G_SESSION.attempted_mpv_renderer.load(Ordering::Acquire)
}

/// Records the mpv error code of this context creation for the desired backend (0 = no failure).
pub fn set_last_renderer_error(code: i32) {
    update_render_backend(|snapshot| snapshot.error = code);
}

pub fn last_renderer_error() -> i32 {
    G_SESSION.last_renderer_error.load(Ordering::Acquire)
}

/// Marks whether `mpv_render_context` has been created.
///
/// Kotlin may not dispatch loadfile before it turns true: the render API requires the context when vo initializes,
/// otherwise vo fails to open and rearm retries once (black frame). See `MediaLoadCoordinator.attachSurface`.
pub fn set_render_context_ready(ready: bool) {
    update_render_backend(|snapshot| snapshot.context_ready = ready);
}

pub fn is_render_context_ready() -> bool {
    let snapshot = render_backend_snapshot();
    // After switching backends the old context still exists until the next attach rebuilds it; loadfile must not be released before that,
    // otherwise loadfile hits a render context being freed+created and reports No render context set (-16).
    snapshot.context_ready && snapshot.attempted == snapshot.desired
}

// ---------- Output colorspace ----------

/// Default colorspace (SDR), `target-trc=auto` on the mpv side.
pub const OUTPUT_COLORSPACE_SDR: u8 = 0;
/// BT.2020 / PQ, `EGL_GL_COLORSPACE_BT2020_PQ_EXT`.
pub const OUTPUT_COLORSPACE_PQ: u8 = 1;
/// BT.2020 / HLG, `EGL_GL_COLORSPACE_BT2020_HLG_EXT`.
pub const OUTPUT_COLORSPACE_HLG: u8 = 2;

/// Probe-complete flag. Until set, the other bits are unreliable.
pub const COLORSPACE_PROBED_BIT: u8 = 0x80;
/// EGL supports BT.2020/PQ window surfaces.
pub const COLORSPACE_PQ_BIT: u8 = 0x01;
/// EGL supports BT.2020/HLG window surfaces.
pub const COLORSPACE_HLG_BIT: u8 = 0x02;

pub static G_SESSION: SessionState = SessionState::new();
pub static G_RENDER_EPOCH: AtomicU64 = AtomicU64::new(0);

/// Sets the output colorspace. HLG and PQ use different surface attributes, so this is no longer a boolean.
pub fn set_output_colorspace(colorspace: u8) {
    G_SESSION
        .output_colorspace
        .store(colorspace, Ordering::Release);
}

pub fn output_colorspace() -> u8 {
    G_SESSION.output_colorspace.load(Ordering::Acquire)
}

/// Whether HDR output is active (PQ or HLG). For render-side code that only cares about 'is it HDR'.
pub fn is_hdr_output() -> bool {
    output_colorspace() != OUTPUT_COLORSPACE_SDR
}

pub fn set_hdr_capable(capable: bool) {
    G_SESSION.hdr_capable.store(capable, Ordering::Release);
}

pub fn is_hdr_capable() -> bool {
    G_SESSION.hdr_capable.load(Ordering::Acquire)
}

/// Records the EGL colorspace extension probe conclusion.
pub fn set_hdr_colorspace_support(pq: bool, hlg: bool) {
    let mut mask = COLORSPACE_PROBED_BIT;
    if pq {
        mask |= COLORSPACE_PQ_BIT;
    }
    if hlg {
        mask |= COLORSPACE_HLG_BIT;
    }
    G_SESSION
        .hdr_colorspace_support
        .store(mask, Ordering::Release);
}

/// `None` means the render thread has not finished probing EGL; callers should keep existing behavior instead of turning HDR off.
pub fn hdr_colorspace_support() -> Option<(bool, bool)> {
    let mask = G_SESSION.hdr_colorspace_support.load(Ordering::Acquire);
    if mask & COLORSPACE_PROBED_BIT == 0 {
        return None;
    }
    Some((
        mask & COLORSPACE_PQ_BIT != 0,
        mask & COLORSPACE_HLG_BIT != 0,
    ))
}

/// Compact form for JNI: `-1` not probed, otherwise bit0 = PQ, bit1 = HLG.
pub fn hdr_colorspace_support_mask() -> i32 {
    match hdr_colorspace_support() {
        None => -1,
        Some((pq, hlg)) => {
            let mut mask = 0;
            if pq {
                mask |= COLORSPACE_PQ_BIT as i32;
            }
            if hlg {
                mask |= COLORSPACE_HLG_BIT as i32;
            }
            mask
        }
    }
}

pub const VSYNC_REDRAW_COALESCE_MS: u64 = 7;

/// Returns whether a content-transform update should force an extra `RenderCommand::Redraw`.
/// Coalesces within a single vsync window (7ms) or when a real `NotifyFrame` is already queued,
/// so gestures still animate smoothly at display refresh rate between lower-fps video frames
/// without double-swapping inside the same vsync.
pub fn should_redraw_for_transform_update(
    now_ms: u64,
    session: &SessionState,
    frame_pending: bool,
) -> bool {
    if session.playback_paused.load(Ordering::Acquire)
        || session.paused_for_cache.load(Ordering::Acquire)
        || session.awaiting_first_frame.load(Ordering::Acquire)
    {
        return true;
    }
    if frame_pending {
        return false;
    }
    if session.frames_drawn.load(Ordering::Acquire) == 0 {
        return true;
    }
    let last_draw = session.last_draw_ms.load(Ordering::Acquire);
    if last_draw == 0 {
        return true;
    }
    now_ms.saturating_sub(last_draw) >= VSYNC_REDRAW_COALESCE_MS
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn session_state_reset_clears_every_field() {
        let s = SessionState {
            frames_drawn: AtomicU64::new(100),
            frames_starved: AtomicU64::new(50),
            last_draw_ms: AtomicU64::new(999),
            rearm_video: AtomicBool::new(true),
            pending_wid_rebind: AtomicBool::new(true),
            awaiting_first_frame: AtomicBool::new(true),
            file_loaded_reached: AtomicBool::new(true),
            load_started_ms: AtomicU64::new(12345),
            cached_dwidth: AtomicI64::new(1920),
            cached_dheight: AtomicI64::new(1080),
            cached_rotate: AtomicI64::new(90),
            render_dead: AtomicBool::new(true),
            real_gl_fence_sync: AtomicPtr::new(0x1234 as *mut c_void),
            real_gl_delete_sync: AtomicPtr::new(0x5678 as *mut c_void),
            real_egl_presentation_time: AtomicPtr::new(0x9999 as *mut c_void),
            egl_presentation_resolved: AtomicBool::new(true),
            active_fences: Mutex::new(VecDeque::from([SyncHandle(0xABCD as *mut c_void)])),
            render_slot_ready: AtomicBool::new(true),
            pending_vo_check: AtomicBool::new(true),
            playback_paused: AtomicBool::new(true),
            paused_for_cache: AtomicBool::new(true),
            pending_shader_restore: AtomicBool::new(true),
            shader_restore_due: AtomicBool::new(true),
            output_colorspace: AtomicU8::new(OUTPUT_COLORSPACE_PQ),
            hdr_capable: AtomicBool::new(true),
            hdr_colorspace_support: AtomicU8::new(COLORSPACE_PROBED_BIT | COLORSPACE_PQ_BIT),
            desired_mpv_renderer: AtomicU8::new(MPV_RENDERER_GPU_NEXT),
            active_mpv_renderer: AtomicU8::new(MPV_RENDERER_GPU_NEXT),
            attempted_mpv_renderer: AtomicU8::new(MPV_RENDERER_GPU_NEXT),
            last_renderer_error: AtomicI32::new(-13),
            render_context_ready: AtomicBool::new(true),
        };

        s.reset();

        assert_eq!(0, s.frames_drawn.load(Ordering::Acquire));
        assert_eq!(0, s.frames_starved.load(Ordering::Acquire));
        assert_eq!(0, s.last_draw_ms.load(Ordering::Acquire));
        assert!(!s.rearm_video.load(Ordering::Acquire));
        assert!(!s.pending_wid_rebind.load(Ordering::Acquire));
        assert!(!s.hdr_capable.load(Ordering::Acquire));
        assert_eq!(
            MPV_RENDERER_GPU,
            s.desired_mpv_renderer.load(Ordering::Acquire)
        );
        assert_eq!(
            MPV_RENDERER_GPU,
            s.active_mpv_renderer.load(Ordering::Acquire)
        );
        assert_eq!(
            MPV_RENDERER_UNKNOWN,
            s.attempted_mpv_renderer.load(Ordering::Acquire)
        );
        assert_eq!(0, s.last_renderer_error.load(Ordering::Acquire));
        assert!(!s.render_context_ready.load(Ordering::Acquire));
        assert_eq!(
            OUTPUT_COLORSPACE_SDR,
            s.output_colorspace.load(Ordering::Acquire)
        );
        assert_eq!(
            COLORSPACE_PROBED_BIT | COLORSPACE_PQ_BIT,
            s.hdr_colorspace_support.load(Ordering::Acquire)
        );
        assert!(!s.awaiting_first_frame.load(Ordering::Acquire));
        assert!(!s.file_loaded_reached.load(Ordering::Acquire));
        assert_eq!(0, s.load_started_ms.load(Ordering::Acquire));
        assert_eq!(0, s.cached_dwidth.load(Ordering::Acquire));
        assert_eq!(0, s.cached_dheight.load(Ordering::Acquire));
        assert_eq!(0, s.cached_rotate.load(Ordering::Acquire));
        assert!(!s.render_dead.load(Ordering::Acquire));
        assert!(s.real_gl_fence_sync.load(Ordering::Acquire).is_null());
        assert!(s.real_gl_delete_sync.load(Ordering::Acquire).is_null());
        assert!(s
            .real_egl_presentation_time
            .load(Ordering::Acquire)
            .is_null());
        assert!(!s.egl_presentation_resolved.load(Ordering::Acquire));
        assert!(s.active_fences.lock().unwrap().is_empty());
        assert!(!s.render_slot_ready.load(Ordering::Acquire));
        assert!(!s.pending_vo_check.load(Ordering::Acquire));
        assert!(!s.playback_paused.load(Ordering::Acquire));
        assert!(!s.paused_for_cache.load(Ordering::Acquire));
        assert!(!s.pending_shader_restore.load(Ordering::Acquire));
        assert!(!s.shader_restore_due.load(Ordering::Acquire));
    }

    #[test]
    fn transform_update_redraw_coalesces_within_vsync_or_when_frame_pending() {
        let s = SessionState::new();
        s.frames_drawn.store(120, Ordering::Release);
        s.last_draw_ms.store(1_000, Ordering::Release);
        // Within 7ms vsync window: coalesced
        assert!(!should_redraw_for_transform_update(1_005, &s, false));
        // Beyond 7ms with a real video frame already pending: skipped so NotifyFrame carries it
        assert!(!should_redraw_for_transform_update(1_016, &s, true));
        // Beyond 7ms during inter-frame gap: redraw runs at display refresh rate
        assert!(should_redraw_for_transform_update(1_016, &s, false));
    }

    #[test]
    fn transform_update_redraw_triggers_when_paused_buffering_or_after_coalesce_window() {
        let s = SessionState::new();
        s.frames_drawn.store(120, Ordering::Release);
        s.last_draw_ms.store(1_000, Ordering::Release);

        s.playback_paused.store(true, Ordering::Release);
        assert!(should_redraw_for_transform_update(1_002, &s, true));
        s.playback_paused.store(false, Ordering::Release);

        s.paused_for_cache.store(true, Ordering::Release);
        assert!(should_redraw_for_transform_update(1_002, &s, true));
        s.paused_for_cache.store(false, Ordering::Release);

        s.awaiting_first_frame.store(true, Ordering::Release);
        assert!(should_redraw_for_transform_update(1_002, &s, true));
        s.awaiting_first_frame.store(false, Ordering::Release);

        s.frames_drawn.store(0, Ordering::Release);
        assert!(should_redraw_for_transform_update(1_002, &s, false));
        s.frames_drawn.store(120, Ordering::Release);

        assert!(should_redraw_for_transform_update(
            1_000 + VSYNC_REDRAW_COALESCE_MS,
            &s,
            false
        ));
    }

    #[test]
    fn window_ref_balance_returns_to_baseline_after_a_full_handoff_cycle() {
        let baseline = WINDOW_REF_BALANCE.load(Ordering::Acquire);
        window_ref(2, "test handoff");
        assert_eq!(baseline + 2, WINDOW_REF_BALANCE.load(Ordering::Acquire));
        window_ref(-1, "test release handoff");
        window_ref(-1, "test detach release");
        assert_eq!(baseline, WINDOW_REF_BALANCE.load(Ordering::Acquire));

        window_ref(2, "test handoff");
        window_ref(-2, "test failed-attach release");
        assert_eq!(baseline, WINDOW_REF_BALANCE.load(Ordering::Acquire));
    }

    #[test]
    fn render_context_ready_is_false_when_desired_backend_differs_from_attempted() {
        let prev = render_backend_snapshot();
        update_render_backend(|s| {
            s.desired = MPV_RENDERER_GPU;
            s.active = MPV_RENDERER_GPU;
            s.attempted = MPV_RENDERER_GPU;
            s.error = 0;
            s.context_ready = true;
        });
        assert!(is_render_context_ready());

        // Switching to gpu-next invalidates readiness immediately so loadfile waits for recreate.
        set_desired_mpv_renderer(MPV_RENDERER_GPU_NEXT);
        assert!(!is_render_context_ready());

        // Once render thread finishes creating gpu-next, readiness becomes true again.
        update_render_backend(|s| {
            s.active = MPV_RENDERER_GPU_NEXT;
            s.attempted = MPV_RENDERER_GPU_NEXT;
            s.context_ready = true;
        });
        assert!(is_render_context_ready());

        // Restore global state for sibling unit tests.
        update_render_backend(|s| *s = prev);
    }
}
