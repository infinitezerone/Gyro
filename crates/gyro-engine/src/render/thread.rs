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
    /// Recreate `mpv_render_context` in place using the newly selected render backend (`gpu` vs `gpu-next`).
    RecreateRenderContext,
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

/// 渲染管线模板执行器：统一管理就绪检查、上下文确认、渲染执行与跳帧兜底
#[inline]
fn render_pipeline_frame(
    strategy: &mut Box<dyn RenderStrategy>,
    mpv_render_ctx: &mut *mut std::ffi::c_void,
    force: bool,
) {
    if strategy.is_ready() {
        strategy.ensure_render_context(mpv_render_ctx);
        strategy.draw_frame(mpv_render_ctx, force);
    } else if !mpv_render_ctx.is_null() && !force {
        unsafe { strategy.skip_frame(*mpv_render_ctx) };
    }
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
                    let had_context = !mpv_render_ctx.is_null();
                    let _ = strategy.attach_surface(window, &mut mpv_render_ctx);
                    let ready = strategy.is_ready();
                    G_SESSION.render_slot_ready.store(ready, Ordering::Release);
                    if ready {
                        strategy.ensure_render_context(&mut mpv_render_ctx);
                        // 后台切后端时没有 surface 可重建，命令被记成待办；这里补一次。
                        // 本轮若刚新建了 ctx，`ensure_render_context` 已按期望后端创建，无需再切。
                        let pending_switch = G_SESSION
                            .pending_renderer_recreate
                            .swap(false, Ordering::AcqRel);
                        if pending_switch
                            && had_context
                            && super::active_mpv_renderer() != super::desired_mpv_renderer()
                            && strategy.recreate_render_context(&mut mpv_render_ctx)
                        {
                            request_video_rearm();
                            render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, true);
                        }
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
                        }
                        Err(err) => {
                            G_SESSION.render_slot_ready.store(false, Ordering::Release);
                            nlog(&format!("{}: Surface 重建失败 err={err}", strategy.name()));
                        }
                    }
                }
                RenderCommand::RecreateRenderContext => {
                    if super::active_mpv_renderer() == super::desired_mpv_renderer() {
                        continue;
                    }
                    if !strategy.is_ready() || mpv_render_ctx.is_null() {
                        // 无 surface 时无法立即重建：改为待办，等下一次 attach 兑现，
                        // 否则在后台切后端的用户回到播放页后会一直沿用旧后端。
                        G_SESSION
                            .pending_renderer_recreate
                            .store(true, Ordering::Release);
                        continue;
                    }
                    nlog(&format!(
                        "{}: 切换渲染后端 {} -> {}，重建 mpv_render_context",
                        strategy.name(),
                        super::active_mpv_renderer(),
                        super::desired_mpv_renderer()
                    ));
                    if strategy.recreate_render_context(&mut mpv_render_ctx) {
                        request_video_rearm();
                        render_pipeline_frame(&mut strategy, &mut mpv_render_ctx, true);
                    }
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
