//! Native render commands, resident render thread and strategy dispatch loop

#![cfg_attr(
    not(target_os = "android"),
    allow(dead_code, unused_variables, unused_imports)
)]

use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc::{Receiver, Sender};
use std::sync::{Mutex, OnceLock};
use std::thread::JoinHandle;

use super::egl::init_egl_strategy;
use super::types::*;
use super::G_SESSION;
use crate::logic::{AffinityVerdict, FrameCoalescer, ThreadAffinity};
use crate::nlog;
use crate::strategy::RenderStrategy;

pub enum RenderCommand {
    AttachSurface(NativeWindowPtr),
    DetachSurface(Option<std::sync::mpsc::SyncSender<()>>),
    /// Recreate the window surface on the same window, honouring the current HDR colourspace.
    RebuildSurface,
    /// Desired backend changed: converge `mpv_render_context` to the current desired value (see `reconcile_render_context`).
    ReconcileRenderContext,
    Redraw,
    NotifyFrame,
    CaptureFrame {
        width: i32,
        height: i32,
        include_subtitles: bool,
        reply: std::sync::mpsc::SyncSender<Option<(i32, i32, Vec<u8>)>>,
    },
    DestroyContext(std::sync::mpsc::SyncSender<()>),
    Shutdown,
}

/// The two trigger sources for `mpv_render_context` convergence. Their difference is a behavioral difference, so they must be distinct.
#[derive(Clone, Copy, PartialEq, Eq)]
enum ReconcileTrigger {
    /// New surface arrived: first build a missing ctx, then check whether the config value changed since the last attempt.
    SurfaceAttached,
    /// Config value changed: only build a missing ctx (the recovery path after a failed creation); leave an existing ctx alone --
    /// backend is a creation parameter, config only takes effect on the next attach, avoiding repeated teardown at runtime.
    DesiredChanged,
}

/// The single convergence point for the render context and the only place allowed to create `mpv_render_context`.
///
/// Only three legal triggers: `AttachSurface` (`SurfaceAttached`), desired backend change
/// (`DesiredChanged`), and explicit retry (also `DesiredChanged`; builds when ctx is empty).
/// Hot paths (`Redraw` / `NotifyFrame` / `RebuildSurface`) only draw, never build; see
/// [`render_pipeline_frame`].
///
/// Previously 'rebuild' and 'rebuild on config' were scattered across the attach branch and a one-shot command, neither complete: attach
/// rebuilt but ignored failure recovery, the command rebuilt but ignored config changes. They now converge in one place; the trigger source only decides
/// whether an existing ctx may be rebuilt, no longer whether to build at all.
#[cfg(target_os = "android")]
unsafe fn reconcile_render_context(
    strategy: &mut Box<dyn RenderStrategy>,
    mpv_render_ctx: &mut *mut std::ffi::c_void,
    trigger: ReconcileTrigger,
) {
    if !strategy.is_ready() {
        return;
    }
    if mpv_render_ctx.is_null() {
        strategy.ensure_render_context(mpv_render_ctx);
        if !mpv_render_ctx.is_null() {
            request_video_rearm();
            render_pipeline_frame(strategy, mpv_render_ctx, true);
        }
        return;
    }
    if trigger == ReconcileTrigger::DesiredChanged {
        return;
    }
    // Backend is a creation parameter: rebuild once only when 'the config value changed relative to the last attempt'.
    // Do not use active to decide, otherwise a failing config would fail again on every attach.
    if super::attempted_mpv_renderer() != super::desired_mpv_renderer()
        && strategy.recreate_render_context(mpv_render_ctx)
    {
        request_video_rearm();
        render_pipeline_frame(strategy, mpv_render_ctx, true);
    }
}

struct RenderThreadHandle {
    sender: Sender<RenderCommand>,
    _thread: JoinHandle<()>,
}

static RENDER_THREAD: OnceLock<Mutex<Option<RenderThreadHandle>>> = OnceLock::new();

pub static G_FRAME_GATE: FrameCoalescer = FrameCoalescer::new();
pub static G_REDRAW_GATE: FrameCoalescer = FrameCoalescer::new();
static G_AFFINITY: Mutex<ThreadAffinity> = Mutex::new(ThreadAffinity::new());
static G_AFFINITY_OWNER: AtomicU64 = AtomicU64::new(0);
static NEXT_LOGICAL_TID: AtomicU64 = AtomicU64::new(1);

pub(crate) fn logical_thread_id() -> u64 {
    thread_local! {
        static TID: u64 = NEXT_LOGICAL_TID.fetch_add(1, Ordering::Relaxed);
    }
    TID.with(|id| *id)
}

#[inline]
pub(crate) unsafe fn assert_render_thread(what: &str) {
    let tid = logical_thread_id();
    let owner = G_AFFINITY_OWNER.load(Ordering::Relaxed);
    if ThreadAffinity::verdict(owner, tid) == AffinityVerdict::Violation {
        nlog(&format!("FATAL: {what} 在非渲染线程被调用 (tid={tid})"));
        debug_assert!(false, "{what} called off the render thread");
    }
}

pub(crate) fn request_vo_check_wakeup() {
    unsafe {
        if let Ok((_guard, handle)) = crate::mpv::mpv_handle_guarded() {
            let _ = crate::mpv::with_api(|api| {
                (api.mpv_wakeup)(handle);
            });
        }
    }
}

pub(crate) fn request_video_rearm() {
    G_SESSION.rearm_video.store(true, Ordering::Release);
    request_vo_check_wakeup();
}

pub fn render_sender() -> Option<Sender<RenderCommand>> {
    RENDER_THREAD
        .get()
        .and_then(|lock| lock.lock().ok())
        .and_then(|guard| guard.as_ref().map(|h| h.sender.clone()))
}

/// Convergence request after the desired backend changes (idempotent: no-op with an existing ctx, effective on the next attach).
pub fn request_reconcile_render_context() {
    if let Some(sender) = render_sender() {
        let _ = sender.send(RenderCommand::ReconcileRenderContext);
    }
}

/// Requests an immediate redraw, coalescing back-to-back gesture updates onto the single queue slot.
pub fn request_redraw() {
    if !G_REDRAW_GATE.try_acquire() {
        return;
    }
    if let Some(sender) = render_sender() {
        if sender.send(RenderCommand::Redraw).is_err() {
            G_REDRAW_GATE.release();
        }
    } else {
        G_REDRAW_GATE.release();
    }
}

pub fn ensure_render_thread() {
    let lock = RENDER_THREAD.get_or_init(|| Mutex::new(None));
    let mut guard = match lock.lock() {
        Ok(g) => g,
        Err(poisoned) => poisoned.into_inner(),
    };
    if guard.is_none() {
        let (sender, receiver) = std::sync::mpsc::channel();
        let thread = std::thread::Builder::new()
            .name("gyro-render".into())
            .spawn(move || native_render_loop(receiver))
            .expect("spawn gyro-render thread");
        *guard = Some(RenderThreadHandle {
            sender,
            _thread: thread,
        });
        nlog("ensure_render_thread: gyro-render 原生线程已启动");
    }
}

pub fn clear_render_thread() {
    if let Some(lock) = RENDER_THREAD.get() {
        if let Ok(mut guard) = lock.lock() {
            *guard = None;
            nlog("clear_render_thread: 渲染线程句柄已清空");
        }
    }
}

pub fn destroy_render_context_sync() {
    if let Some(sender) = render_sender() {
        let (ack_tx, ack_rx) = std::sync::mpsc::sync_channel(0);
        let _ = sender.send(RenderCommand::DestroyContext(ack_tx));
        let timeout = std::time::Duration::from_millis(DESTROY_ACK_TIMEOUT_MS);
        if ack_rx.recv_timeout(timeout).is_err() {
            nlog("destroy_render_context_sync: 等待渲染线程销毁上下文超时");
        }
    }
}

pub fn detach_surface_sync() {
    if let Some(sender) = render_sender() {
        let (ack_tx, ack_rx) = std::sync::mpsc::sync_channel(0);
        if sender
            .send(RenderCommand::DetachSurface(Some(ack_tx)))
            .is_ok()
        {
            let timeout = std::time::Duration::from_millis(DETACH_ACK_TIMEOUT_MS);
            if ack_rx.recv_timeout(timeout).is_err() {
                nlog("detach_surface_sync: 等待渲染线程解绑 Surface 超时");
            }
        } else {
            nlog("detach_surface_sync: 渲染线程已退出，无需解绑");
        }
    }
}

pub fn capture_frame_sync(
    width: i32,
    height: i32,
    include_subtitles: bool,
) -> Option<(i32, i32, Vec<u8>)> {
    let sender = render_sender()?;
    let (reply_tx, reply_rx) = std::sync::mpsc::sync_channel(0);
    if sender
        .send(RenderCommand::CaptureFrame {
            width,
            height,
            include_subtitles,
            reply: reply_tx,
        })
        .is_err()
    {
        return None;
    }
    reply_rx
        .recv_timeout(std::time::Duration::from_millis(3000))
        .ok()
        .flatten()
}

#[cfg(target_os = "android")]
unsafe fn create_render_strategy() -> Result<Box<dyn RenderStrategy>, String> {
    init_egl_strategy().map(|egl| Box::new(egl) as Box<dyn RenderStrategy>)
}

#[cfg(target_os = "android")]
fn boost_render_thread_priority() {
    extern "C" {
        fn setpriority(
            which: std::ffi::c_int,
            who: std::ffi::c_int,
            prio: std::ffi::c_int,
        ) -> std::ffi::c_int;
    }
    // PRIO_PROCESS = 0, who = 0 (current calling thread), -4 maps to Android's THREAD_PRIORITY_DISPLAY
    unsafe {
        let rc = setpriority(0, 0, -4);
        if rc == 0 {
            nlog("native_render_loop: 成功提升渲染线程优先级至 THREAD_PRIORITY_DISPLAY (-4)");
        } else {
            nlog(&format!(
                "native_render_loop: 提升渲染线程优先级未能完成 (rc={rc})"
            ));
        }
    }
}

/// Render pipeline template executor: centralizes readiness checks, render execution and frame-skip fallback.
///
/// **Draw only, never build** here: `mpv_render_context` creation may only happen in
/// [`reconcile_render_context`] (attach / desired backend change / explicit retry).
/// After a failed creation with ctx empty, this function skips immediately so every redraw does not retry creation.
#[inline]
fn render_pipeline_frame(
    strategy: &mut Box<dyn RenderStrategy>,
    mpv_render_ctx: &mut *mut std::ffi::c_void,
    force: bool,
) {
    if !strategy.is_ready() {
        if !mpv_render_ctx.is_null() && !force {
            unsafe { strategy.skip_frame(*mpv_render_ctx) };
        }
        return;
    }
    if mpv_render_ctx.is_null() {
        return;
    }
    strategy.draw_frame(mpv_render_ctx, force);
}

pub fn native_render_loop(receiver: Receiver<RenderCommand>) {
    let owner_tid = logical_thread_id();
    if let Ok(mut affinity) = G_AFFINITY.lock() {
        affinity.claim(owner_tid);
    }
    G_AFFINITY_OWNER.store(owner_tid, Ordering::Release);

    #[cfg(target_os = "android")]
    boost_render_thread_priority();

    #[cfg(target_os = "android")]
    unsafe {
        let mut strategy: Box<dyn RenderStrategy> = match create_render_strategy() {
            Ok(s) => s,
            Err(e) => {
                super::egl::egl_failure(&format!("create_render_strategy: {e}"));
                return;
            }
        };

        nlog(&format!(
            "渲染线程: 当前活跃渲染策略为 [{}]",
            strategy.name()
        ));

        let mut mpv_render_ctx: *mut std::ffi::c_void = std::ptr::null_mut();

        loop {
            let cmd = if G_SESSION.pending_shader_restore.load(Ordering::Acquire) {
                match receiver.recv_timeout(std::time::Duration::from_millis(80)) {
                    Ok(cmd) => cmd,
                    Err(std::sync::mpsc::RecvTimeoutError::Timeout) => {
                        if G_SESSION
                            .pending_shader_restore
                            .swap(false, Ordering::AcqRel)
                        {
                            G_SESSION.shader_restore_due.store(true, Ordering::Release);
                            if !G_SESSION.awaiting_first_frame.load(Ordering::Acquire) {
                                render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, true);
                            }
                        }
                        continue;
                    }
                    Err(std::sync::mpsc::RecvTimeoutError::Disconnected) => break,
                }
            } else {
                match receiver.recv() {
                    Ok(cmd) => cmd,
                    Err(_) => break,
                }
            };
            match cmd {
                RenderCommand::AttachSurface(NativeWindowPtr(window)) => {
                    nlog(&format!("{}: 收到 AttachSurface 命令", strategy.name()));
                    let _ = strategy.attach_surface(window, &mut mpv_render_ctx);
                    let ready = strategy.is_ready();
                    G_SESSION.render_slot_ready.store(ready, Ordering::Release);
                    if ready {
                        reconcile_render_context(
                            &mut strategy,
                            &mut mpv_render_ctx,
                            ReconcileTrigger::SurfaceAttached,
                        );
                    }
                    nlog(&format!(
                        "{}: attach 完成 ready={} ctx_null={}",
                        strategy.name(),
                        ready,
                        mpv_render_ctx.is_null()
                    ));
                    if ready && G_SESSION.file_loaded_reached.load(Ordering::Acquire) {
                        G_SESSION.pending_vo_check.store(true, Ordering::Release);
                        request_vo_check_wakeup();
                    }
                }
                RenderCommand::DetachSurface(ack) => {
                    strategy.detach_surface();
                    G_SESSION.render_slot_ready.store(false, Ordering::Release);
                    nlog(&format!("{}: Surface 已解绑", strategy.name()));
                    if let Some(ack) = ack {
                        let _ = ack.send(());
                    }
                }
                RenderCommand::RebuildSurface => {
                    if !strategy.is_ready() {
                        nlog(&format!(
                            "{}: 忽略 Surface 重建（当前无 surface）",
                            strategy.name()
                        ));
                        continue;
                    }
                    match strategy.rebuild_surface() {
                        Ok(()) => {
                            G_SESSION
                                .render_slot_ready
                                .store(strategy.is_ready(), Ordering::Release);
                            nlog(&format!(
                                "{}: Surface 已按当前 HDR 状态重建 (hdr={}, ready={})",
                                strategy.name(),
                                crate::render::is_hdr_output(),
                                strategy.is_ready()
                            ));
                            render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, true);
                            if mpv_render_ctx.is_null() {
                                // Rebuild itself succeeded but the context is missing: the draw-only path skips drawing,
                                // without this message 'Surface rebuilt' would mislead debugging.
                                nlog(&format!(
                                    "{}: Surface 已重建但 render context 缺失，跳过绘制",
                                    strategy.name()
                                ));
                            }
                        }
                        Err(err) => {
                            G_SESSION.render_slot_ready.store(false, Ordering::Release);
                            nlog(&format!("{}: Surface 重建失败 err={err}", strategy.name()));
                        }
                    }
                }
                RenderCommand::ReconcileRenderContext => {
                    reconcile_render_context(
                        &mut strategy,
                        &mut mpv_render_ctx,
                        ReconcileTrigger::DesiredChanged,
                    );
                }
                RenderCommand::Redraw => {
                    G_REDRAW_GATE.release();
                    if !G_SESSION.awaiting_first_frame.load(Ordering::Acquire) {
                        render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, true);
                    }
                }
                RenderCommand::NotifyFrame => {
                    G_FRAME_GATE.release();
                    render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, false);
                }
                RenderCommand::CaptureFrame {
                    width,
                    height,
                    include_subtitles,
                    reply,
                } => {
                    let frame = strategy.capture_frame(
                        &mut mpv_render_ctx,
                        width,
                        height,
                        include_subtitles,
                    );
                    let _ = reply.send(frame);
                }
                RenderCommand::DestroyContext(ack) => {
                    nlog(&format!(
                        "{}: 收到 DestroyContext 请求，开始销毁 mpv_render_context",
                        strategy.name()
                    ));
                    strategy.free_render_context(&mut mpv_render_ctx);
                    let _ = ack.send(());
                }
                RenderCommand::Shutdown => {
                    nlog(&format!("{}: 渲染线程正在退出并清理资源", strategy.name()));
                    strategy.free_render_context(&mut mpv_render_ctx);
                    strategy.destroy();
                    if let Ok(mut affinity) = G_AFFINITY.lock() {
                        affinity.release(owner_tid);
                    }
                    let _ = G_AFFINITY_OWNER.compare_exchange(
                        owner_tid,
                        0,
                        Ordering::AcqRel,
                        Ordering::Acquire,
                    );
                    break;
                }
            }
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        while let Ok(cmd) = receiver.recv() {
            match cmd {
                RenderCommand::DetachSurface(Some(ack)) => {
                    let _ = ack.send(());
                }
                RenderCommand::DestroyContext(ack) => {
                    let _ = ack.send(());
                }
                RenderCommand::CaptureFrame { reply, .. } => {
                    let _ = reply.send(None);
                }
                RenderCommand::Shutdown => {
                    break;
                }
                _ => {}
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::strategy::{DrawOutcome, RenderBackend};
    use std::sync::atomic::{AtomicUsize, Ordering as AtomicOrdering};
    use std::sync::Arc;

    /// Records 'created / drew / skipped', guarding the 'hot paths only draw' rule.
    #[derive(Default)]
    struct Counters {
        created: AtomicUsize,
        drawn: AtomicUsize,
        skipped: AtomicUsize,
    }

    struct CountingStrategy {
        ready: bool,
        counters: Arc<Counters>,
    }

    impl RenderStrategy for CountingStrategy {
        fn name(&self) -> &'static str {
            "counting"
        }

        fn backend_type(&self) -> RenderBackend {
            RenderBackend::OpenGlEs
        }

        unsafe fn attach_surface(
            &mut self,
            _window: *mut std::ffi::c_void,
            _mpv_render_ctx: &mut *mut std::ffi::c_void,
        ) -> Result<(), i32> {
            Ok(())
        }

        fn detach_surface(&mut self) {}

        fn is_ready(&self) -> bool {
            self.ready
        }

        fn ensure_render_context(&mut self, mpv_render_ctx: &mut *mut std::ffi::c_void) -> bool {
            self.counters.created.fetch_add(1, AtomicOrdering::SeqCst);
            *mpv_render_ctx = non_null_ctx();
            true
        }

        fn free_render_context(&mut self, mpv_render_ctx: &mut *mut std::ffi::c_void) {
            *mpv_render_ctx = std::ptr::null_mut();
        }

        fn draw_frame(
            &mut self,
            _mpv_render_ctx: &mut *mut std::ffi::c_void,
            _force: bool,
        ) -> DrawOutcome {
            self.counters.drawn.fetch_add(1, AtomicOrdering::SeqCst);
            DrawOutcome::Presented
        }

        unsafe fn skip_frame(&mut self, _mpv_render_ctx: *mut std::ffi::c_void) {
            self.counters.skipped.fetch_add(1, AtomicOrdering::SeqCst);
        }

        fn destroy(&mut self) {}
    }

    fn strategy(ready: bool, counters: &Arc<Counters>) -> Box<dyn RenderStrategy> {
        Box::new(CountingStrategy {
            ready,
            counters: Arc::clone(counters),
        })
    }

    /// A sentinel pointer that is non-null but never dereferenced: this module only checks `is_null` and never reads its memory.
    fn non_null_ctx() -> *mut std::ffi::c_void {
        std::ptr::NonNull::<std::ffi::c_void>::dangling().as_ptr()
    }

    #[test]
    fn pipeline_never_creates_render_context() {
        // ctx is empty after a failed creation: Redraw / NotifyFrame / shader recovery timeout may only skip,
        // Must not retry mpv_render_context_create over and over in the failed state.
        let counters = Arc::new(Counters::default());
        let mut strategy = strategy(true, &counters);
        let mut ctx: *mut std::ffi::c_void = std::ptr::null_mut();

        render_pipeline_frame(&mut strategy, &mut ctx, true);

        assert!(ctx.is_null(), "热路径不得创建 render context");
        assert_eq!(0, counters.created.load(AtomicOrdering::SeqCst));
        assert_eq!(0, counters.drawn.load(AtomicOrdering::SeqCst));
    }

    #[test]
    fn pipeline_draws_when_context_exists() {
        let counters = Arc::new(Counters::default());
        let mut strategy = strategy(true, &counters);
        let mut ctx: *mut std::ffi::c_void = non_null_ctx();

        render_pipeline_frame(&mut strategy, &mut ctx, true);

        assert_eq!(0, counters.created.load(AtomicOrdering::SeqCst));
        assert_eq!(1, counters.drawn.load(AtomicOrdering::SeqCst));
    }

    #[test]
    fn pipeline_skips_frame_when_surface_not_ready() {
        let counters = Arc::new(Counters::default());
        let mut strategy = strategy(false, &counters);
        let mut ctx: *mut std::ffi::c_void = non_null_ctx();

        render_pipeline_frame(&mut strategy, &mut ctx, false);

        assert_eq!(0, counters.created.load(AtomicOrdering::SeqCst));
        assert_eq!(0, counters.drawn.load(AtomicOrdering::SeqCst));
        assert_eq!(1, counters.skipped.load(AtomicOrdering::SeqCst));
    }
}
