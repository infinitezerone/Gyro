//! Gyro Engine 原生渲染子系统
//!
//! 模块划分：
//! - `types`: EGL / NDK 基础类型、常量定义与 FFI 外部链接
//! - `egl`: EGL 上下文、SurfaceSlot 槽位与 EglRenderStrategy 策略实现
//! - `frame`: 帧绘制、eglPresentationTime 硬件锁相、Fence 管理与上下文丢失恢复
//! - `probe`: 显卡驱动环境离屏探针 (GPU 厂商、型号、零拷贝能力探测)
//! - `thread`: 常驻渲染线程 `gyro-render`、命令队列与策略调度循环

pub mod blit;
pub mod egl;
pub mod frame;
pub mod probe;
pub mod thread;
pub mod transform;
pub mod types;

use std::collections::VecDeque;
use std::ffi::c_void;
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicPtr, AtomicU64, AtomicU8, Ordering};
use std::sync::Mutex;

// ---------- 重导出对外公共接口，保持向后完全兼容 ----------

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

// ---------- 渲染线程会话状态 ----------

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
    /// 输出色彩空间，见 `OUTPUT_COLORSPACE_*`。替代了原先的 `hdr_output` 布尔量：HLG 与 PQ
    /// 需要不同的 window surface colorspace，一个 bool 表达不了。
    pub output_colorspace: AtomicU8,
    pub hdr_capable: AtomicBool,
    /// EGL 扩展探测位掩码：`COLORSPACE_PROBED_BIT` 置位前其余位无意义。
    pub hdr_colorspace_support: AtomicU8,
    /// 用户期望的 mpv render backend (`MPV_RENDERER_GPU` = 0, `MPV_RENDERER_GPU_NEXT` = 1)。
    pub desired_mpv_renderer: AtomicU8,
    /// 当前活跃 mpv_render_context 实际使用的 backend。
    pub active_mpv_renderer: AtomicU8,
    /// 用户切换后端时若没有可用 surface，重建命令会变成待办，等下一次 attach 补一次。
    pub pending_renderer_recreate: AtomicBool,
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
            pending_renderer_recreate: AtomicBool::new(false),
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
        self.hdr_colorspace_support.store(0, Ordering::Release);
        self.desired_mpv_renderer
            .store(MPV_RENDERER_GPU, Ordering::Release);
        self.active_mpv_renderer
            .store(MPV_RENDERER_GPU, Ordering::Release);
        self.pending_renderer_recreate
            .store(false, Ordering::Release);
    }

    /// 记录期望的 render backend，返回相对上一次请求是否真的发生变化。
    pub fn request_mpv_renderer(&self, backend: u8) -> bool {
        let normalized = normalize_mpv_renderer(backend);
        self.desired_mpv_renderer.swap(normalized, Ordering::AcqRel) != normalized
    }
}

// ---------- mpv_render_context 后端选择 ----------

pub const MPV_RENDERER_GPU: u8 = 0;
pub const MPV_RENDERER_GPU_NEXT: u8 = 1;

fn normalize_mpv_renderer(backend: u8) -> u8 {
    if backend == MPV_RENDERER_GPU_NEXT {
        MPV_RENDERER_GPU_NEXT
    } else {
        MPV_RENDERER_GPU
    }
}

/// 记录用户期望的 mpv render backend，并返回本次请求相对上一次是否真的发生了变化。
///
/// 只有真实变化才需要重建 `mpv_render_context`。`gpu-next` 创建失败会自动回退到 `gpu`，
/// 此后 `active` 永远追不上 `desired`；若按 `active != desired` 判定重建，任何一次设置变更
/// （每次 `configure()` 都会重新下发一次期望值）都会把正在工作的 render context 拆掉重建。
/// 回退后的重试仍由 surface 重建与重新 attach 负责，那两处都按 `desired` 重新创建。
pub fn update_desired_mpv_renderer(backend: u8) -> bool {
    G_SESSION.request_mpv_renderer(backend)
}

pub fn desired_mpv_renderer() -> u8 {
    G_SESSION.desired_mpv_renderer.load(Ordering::Acquire)
}

pub fn set_active_mpv_renderer(backend: u8) {
    G_SESSION
        .active_mpv_renderer
        .store(normalize_mpv_renderer(backend), Ordering::Release);
}

pub fn active_mpv_renderer() -> u8 {
    G_SESSION.active_mpv_renderer.load(Ordering::Acquire)
}

// ---------- 输出色彩空间 ----------

/// 默认 colorspace（SDR），mpv 侧对应 `target-trc=auto`。
pub const OUTPUT_COLORSPACE_SDR: u8 = 0;
/// BT.2020 / PQ，`EGL_GL_COLORSPACE_BT2020_PQ_EXT`。
pub const OUTPUT_COLORSPACE_PQ: u8 = 1;
/// BT.2020 / HLG，`EGL_GL_COLORSPACE_BT2020_HLG_EXT`。
pub const OUTPUT_COLORSPACE_HLG: u8 = 2;

/// 探测完成标志位。置位前，其余位不可信。
pub const COLORSPACE_PROBED_BIT: u8 = 0x80;
/// EGL 支持 BT.2020/PQ window surface。
pub const COLORSPACE_PQ_BIT: u8 = 0x01;
/// EGL 支持 BT.2020/HLG window surface。
pub const COLORSPACE_HLG_BIT: u8 = 0x02;

pub static G_SESSION: SessionState = SessionState::new();
pub static G_RENDER_EPOCH: AtomicU64 = AtomicU64::new(0);

/// 设置输出色彩空间。HLG 与 PQ 走的是不同 surface 属性，因此不再是布尔量。
pub fn set_output_colorspace(colorspace: u8) {
    G_SESSION
        .output_colorspace
        .store(colorspace, Ordering::Release);
}

pub fn output_colorspace() -> u8 {
    G_SESSION.output_colorspace.load(Ordering::Acquire)
}

/// 是否处于 HDR 输出（PQ 或 HLG）。渲染侧只关心「是不是 HDR」的地方用它。
pub fn is_hdr_output() -> bool {
    output_colorspace() != OUTPUT_COLORSPACE_SDR
}

pub fn set_hdr_capable(capable: bool) {
    G_SESSION.hdr_capable.store(capable, Ordering::Release);
}

pub fn is_hdr_capable() -> bool {
    G_SESSION.hdr_capable.load(Ordering::Acquire)
}

/// 记录 EGL colorspace 扩展探测结论。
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

/// `None` 表示渲染线程尚未完成 EGL 探测，调用方应保持既有行为而不是关掉 HDR。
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

/// JNI 用的紧凑形式：`-1` 未探测，否则 bit0 = PQ、bit1 = HLG。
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
            pending_renderer_recreate: AtomicBool::new(true),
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
        assert!(!s.pending_renderer_recreate.load(Ordering::Acquire));
        assert_eq!(
            OUTPUT_COLORSPACE_SDR,
            s.output_colorspace.load(Ordering::Acquire)
        );
        assert_eq!(0, s.hdr_colorspace_support.load(Ordering::Acquire));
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
    fn request_mpv_renderer_reports_only_real_changes() {
        let s = SessionState::new();
        assert_eq!(
            MPV_RENDERER_GPU,
            s.desired_mpv_renderer.load(Ordering::Acquire)
        );

        assert!(!s.request_mpv_renderer(MPV_RENDERER_GPU));
        assert!(s.request_mpv_renderer(MPV_RENDERER_GPU_NEXT));
        // 同值重复下发（每次 configure 都会发一次）不算变化，不能触发 render context 重建。
        assert!(!s.request_mpv_renderer(MPV_RENDERER_GPU_NEXT));
        assert_eq!(
            MPV_RENDERER_GPU_NEXT,
            s.desired_mpv_renderer.load(Ordering::Acquire)
        );

        // 未知值按 gpu 归一；从 gpu-next 回到 gpu 才算变化。
        assert!(s.request_mpv_renderer(7));
        assert_eq!(
            MPV_RENDERER_GPU,
            s.desired_mpv_renderer.load(Ordering::Acquire)
        );
        assert!(!s.request_mpv_renderer(MPV_RENDERER_GPU));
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
}
