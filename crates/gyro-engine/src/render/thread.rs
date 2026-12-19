//! 原生渲染命令、常驻渲染线程与策略调度循环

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
    /// 期望后端发生变化：把 `mpv_render_context` 收敛到当前期望值（见 `reconcile_render_context`）。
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

/// `mpv_render_context` 收敛的两种触发来源。二者的区别就是行为的区别，因此必须显式区分。
#[derive(Clone, Copy, PartialEq, Eq)]
enum ReconcileTrigger {
    /// 新 surface 上来：先补建缺失的 ctx，再看配置值是否相对上次尝试变了。
    SurfaceAttached,
    /// 配置值变了：只补建缺失的 ctx（上一次创建失败的恢复路径），已有 ctx 不动 ——
    /// 后端是创建参数，配置只在下一次 attach 时生效，避免运行中反复拆建。
    DesiredChanged,
}

/// 渲染上下文唯一的收敛点，也是唯一允许创建 `mpv_render_context` 的地方。
///
/// 合法触发只有三个：`AttachSurface`（`SurfaceAttached`）、期望后端变化
/// （`DesiredChanged`），以及显式重试（同样走 `DesiredChanged`，ctx 为空即补建）。
/// 热路径（`Redraw` / `NotifyFrame` / `RebuildSurface`）只画不建，见
/// [`render_pipeline_frame`]。
///
/// 之前"补建"和"按配置重建"分散在 attach 分支和一个一次性命令里，谁都不完整：attach 负责
/// 重建却不管失败恢复，命令负责补建却不认配置变化。这里把两者合成一次收敛，触发来源只影响
/// 是否允许重建已有 ctx，不再影响"要不要建"。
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
    // 后端是创建参数：只在"配置值相对上次尝试发生了变化"时重建一次。
    // 不用 active 判断，否则失败配置在每次 attach 都会重复失败一遍。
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

/// 期望后端变化后的收敛请求（幂等：已有 ctx 时什么都不做，等下一次 attach 生效）。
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
    // PRIO_PROCESS = 0, who = 0 (当前调用线程), -4 对应 Android 的 THREAD_PRIORITY_DISPLAY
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

/// 渲染管线模板执行器：统一管理就绪检查、渲染执行与跳帧兜底。
///
/// 这里**只画不建**：`mpv_render_context` 的创建只允许发生在
/// [`reconcile_render_context`]（attach / 期望后端变化 / 显式重试三个入口）。
/// 创建失败后 ctx 为空时本函数直接跳过，避免每次重绘都重新尝试创建一次。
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
                                // 重建本身成功但上下文缺失：只画不建的路径会跳过绘制，
                                // 不打出这句的话"Surface 已重建"会误导排查方向。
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

    /// 记录"是否被创建/绘制/跳帧"，用于守住"热路径只画不建"。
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

    /// 一个"非空但不解引用"的哨兵指针：本模块只判断 `is_null`，从不访问其指向内存。
    fn non_null_ctx() -> *mut std::ffi::c_void {
        std::ptr::NonNull::<std::ffi::c_void>::dangling().as_ptr()
    }

    #[test]
    fn pipeline_never_creates_render_context() {
        // 创建失败后 ctx 为空：Redraw / NotifyFrame / 着色器恢复超时都只允许跳过，
        // 不允许在失败状态下一遍遍重试 mpv_render_context_create。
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
