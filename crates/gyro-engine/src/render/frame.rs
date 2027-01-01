//! Frame drawing, timestamp phase-locking, GL Fence management and render context lifecycle

#![cfg_attr(
    not(target_os = "android"),
    allow(dead_code, unused_variables, unused_imports)
)]

use std::ffi::{c_char, c_int, c_void, CStr};
use std::sync::atomic::Ordering;
use std::sync::Mutex;
use std::time::Instant;

use super::egl::{egl_error_name, egl_failure, EglCore, SurfaceSlot};
use super::thread::assert_render_thread;
use super::types::*;
use super::{G_RENDER_EPOCH, G_SESSION};
use crate::logic::{ContextRecovery, FirstFrameGate, RecoveryVerdict};
use crate::mpv::{
    mpv_handle_guarded, with_api, with_api_logged, MpvOpenGLFbo, MpvOpenGLInitParams,
    MpvRenderFrameInfo, MpvRenderParam, G_MPVP, MPV_ERROR_GENERIC, MPV_ERROR_SUCCESS,
    MPV_RENDER_FRAME_INFO_REDRAW, MPV_RENDER_PARAM_API_TYPE,
    MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, MPV_RENDER_PARAM_FLIP_Y,
    MPV_RENDER_PARAM_NEXT_FRAME_INFO, MPV_RENDER_PARAM_OPENGL_FBO,
    MPV_RENDER_PARAM_OPENGL_INIT_PARAMS, MPV_RENDER_PARAM_OUTPUT_TRANSFORM,
    MPV_RENDER_PARAM_RENDERER, MPV_RENDER_PARAM_SKIP_RENDERING, MPV_RENDER_PARAM_SKIP_SUBTITLES,
    MPV_RENDER_PARAM_SKIP_USER_SHADERS, MPV_RENDER_UPDATE_FRAME,
};
use crate::strategy::DrawOutcome;
use crate::{monotonic_ms, monotonic_ns, nlog};

#[derive(Clone, Copy, PartialEq, Eq)]
pub struct SyncHandle(pub *mut c_void);
unsafe impl Send for SyncHandle {}
unsafe impl Sync for SyncHandle {}

pub const MAX_TRACKED_FENCES: usize = 64;

#[cfg(target_os = "android")]
unsafe extern "C" fn wrapped_gl_fence_sync(condition: u32, flags: u32) -> *mut c_void {
    assert_render_thread("glFenceSync");
    let real_fn = G_SESSION.real_gl_fence_sync.load(Ordering::Relaxed);
    if real_fn.is_null() {
        return std::ptr::null_mut();
    }
    let f: unsafe extern "C" fn(u32, u32) -> *mut c_void = std::mem::transmute(real_fn);
    let sync = f(condition, flags);
    if !sync.is_null() {
        if let Ok(mut lock) = G_SESSION.active_fences.lock() {
            lock.push_back(SyncHandle(sync));
            if lock.len() > MAX_TRACKED_FENCES {
                if let Some(old_sync) = lock.pop_front() {
                    let del_fn = G_SESSION.real_gl_delete_sync.load(Ordering::Relaxed);
                    if !del_fn.is_null() {
                        let del: unsafe extern "C" fn(*mut c_void) = std::mem::transmute(del_fn);
                        del(old_sync.0);
                    }
                }
            }
        }
    }
    sync
}

#[cfg(target_os = "android")]
unsafe extern "C" fn wrapped_gl_delete_sync(sync: *mut c_void) {
    assert_render_thread("glDeleteSync");
    if !sync.is_null() {
        let was_tracked = if let Ok(mut lock) = G_SESSION.active_fences.lock() {
            if let Some(pos) = lock.iter().position(|s| s.0 == sync) {
                lock.remove(pos);
                true
            } else {
                false
            }
        } else {
            false
        };
        if was_tracked {
            let del_fn = G_SESSION.real_gl_delete_sync.load(Ordering::Relaxed);
            if !del_fn.is_null() {
                let del: unsafe extern "C" fn(*mut c_void) = std::mem::transmute(del_fn);
                del(sync);
            }
        }
    }
}

/// Drains and deletes all tracked GL sync fences on the render thread.
///
/// # Safety
/// Must be called on the render thread while the owning GL context is current.
pub unsafe fn drain_active_fences() {
    assert_render_thread("drain_active_fences");
    let Ok(mut fences) = G_SESSION.active_fences.lock() else {
        return;
    };
    if fences.is_empty() {
        return;
    }
    let del_fn = G_SESSION.real_gl_delete_sync.load(Ordering::Relaxed);
    if del_fn.is_null() {
        fences.clear();
        return;
    }
    let del: unsafe extern "C" fn(*mut c_void) = std::mem::transmute(del_fn);
    let leaked = fences.len();
    for sync in fences.drain(..) {
        del(sync.0);
    }
    nlog(&format!("EGL: 已释放 {leaked} 个残留 fence 对象"));
}

pub(crate) unsafe extern "C" fn gl_proc_address(
    _ctx: *mut c_void,
    name: *const c_char,
) -> *mut c_void {
    #[cfg(target_os = "android")]
    {
        if !name.is_null() {
            let s = CStr::from_ptr(name).to_bytes();
            if s == b"glFenceSync" || s == b"glFenceSyncAPPLE" {
                let real = eglGetProcAddress(name);
                if !real.is_null() {
                    G_SESSION.real_gl_fence_sync.store(real, Ordering::Relaxed);
                    if G_SESSION
                        .real_gl_delete_sync
                        .load(Ordering::Relaxed)
                        .is_null()
                    {
                        let del = eglGetProcAddress(c"glDeleteSync".as_ptr().cast());
                        if !del.is_null() {
                            G_SESSION.real_gl_delete_sync.store(del, Ordering::Relaxed);
                        }
                    }
                    return wrapped_gl_fence_sync as *mut c_void;
                }
            } else if s == b"glDeleteSync" || s == b"glDeleteSyncAPPLE" {
                let real = eglGetProcAddress(name);
                if !real.is_null() {
                    G_SESSION.real_gl_delete_sync.store(real, Ordering::Relaxed);
                    return wrapped_gl_delete_sync as *mut c_void;
                }
            }
        }
        eglGetProcAddress(name)
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = name;
        std::ptr::null_mut()
    }
}

// ---------- eglPresentationTimeANDROID hardware phase-lock support ----------

pub type EglPresentationTimeAndroidFn =
    unsafe extern "C" fn(dpy: EGLDisplay, surface: EGLSurface, time: i64) -> EGLint;

#[cfg(target_os = "android")]
pub fn get_egl_presentation_time_fn() -> Option<EglPresentationTimeAndroidFn> {
    if !G_SESSION.egl_presentation_resolved.load(Ordering::Acquire) {
        unsafe {
            let proc = eglGetProcAddress(c"eglPresentationTimeANDROID".as_ptr().cast());
            if !proc.is_null() {
                G_SESSION
                    .real_egl_presentation_time
                    .store(proc, Ordering::Release);
                nlog("EGL: 成功动态解析 EGL_ANDROID_presentation_time 扩展");
            } else {
                nlog("EGL: 当前驱动未导出 eglPresentationTimeANDROID 扩展");
            }
        }
        G_SESSION
            .egl_presentation_resolved
            .store(true, Ordering::Release);
    }
    let p = G_SESSION.real_egl_presentation_time.load(Ordering::Acquire);
    if p.is_null() {
        None
    } else {
        unsafe {
            Some(std::mem::transmute::<
                *mut c_void,
                EglPresentationTimeAndroidFn,
            >(p))
        }
    }
}

#[cfg(not(target_os = "android"))]
pub fn get_egl_presentation_time_fn() -> Option<EglPresentationTimeAndroidFn> {
    None
}

pub fn compute_monotonic_presentation_ns(
    target_time_mpv_us: i64,
    now_mpv_us: i64,
    now_mono_ns: i64,
) -> Option<i64> {
    if target_time_mpv_us <= 0 || now_mono_ns <= 0 {
        return None;
    }
    let delta_us = target_time_mpv_us.saturating_sub(now_mpv_us);
    if delta_us < -50_000 {
        return None;
    }
    let delta_ns = delta_us.saturating_mul(1_000);
    Some(now_mono_ns.saturating_add(delta_ns))
}

// ---------- Probe and Pbuffer target ----------

pub(crate) enum ProbeTarget {
    Surfaceless,
    Pbuffer(EGLSurface),
}

#[cfg(target_os = "android")]
impl ProbeTarget {
    pub(crate) unsafe fn release(self, display: EGLDisplay) {
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if let ProbeTarget::Pbuffer(surface) = self {
            if eglDestroySurface(display, surface) != EGL_TRUE {
                egl_failure("eglDestroySurface(probe)");
            }
        }
    }
}

#[cfg(target_os = "android")]
pub(crate) unsafe fn bind_probe_target(
    display: EGLDisplay,
    ctx: EGLContext,
) -> Option<ProbeTarget> {
    if eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, ctx) == EGL_TRUE {
        return Some(ProbeTarget::Surfaceless);
    }
    let pbuffer_attribs: [EGLint; 5] = [EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE];
    let config_attribs: [EGLint; 5] = [
        EGL_SURFACE_TYPE,
        EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE,
        EGL_OPENGL_ES2_BIT,
        EGL_NONE,
    ];
    let mut config: EGLConfig = std::ptr::null_mut();
    let mut num_configs: EGLint = 0;
    if eglChooseConfig(
        display,
        config_attribs.as_ptr(),
        &mut config,
        1,
        &mut num_configs,
    ) != EGL_TRUE
        || num_configs < 1
    {
        egl_failure("eglChooseConfig(probe pbuffer)");
        return None;
    }
    let surface = eglCreatePbufferSurface(display, config, pbuffer_attribs.as_ptr());
    if surface == EGL_NO_SURFACE {
        egl_failure("eglCreatePbufferSurface(probe)");
        return None;
    }
    if eglMakeCurrent(display, surface, surface, ctx) != EGL_TRUE {
        egl_failure("eglMakeCurrent(probe pbuffer)");
        let _ = eglDestroySurface(display, surface);
        return None;
    }
    Some(ProbeTarget::Pbuffer(surface))
}

// ---------- Defense layer 3: GL context loss recovery (Context Recovery) ----------

pub static G_RECOVERY: Mutex<ContextRecovery> = Mutex::new(ContextRecovery::with_defaults());

#[cfg(target_os = "android")]
unsafe fn forget_active_fences() {
    if let Ok(mut fences) = G_SESSION.active_fences.lock() {
        if !fences.is_empty() {
            nlog(&format!(
                "EGL: 上下文已丢失，丢弃 {} 个 fence 句柄",
                fences.len()
            ));
            fences.clear();
        }
    }
}

#[cfg(target_os = "android")]
/// Recreates the EGL context and resets recovery state when the pipeline was marked dead.
///
/// # Safety
/// Must be called on the render thread; `mpv_render_ctx` must be a valid slot pointer.
pub unsafe fn revive_dead_pipeline(core: &mut EglCore, mpv_render_ctx: &mut *mut c_void) -> bool {
    if !G_SESSION.render_dead.load(Ordering::Acquire) && core.context != EGL_NO_CONTEXT {
        return true;
    }
    nlog("EGL: 新 surface 到达，尝试为已停用的管线重建上下文");

    if !mpv_render_ctx.is_null() {
        with_api_logged("mpv_render_context_free", |api| {
            (api.mpv_render_context_set_update_callback)(
                *mpv_render_ctx,
                None,
                std::ptr::null_mut(),
            );
            (api.mpv_render_context_free)(*mpv_render_ctx);
        });
        *mpv_render_ctx = std::ptr::null_mut();
    }
    forget_active_fences();
    super::blit::forget_blit_resources();

    if !core.recreate_context() {
        return false;
    }
    if let Ok(mut recovery) = G_RECOVERY.lock() {
        *recovery = ContextRecovery::with_defaults();
    }
    G_SESSION.render_dead.store(false, Ordering::Release);

    super::thread::request_video_rearm();
    nlog("EGL: 管线已恢复，渲染重新启用");
    true
}

/// Recovers from `EGL_CONTEXT_LOST` by rebuilding the EGL context, surface, and mpv render context.
///
/// # Safety
/// Must be called on the render thread with valid `core`, `slot`, and `mpv_render_ctx` pointers.
#[cfg(target_os = "android")]
pub unsafe fn recover_gl_context(
    core: &mut EglCore,
    slot: &mut SurfaceSlot,
    mpv_render_ctx: &mut *mut c_void,
) -> bool {
    let verdict = match G_RECOVERY.lock() {
        Ok(mut recovery) => recovery.on_context_lost(),
        Err(_) => RecoveryVerdict::Exhausted,
    };
    if verdict == RecoveryVerdict::Exhausted {
        nlog("EGL: 上下文恢复重试次数耗尽，停用渲染管线");
        G_SESSION.render_dead.store(true, Ordering::Release);
        return false;
    }

    nlog("EGL: 上下文丢失，开始执行原地恢复流程");
    if !mpv_render_ctx.is_null() {
        with_api_logged("mpv_render_context_free", |api| {
            (api.mpv_render_context_set_update_callback)(
                *mpv_render_ctx,
                None,
                std::ptr::null_mut(),
            );
            (api.mpv_render_context_free)(*mpv_render_ctx);
        });
        *mpv_render_ctx = std::ptr::null_mut();
    }
    forget_active_fences();
    super::blit::forget_blit_resources();
    slot.drop_surface();

    if !core.recreate_context() {
        nlog("EGL: 重建 EGLContext 失败");
        G_SESSION.render_dead.store(true, Ordering::Release);
        return false;
    }

    if slot
        .rebuild_surface(core.context, core.context_major)
        .is_err()
    {
        nlog("EGL: 为新上下文重建 EGLSurface 失败");
        G_SESSION.render_dead.store(true, Ordering::Release);
        return false;
    }

    ensure_render_context(mpv_render_ctx);
    if mpv_render_ctx.is_null() {
        nlog("EGL: 上下文重建后重新初始化 mpv_render_context 失败");
        G_SESSION.render_dead.store(true, Ordering::Release);
        return false;
    }

    super::thread::request_video_rearm();
    nlog("EGL: GL 上下文原地恢复成功");
    true
}

// ---------- Render context lifecycle ----------

// ---------- Debug forced failure ----------

/// Parses `debug.gyro.force_renderer` to decide whether a backend creation attempt should be forced to fail.
///
/// Values: `gpu-next` / `gpu` / `all`. Driven only by the shell/root-writable `debug.*` property, which normal installs
/// cannot set, to reproduce the whole 'creation failed -> error card -> switch backend -> recover' chain on device.
fn force_failure_matches(flag: &str, backend: u8) -> bool {
    match flag.trim() {
        "all" => true,
        "gpu-next" => backend == super::MPV_RENDERER_GPU_NEXT,
        "gpu" => backend == super::MPV_RENDERER_GPU,
        _ => false,
    }
}

#[cfg(target_os = "android")]
fn force_failure_configured(backend: u8) -> bool {
    extern "C" {
        fn __system_property_get(name: *const c_char, value: *mut c_char) -> c_int;
    }
    // PROP_VALUE_MAX = 92; longer property values get truncated, so only three short strings live here.
    let mut buf = [0 as c_char; 92];
    let len =
        unsafe { __system_property_get(c"debug.gyro.force_renderer".as_ptr(), buf.as_mut_ptr()) };
    if len <= 0 {
        return false;
    }
    let value = unsafe { CStr::from_ptr(buf.as_ptr()) };
    value
        .to_str()
        .map(|flag| force_failure_matches(flag, backend))
        .unwrap_or(false)
}

#[cfg(not(target_os = "android"))]
fn force_failure_configured(_backend: u8) -> bool {
    false
}

/// Normalizes the raw return value of a creation attempt into 'the error code to report'.
///
/// `rc == 0` with a still-null context means 'mpv claims success but gave no pointer': synthesize a non-zero error code,
/// otherwise callers see `error == 0` and treat it as success, showing a black screen with no hint.
fn resolve_renderer_error(rc: c_int, created: bool) -> c_int {
    if created {
        MPV_ERROR_SUCCESS
    } else if rc != MPV_ERROR_SUCCESS {
        rc
    } else {
        MPV_ERROR_GENERIC
    }
}

/// Lazily creates the `mpv_render_context` once an EGL context is current.
///
/// # Safety
/// Must be called on the render thread with a current GL context and valid `mpv_render_ctx` slot.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub unsafe fn ensure_render_context(mpv_render_ctx: &mut *mut c_void) {
    if !mpv_render_ctx.is_null() {
        return;
    }
    assert_render_thread("ensure_render_context");
    nlog("ATTACH[7]: mpv_render_context_create 开始");
    with_api_logged("mpv_render_context_create", |api| {
        let (_guard, handle) = match mpv_handle_guarded() {
            Ok(h) => h,
            Err(_) => return,
        };

        let mut init_params = MpvOpenGLInitParams {
            get_proc_address: gl_proc_address,
            get_proc_address_ctx: std::ptr::null_mut(),
        };
        let mut api_type = [
            b'o' as c_char,
            b'p' as c_char,
            b'e' as c_char,
            b'n' as c_char,
            b'g' as c_char,
            b'l' as c_char,
            0,
        ];
        let desired = super::desired_mpv_renderer();
        let mut try_create = |backend: u8, out_ctx: &mut *mut c_void| -> c_int {
            if force_failure_configured(backend) {
                nlog(&format!(
                    "EGL: [debug] debug.gyro.force_renderer 命中，强制后端 code={backend} 创建失败"
                ));
                return MPV_ERROR_GENERIC;
            }
            let mut renderer_gpu = [b'g' as c_char, b'p' as c_char, b'u' as c_char, 0];
            let mut renderer_gpu_next = [
                b'g' as c_char,
                b'p' as c_char,
                b'u' as c_char,
                b'-' as c_char,
                b'n' as c_char,
                b'e' as c_char,
                b'x' as c_char,
                b't' as c_char,
                0,
            ];
            let renderer_ptr = if backend == super::MPV_RENDERER_GPU_NEXT {
                renderer_gpu_next.as_mut_ptr() as *mut c_void
            } else {
                renderer_gpu.as_mut_ptr() as *mut c_void
            };
            let mut params = [
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_API_TYPE,
                    data: api_type.as_mut_ptr() as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_OPENGL_INIT_PARAMS,
                    data: &mut init_params as *mut _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_RENDERER,
                    data: renderer_ptr,
                },
                MpvRenderParam {
                    param_type: 0,
                    data: std::ptr::null_mut(),
                },
            ];
            (api.mpv_render_context_create)(out_ctx, handle, params.as_mut_ptr())
        };

        // The chosen backend does not fall back: on failure keep the error code and attempted fact, and let the error card let the user switch explicitly.
        let rc = try_create(desired, mpv_render_ctx);
        // Success = returns 0 and really got a context; checking only rc would treat '0 with null pointer' as success.
        let created = rc == MPV_ERROR_SUCCESS && !mpv_render_ctx.is_null();
        // Write the whole batch at once: reads and writes share one lock. A creation inserted between five separate JNI reads would yield half-new half-old values.
        super::update_render_backend(|snapshot| {
            snapshot.context_ready = created;
            if created {
                snapshot.active = desired;
            }
            snapshot.attempted = desired;
            snapshot.error = resolve_renderer_error(rc, created);
        });
        nlog("ATTACH[8]: mpv_render_context_create 返回");
        if created {
            let label = if desired == super::MPV_RENDERER_GPU_NEXT {
                "gpu-next"
            } else {
                "gpu"
            };
            nlog(&format!(
                "EGL: mpv_render_context (OpenGL, {label}) 创建成功"
            ));
        } else {
            nlog(&format!("EGL: mpv_render_context 创建失败 rc={rc}"));
        }
        // Failure must notify too: the UI only reads the error code and attempted from the event; no notification means no user-visible path for the failure.
        crate::events::notify_render_backend_changed();

        if created {
            (api.mpv_render_context_set_update_callback)(
                *mpv_render_ctx,
                Some(mpv_update_callback),
                std::ptr::null_mut(),
            );
            nlog("EGL: 注册 mpv_render_context update callback 完成");
        }
    });
}

/// Frees `mpv_render_ctx` on the currently bound GL context without unbinding EGL.
///
/// # Safety
/// Must be called on the render thread while the owning GL context is current.
#[cfg(target_os = "android")]
pub unsafe fn free_render_context_on_current(mpv_render_ctx: &mut *mut c_void) {
    assert_render_thread("free_render_context_on_current");
    if mpv_render_ctx.is_null() {
        return;
    }
    super::blit::destroy_blit_resources();
    with_api_logged("mpv_render_context_free", |api| {
        (api.mpv_render_context_set_update_callback)(*mpv_render_ctx, None, std::ptr::null_mut());
        (api.mpv_render_context_free)(*mpv_render_ctx);
    });
    super::set_render_context_ready(false);
    *mpv_render_ctx = std::ptr::null_mut();
    drain_active_fences();
}

/// Frees `mpv_render_ctx` while ensuring a GL context is bound on the render thread.
///
/// # Safety
/// Must be called on the render thread with valid `display`, `context`, and `mpv_render_ctx`.
#[cfg(target_os = "android")]
pub unsafe fn free_render_context(
    display: EGLDisplay,
    context: EGLContext,
    mpv_render_ctx: &mut *mut c_void,
) {
    assert_render_thread("free_render_context");
    if mpv_render_ctx.is_null() {
        return;
    }
    let target = bind_probe_target(display, context);
    free_render_context_on_current(mpv_render_ctx);
    if let Some(target) = target {
        target.release(display);
    }
}

/// Callback registered with `mpv_render_context_set_update_callback` to wake the render thread.
///
/// # Safety
/// Invoked by libmpv from an arbitrary internal thread.
pub unsafe extern "C" fn mpv_update_callback(_ctx: *mut c_void) {
    if !super::thread::G_FRAME_GATE.try_acquire() {
        return;
    }
    let sent = super::thread::render_sender()
        .map(|sender| {
            sender
                .send(super::thread::RenderCommand::NotifyFrame)
                .is_ok()
        })
        .unwrap_or(false);
    if !sent {
        super::thread::G_FRAME_GATE.release();
    }
}

/// Drains a pending mpv render update without presenting when no surface is attached.
///
/// # Safety
/// `ctx` must be a valid `mpv_render_context` pointer.
pub unsafe fn skip_frame_native(ctx: *mut c_void) {
    let _ = with_api(|api| {
        let flags = (api.mpv_render_context_update)(ctx);
        if flags & MPV_RENDER_UPDATE_FRAME == 0 {
            return;
        }
        let skip: c_int = 1;
        let block_for_target: c_int = 0;
        let mut params = [
            MpvRenderParam {
                param_type: MPV_RENDER_PARAM_SKIP_RENDERING,
                data: &skip as *const _ as *mut c_void,
            },
            MpvRenderParam {
                param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                data: &block_for_target as *const _ as *mut c_void,
            },
            MpvRenderParam {
                param_type: 0,
                data: std::ptr::null_mut(),
            },
        ];
        let _ = (api.mpv_render_context_render)(ctx, params.as_mut_ptr());
    });
}

/// Renders one frame via `mpv_render_context_render` and swaps the EGL window surface.
///
/// # Safety
/// Must be called on the render thread with valid `display`, `surface`, and `ctx` handles.
#[cfg(target_os = "android")]
pub unsafe fn draw_frame_native(
    display: EGLDisplay,
    surface: EGLSurface,
    ctx: *mut c_void,
    force: bool,
    context_major: i32,
) -> DrawOutcome {
    if ctx.is_null() || surface == EGL_NO_SURFACE {
        return DrawOutcome::Skipped;
    }
    assert_render_thread("draw_frame_native");
    with_api(|api| {
        let _trace_frame = crate::TraceScope::new(c"draw_frame_native");
        let flags = (api.mpv_render_context_update)(ctx);
        let has_new_mpv_frame = (flags & MPV_RENDER_UPDATE_FRAME) != 0;
        if !force && !has_new_mpv_frame {
            let starved = G_SESSION.frames_starved.fetch_add(1, Ordering::Relaxed) + 1;
            if starved.is_multiple_of(120) {
                nlog(&format!(
                    "RENDER: presented={} starved={}",
                    G_SESSION.frames_drawn.load(Ordering::Relaxed),
                    starved
                ));
            }
            return DrawOutcome::Skipped;
        }

        let awaiting_first_frame = G_SESSION.awaiting_first_frame.load(Ordering::Acquire);

        let mut w: EGLint = 0;
        let mut h: EGLint = 0;
        eglQuerySurface(display, surface, EGL_WIDTH, &mut w);
        eglQuerySurface(display, surface, EGL_HEIGHT, &mut h);
        if w <= 0 || h <= 0 {
            return DrawOutcome::Skipped;
        }

        let prefer_hdr = super::is_hdr_output();
        let transform = super::transform::get_content_transform();

        let mut frame_info = MpvRenderFrameInfo {
            flags: 0,
            target_time: 0,
        };
        let param = MpvRenderParam {
            param_type: MPV_RENDER_PARAM_NEXT_FRAME_INFO,
            data: &mut frame_info as *mut MpvRenderFrameInfo as *mut c_void,
        };
        let have_info = (api.mpv_render_context_get_info)(ctx, param) == MPV_ERROR_SUCCESS;
        let is_redraw = have_info && frame_info.flags & MPV_RENDER_FRAME_INFO_REDRAW != 0;
        if is_redraw && awaiting_first_frame {
            nlog("RENDER: 换片中的重绘帧（内容仍是上一部），继续等待首帧");
        }

        let active_backend = super::active_mpv_renderer();
        let ambient_enabled = super::transform::is_ambient_mode();
        let use_hybrid_blit = (active_backend == super::MPV_RENDERER_GPU_NEXT
            && !transform.is_identity)
            || ambient_enabled;

        let presentation_ns = if has_new_mpv_frame
            && have_info
            && !is_redraw
            && frame_info.target_time > 0
        {
            let mpv_h = G_MPVP.load(Ordering::Acquire);
            if mpv_h.is_null() {
                None
            } else {
                let now_mpv_us = (api.mpv_get_time_us)(mpv_h);
                let now_mono_ns = monotonic_ns();
                compute_monotonic_presentation_ns(frame_info.target_time, now_mpv_us, now_mono_ns)
            }
        } else {
            None
        };

        let render_start = Instant::now();
        let (render_rc, should_report_swap) = if use_hybrid_blit {
            G_SESSION
                .pending_shader_restore
                .store(false, Ordering::Release);
            let _trace_render = crate::TraceScope::new(c"mpv_render_blit_gpu_next");
            let video_dw = G_SESSION.cached_dwidth.load(Ordering::Acquire);
            let video_dh = G_SESSION.cached_dheight.load(Ordering::Acquire);
            let video_rotate = G_SESSION.cached_rotate.load(Ordering::Acquire);
            let (off_w, off_h) =
                super::blit::compute_offscreen_dimensions(w, h, video_dw, video_dh, video_rotate);
            let fit_matrix = if transform.is_identity {
                super::blit::compute_fit_matrix(w, h, off_w, off_h)
            } else {
                transform.matrix
            };
            let Some(res) = super::blit::render_and_blit_transformed(
                api,
                ctx,
                super::blit::BlitDrawParams {
                    offscreen_spec: super::blit::OffscreenSpec {
                        width: off_w,
                        height: off_h,
                        prefer_hdr,
                    },
                    viewport_width: w,
                    viewport_height: h,
                    has_new_mpv_frame,
                    matrix: &fit_matrix,
                    ambient_mode: ambient_enabled,
                    context_major,
                },
            ) else {
                return DrawOutcome::Skipped;
            };
            (MPV_ERROR_SUCCESS, res.mpv_rendered)
        } else {
            super::blit::invalidate_cache();
            let fbo = MpvOpenGLFbo {
                fbo: 0,
                w,
                h,
                internal_format: if prefer_hdr { GL_RGB10_A2 } else { 0 },
            };
            let flip: c_int = 1;
            let pts_fn = get_egl_presentation_time_fn();
            let block_for_target: c_int = if pts_fn.is_some() { 0 } else { 1 };
            let restore_shaders = G_SESSION.shader_restore_due.swap(false, Ordering::AcqRel);
            let skip_shaders_flag: c_int = if active_backend == super::MPV_RENDERER_GPU
                && force
                && !has_new_mpv_frame
                && !restore_shaders
            {
                1
            } else {
                0
            };
            if skip_shaders_flag != 0 {
                G_SESSION
                    .pending_shader_restore
                    .store(true, Ordering::Release);
            } else {
                G_SESSION
                    .pending_shader_restore
                    .store(false, Ordering::Release);
            }
            let output_transform_ptr: *mut c_void =
                if active_backend == super::MPV_RENDERER_GPU && !transform.is_identity {
                    transform.matrix.as_ptr() as *mut c_void
                } else {
                    std::ptr::null_mut()
                };
            let mut params = [
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_OPENGL_FBO,
                    data: &fbo as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_FLIP_Y,
                    data: &flip as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                    data: &block_for_target as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_OUTPUT_TRANSFORM,
                    data: output_transform_ptr,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_SKIP_USER_SHADERS,
                    data: &skip_shaders_flag as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: 0,
                    data: std::ptr::null_mut(),
                },
            ];
            let rc = {
                let _trace_render = crate::TraceScope::new(c"mpv_render_context_render");
                (api.mpv_render_context_render)(ctx, params.as_mut_ptr())
            };
            if rc != MPV_ERROR_SUCCESS {
                nlog(&format!(
                    "draw_frame_native: mpv_render_context_render 失败 rc={rc} fbo=0"
                ));
            }
            (rc, true)
        };
        let render_ms = render_start.elapsed().as_millis();

        let pts_fn = get_egl_presentation_time_fn();
        if let (Some(target_mono_ns), Some(set_pts)) = (presentation_ns, pts_fn) {
            set_pts(display, surface, target_mono_ns);
        }

        let swap_start = Instant::now();
        let swap_rc = {
            let _trace_swap = crate::TraceScope::new(c"eglSwapBuffers");
            eglSwapBuffers(display, surface)
        };
        let swap_ms = swap_start.elapsed().as_millis();
        if render_ms > 150 || swap_ms > 150 {
            nlog(&format!(
                "RENDER: SLOW render={render_ms}ms swap={swap_ms}ms buf={w}x{h}"
            ));
        }

        let file_loaded = G_SESSION.file_loaded_reached.load(Ordering::Acquire);
        // SurfaceView stays full-screen and mpv renders letterboxed/fitted inside it, so the
        // hardware buffer aspect matches the display viewport rather than individual video clips.
        let aspect_mismatch = w <= 0 || h <= 0;
        let load_start = G_SESSION.load_started_ms.load(Ordering::Relaxed);
        let now_ms = monotonic_ms() as u64;
        let waited_ms = now_ms.saturating_sub(load_start);

        if render_rc == MPV_ERROR_SUCCESS && swap_rc == EGL_TRUE {
            if should_report_swap {
                (api.mpv_render_context_report_swap)(ctx);
            }
            if awaiting_first_frame
                && FirstFrameGate::should_signal(
                    file_loaded,
                    force,
                    is_redraw,
                    aspect_mismatch,
                    waited_ms,
                )
            {
                let cur_epoch = crate::events::current_epoch();
                let frame_epoch = G_RENDER_EPOCH.load(Ordering::Acquire);
                if frame_epoch >= cur_epoch {
                    crate::events::signal_first_frame();
                }
            }
        }
        let elapsed = render_start.elapsed();

        if swap_rc != EGL_TRUE {
            let err = eglGetError();
            nlog(&format!(
                "RENDER: eglSwapBuffers 失败 rc={swap_rc} error={}(0x{err:X})",
                egl_error_name(err)
            ));
            return if err == EGL_CONTEXT_LOST {
                DrawOutcome::ContextLost
            } else {
                DrawOutcome::Skipped
            };
        }

        let now_ms = monotonic_ms() as u64;
        let previous_ms = G_SESSION.last_draw_ms.swap(now_ms, Ordering::Relaxed);
        let gap_ms = if previous_ms == 0 {
            0
        } else {
            now_ms.saturating_sub(previous_ms) as u128
        };
        if gap_ms > 100 {
            nlog(&format!("RENDER: GAP {gap_ms}ms buf={w}x{h}"));
        }

        let presented = G_SESSION.frames_drawn.fetch_add(1, Ordering::Relaxed) + 1;
        if presented <= 3 || presented.is_multiple_of(300) {
            nlog(&format!(
                "RENDER: presented={} elapsed={}ms starved={} gap={}ms buf={}x{}",
                presented,
                elapsed.as_millis(),
                G_SESSION.frames_starved.load(Ordering::Relaxed),
                gap_ms,
                w,
                h
            ));
        }

        DrawOutcome::Presented
    })
    .unwrap_or(DrawOutcome::Skipped)
}

/// Host stub for `revive_dead_pipeline`.
///
/// # Safety
/// No-op on non-Android hosts.
#[cfg(not(target_os = "android"))]
pub unsafe fn revive_dead_pipeline(_core: &mut EglCore, _mpv_render_ctx: &mut *mut c_void) -> bool {
    false
}

/// Host stub for `recover_gl_context`.
///
/// # Safety
/// No-op on non-Android hosts.
#[cfg(not(target_os = "android"))]
pub unsafe fn recover_gl_context(
    _core: &mut EglCore,
    _slot: &mut SurfaceSlot,
    _mpv_render_ctx: &mut *mut c_void,
) -> bool {
    false
}

/// Host stub for `free_render_context_on_current`.
///
/// # Safety
/// Clears `*mpv_render_ctx` on non-Android hosts; `mpv_render_ctx` must be a valid reference.
#[cfg(not(target_os = "android"))]
pub unsafe fn free_render_context_on_current(mpv_render_ctx: &mut *mut c_void) {
    *mpv_render_ctx = std::ptr::null_mut();
}

/// Host stub for `free_render_context`.
///
/// # Safety
/// Clears `*mpv_render_ctx` on non-Android hosts; `mpv_render_ctx` must be a valid reference.
#[cfg(not(target_os = "android"))]
pub unsafe fn free_render_context(
    _display: EGLDisplay,
    _context: EGLContext,
    mpv_render_ctx: &mut *mut c_void,
) {
    free_render_context_on_current(mpv_render_ctx);
}

/// Host stub for `draw_frame_native`.
///
/// # Safety
/// No-op on non-Android hosts.
#[cfg(not(target_os = "android"))]
pub unsafe fn draw_frame_native(
    _display: EGLDisplay,
    _surface: EGLSurface,
    _ctx: *mut c_void,
    _force: bool,
    _context_major: i32,
) -> DrawOutcome {
    DrawOutcome::Skipped
}

/// Clamps screenshot dimensions to `[1, max_dim]`, scaling proportionally when above the limit.
pub fn clamp_screenshot_dimensions(width: i32, height: i32, max_dim: i32) -> Option<(i32, i32)> {
    if width <= 0 || height <= 0 || max_dim <= 0 {
        return None;
    }
    let longest = width.max(height);
    if longest <= max_dim {
        return Some((width, height));
    }
    let scale = max_dim as f64 / longest as f64;
    let w = ((width as f64 * scale).round() as i32).max(1);
    let h = ((height as f64 * scale).round() as i32).max(1);
    Some((w, h))
}

/// Creates a temporary offscreen FBO in the render thread's current EGL context and calls `mpv_render_context_render`
/// to render the current frame at the video's native display resolution and read back top-up RGBA pixels via `glReadPixels`.
///
/// # Safety
/// Must be called on the render thread with a current GL context and valid `ctx` pointer.
#[cfg(target_os = "android")]
pub unsafe fn capture_frame_native(
    ctx: *mut c_void,
    req_width: i32,
    req_height: i32,
    include_subtitles: bool,
) -> Option<(i32, i32, Vec<u8>)> {
    if ctx.is_null() {
        return None;
    }
    assert_render_thread("capture_frame_native");
    let (raw_w, raw_h) = if req_width > 0 && req_height > 0 {
        (req_width, req_height)
    } else {
        (
            G_SESSION.cached_dwidth.load(Ordering::Acquire) as i32,
            G_SESSION.cached_dheight.load(Ordering::Acquire) as i32,
        )
    };
    let (w, h) = clamp_screenshot_dimensions(raw_w, raw_h, 4096)?;

    with_api(|api| {
        let mut tex_id: u32 = 0;
        let mut fbo_id: u32 = 0;
        glGenTextures(1, &mut tex_id);
        glGenFramebuffers(1, &mut fbo_id);
        if tex_id == 0 || fbo_id == 0 {
            if fbo_id != 0 {
                glDeleteFramebuffers(1, &fbo_id);
            }
            if tex_id != 0 {
                glDeleteTextures(1, &tex_id);
            }
            return None;
        }

        glBindTexture(GL_TEXTURE_2D, tex_id);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(
            GL_TEXTURE_2D,
            0,
            GL_RGBA as i32,
            w,
            h,
            0,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            std::ptr::null(),
        );

        glBindFramebuffer(GL_FRAMEBUFFER, fbo_id);
        glFramebufferTexture2D(
            GL_FRAMEBUFFER,
            GL_COLOR_ATTACHMENT0,
            GL_TEXTURE_2D,
            tex_id,
            0,
        );

        let result = if glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE {
            nlog(&format!("CAPTURE: FBO 未就绪 ({w}x{h})"));
            None
        } else {
            let fbo = MpvOpenGLFbo {
                fbo: fbo_id as c_int,
                w,
                h,
                internal_format: 0,
            };
            // FLIP_Y = 0 makes glReadPixels row 0 map directly to the top of the frame, avoiding a CPU vertical flip.
            let flip: c_int = 0;
            let block_for_target: c_int = 0;
            let skip_subtitles: c_int = if include_subtitles { 0 } else { 1 };
            let mut params = [
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_OPENGL_FBO,
                    data: &fbo as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_FLIP_Y,
                    data: &flip as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                    data: &block_for_target as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_SKIP_SUBTITLES,
                    data: &skip_subtitles as *const _ as *mut c_void,
                },
                MpvRenderParam {
                    param_type: 0,
                    data: std::ptr::null_mut(),
                },
            ];
            let mut restore_sub_vis = false;
            if super::active_mpv_renderer() == super::MPV_RENDERER_GPU_NEXT && !include_subtitles {
                if let Ok((_guard, handle)) = mpv_handle_guarded() {
                    let mut vis: c_int = 0;
                    if (api.mpv_get_property)(
                        handle,
                        c"sub-visibility".as_ptr().cast(),
                        crate::mpv::MPV_FORMAT_FLAG,
                        std::ptr::from_mut(&mut vis).cast::<c_void>(),
                    ) == MPV_ERROR_SUCCESS
                        && vis != 0
                    {
                        let mut off: c_int = 0;
                        if (api.mpv_set_property)(
                            handle,
                            c"sub-visibility".as_ptr().cast(),
                            crate::mpv::MPV_FORMAT_FLAG,
                            std::ptr::from_mut(&mut off).cast::<c_void>(),
                        ) == MPV_ERROR_SUCCESS
                        {
                            restore_sub_vis = true;
                        }
                    }
                }
            }
            let rc = (api.mpv_render_context_render)(ctx, params.as_mut_ptr());
            if restore_sub_vis {
                if let Ok((_guard, handle)) = mpv_handle_guarded() {
                    let mut on: c_int = 1;
                    let _ = (api.mpv_set_property)(
                        handle,
                        c"sub-visibility".as_ptr().cast(),
                        crate::mpv::MPV_FORMAT_FLAG,
                        std::ptr::from_mut(&mut on).cast::<c_void>(),
                    );
                }
            }
            if rc != MPV_ERROR_SUCCESS {
                nlog(&format!("CAPTURE: mpv_render_context_render 失败 rc={rc}"));
                None
            } else {
                let byte_len = (w as usize) * (h as usize) * 4;
                let mut pixels = vec![0u8; byte_len];
                while glGetError() != GL_NO_ERROR {}
                let mut prev_pack_alignment: i32 = 4;
                glGetIntegerv(GL_PACK_ALIGNMENT, &mut prev_pack_alignment);
                glBindFramebuffer(GL_FRAMEBUFFER, fbo_id);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
                glReadPixels(
                    0,
                    0,
                    w,
                    h,
                    GL_RGBA,
                    GL_UNSIGNED_BYTE,
                    pixels.as_mut_ptr() as *mut c_void,
                );
                glPixelStorei(GL_PACK_ALIGNMENT, prev_pack_alignment);
                let gl_err = glGetError();
                if gl_err != GL_NO_ERROR {
                    nlog(&format!("CAPTURE: glReadPixels 失败 glError=0x{gl_err:X}"));
                    None
                } else {
                    Some((w, h, pixels))
                }
            }
        };

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        glDeleteFramebuffers(1, &fbo_id);
        glDeleteTextures(1, &tex_id);
        result
    })
    .ok()
    .flatten()
}

#[cfg(test)]
mod screenshot_tests {
    use super::clamp_screenshot_dimensions;

    #[test]
    fn clamp_keeps_valid_dimensions_under_limit() {
        assert_eq!(
            clamp_screenshot_dimensions(1920, 1080, 4096),
            Some((1920, 1080))
        );
        assert_eq!(
            clamp_screenshot_dimensions(3840, 2160, 4096),
            Some((3840, 2160))
        );
    }

    #[test]
    fn clamp_scales_oversized_dimensions_preserving_aspect() {
        assert_eq!(
            clamp_screenshot_dimensions(8192, 4096, 4096),
            Some((4096, 2048))
        );
        assert_eq!(clamp_screenshot_dimensions(0, 1080, 4096), None);
        assert_eq!(clamp_screenshot_dimensions(1920, -1, 4096), None);
    }
}

#[cfg(test)]
mod renderer_error_tests {
    use super::*;

    #[test]
    fn success_requires_a_real_context_pointer() {
        // Returns 0 with a valid pointer: success, the error code must be 0.
        assert_eq!(MPV_ERROR_SUCCESS, resolve_renderer_error(0, true));
    }

    #[test]
    fn rc_zero_with_null_context_is_reported() {
        // Returns 0 but gave no context: must synthesize a non-zero error code, otherwise the UI thinks it succeeded and shows a black screen with no hint.
        let code = resolve_renderer_error(0, false);
        assert_ne!(MPV_ERROR_SUCCESS, code);
        assert_eq!(MPV_ERROR_GENERIC, code);
    }

    #[test]
    fn mpv_error_code_is_preserved() {
        assert_eq!(-13, resolve_renderer_error(-13, false));
    }

    #[test]
    fn non_zero_rc_with_valid_context_is_still_success() {
        // A valid pointer means created: do not treat 'non-zero return with a context' as failure.
        assert_eq!(MPV_ERROR_SUCCESS, resolve_renderer_error(-13, true));
    }

    #[test]
    fn forced_failure_flag_targets_exactly_one_backend() {
        let gpu = super::super::MPV_RENDERER_GPU;
        let gpu_next = super::super::MPV_RENDERER_GPU_NEXT;

        assert!(force_failure_matches("all", gpu));
        assert!(force_failure_matches("all", gpu_next));

        assert!(force_failure_matches("gpu-next", gpu_next));
        assert!(!force_failure_matches("gpu-next", gpu));

        assert!(force_failure_matches("gpu", gpu));
        assert!(!force_failure_matches("gpu", gpu_next));

        // An unset property reads as an empty string and must match none of them.
        assert!(!force_failure_matches("", gpu));
        assert!(!force_failure_matches("", gpu_next));
        assert!(!force_failure_matches("nonsense", gpu));
    }
}
