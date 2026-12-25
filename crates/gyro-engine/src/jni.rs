//! JNI 导出函数（供 Kotlin/Java 层 GyroNative 调用）

#![cfg_attr(not(target_os = "android"), allow(dead_code, unused_imports))]

use jni::objects::{JClass, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jdouble, jfloatArray, jint, jlong, jobject, JNI_VERSION_1_6};
use jni::{JNIEnv, JavaVM};
use std::collections::HashMap;
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::sync::atomic::Ordering;
use std::sync::{Mutex, OnceLock};

use crate::events::{
    cache_class, event_thread, EVENT_THREAD, G_APP_CTX, G_EVENT_THREAD_EXIT, G_VM,
};
use crate::logic::FrameCounter;
use crate::mpv::{
    mpv_handle_guarded, take_mpv_handle_for_teardown, with_api, G_MPVP, HANDLE_VALID,
    MPV_ERROR_SUCCESS, MPV_FORMAT_DOUBLE, MPV_FORMAT_FLAG, MPV_FORMAT_INT64, MPV_FORMAT_STRING,
};
use crate::render::{
    clear_render_thread, ensure_render_thread, render_sender, window_ref, NativeWindowPtr,
    RenderCommand, G_GPU_RENDERER, G_ZERO_COPY_SAFE,
};
#[cfg(target_os = "android")]
use crate::render::{
    ANativeWindow_acquire, ANativeWindow_fromSurface, ANativeWindow_release, AndroidBitmapInfo,
    AndroidBitmap_getInfo, AndroidBitmap_lockPixels, AndroidBitmap_unlockPixels,
    ANDROID_BITMAP_FORMAT_RGBA_8888, ANDROID_BITMAP_RESULT_SUCCESS,
};
use crate::{log_error, nlog, reset_engine_lifecycle_state, safe_terminate_engine};

#[cfg(unix)]
extern "C" {
    fn dlsym(handle: *mut c_void, symbol: *const c_char) -> *mut c_void;
    fn dlopen(filename: *const c_char, flags: c_int) -> *mut c_void;
}
#[cfg(unix)]
const RTLD_LAZY: c_int = 0x0001;

#[cfg(unix)]
fn resolve_avcodec_symbol(name: &str) -> *mut c_void {
    const CANDIDATES: [&str; 2] = ["libavcodec.so", "libavutil.so"];
    let Ok(cname) = CString::new(name) else {
        return std::ptr::null_mut();
    };
    unsafe {
        let mut p = dlsym(std::ptr::null_mut(), cname.as_ptr());
        if p.is_null() {
            for lib in CANDIDATES {
                let Ok(soname) = CString::new(lib) else {
                    continue;
                };
                let handle = dlopen(soname.as_ptr(), RTLD_LAZY);
                if !handle.is_null() {
                    p = dlsym(handle, cname.as_ptr());
                    if !p.is_null() {
                        break;
                    }
                }
            }
        }
        p
    }
}

#[cfg(not(unix))]
fn resolve_avcodec_symbol(_name: &str) -> *mut c_void {
    std::ptr::null_mut()
}

pub(crate) fn match_static_property(name: &str) -> Option<&'static CStr> {
    match name {
        "time-pos" => Some(c"time-pos"),
        "duration" => Some(c"duration"),
        "pause" => Some(c"pause"),
        "paused-for-cache" => Some(c"paused-for-cache"),
        "eof-reached" => Some(c"eof-reached"),
        "demuxer-cache-time" => Some(c"demuxer-cache-time"),
        "speed" => Some(c"speed"),
        "dwidth" => Some(c"dwidth"),
        "dheight" => Some(c"dheight"),
        "width" => Some(c"width"),
        "height" => Some(c"height"),
        "video-out-params/dw" => Some(c"video-out-params/dw"),
        "video-out-params/dh" => Some(c"video-out-params/dh"),
        "video-out-params/rotate" => Some(c"video-out-params/rotate"),
        "video-params/rotate" => Some(c"video-params/rotate"),
        "container-fps" => Some(c"container-fps"),
        "estimated-vf-fps" => Some(c"estimated-vf-fps"),
        "frame-drop-count" => Some(c"frame-drop-count"),
        "vo-delayed-frame-count" => Some(c"vo-delayed-frame-count"),
        "mistimed-frame-count" => Some(c"mistimed-frame-count"),
        "hwdec-current" => Some(c"hwdec-current"),
        "media-title" => Some(c"media-title"),
        "display-fps" => Some(c"display-fps"),
        "display-fps-override" => Some(c"display-fps-override"),
        "sub-delay" => Some(c"sub-delay"),
        "audio-delay" => Some(c"audio-delay"),
        "sub-scale" => Some(c"sub-scale"),
        "sub-pos" => Some(c"sub-pos"),
        "chapter" => Some(c"chapter"),
        "deband" => Some(c"deband"),
        "brightness" => Some(c"brightness"),
        "contrast" => Some(c"contrast"),
        "saturation" => Some(c"saturation"),
        "volume" => Some(c"volume"),
        "af" => Some(c"af"),
        _ => None,
    }
}

fn with_property_cstr<R>(
    env: &mut JNIEnv,
    name: &JString,
    f: impl FnOnce(&CStr) -> Result<R, String>,
) -> Result<R, String> {
    let s = env.get_string(name).map_err(|_| "get_string failed")?;
    let s_str = s.to_str().unwrap_or("");
    if let Some(static_cstr) = match_static_property(s_str) {
        f(static_cstr)
    } else {
        let cstr = CString::new(s_str).map_err(|_| "interior nul")?;
        f(&cstr)
    }
}

fn jstr_to_cstring(env: &mut JNIEnv, s: &JString) -> Result<CString, String> {
    let jstr = env.get_string(s).map_err(|_| "get_string failed")?;
    CString::new(jstr.to_bytes()).map_err(|_| "interior nul".into())
}

/// 把 `hdr-output` 伪选项映射成输出色彩空间。
///
/// 取值与 Kotlin 写入的 `target-trc` 是同一套 token，这样 EGL surface 的 colorspace 与 mpv
/// 编码进去的曲线不可能指向不同目标。`yes`/`auto` 保留给旧调用点，等价于 PQ。
fn parse_output_colorspace(value: &str) -> u8 {
    match value {
        "pq" | "yes" | "auto" | "true" | "1" => crate::render::OUTPUT_COLORSPACE_PQ,
        "hlg" => crate::render::OUTPUT_COLORSPACE_HLG,
        _ => crate::render::OUTPUT_COLORSPACE_SDR,
    }
}

#[inline]
fn catch_jni_panic<R, F>(func_name: &'static str, default: R, f: F) -> R
where
    F: FnOnce() -> R + std::panic::UnwindSafe,
{
    match std::panic::catch_unwind(f) {
        Ok(res) => res,
        Err(e) => {
            let msg = if let Some(s) = e.downcast_ref::<&str>() {
                *s
            } else if let Some(s) = e.downcast_ref::<String>() {
                s.as_str()
            } else {
                "unknown panic"
            };
            nlog(&format!(
                "FATAL: JNI 边界拦截到未捕获的 Panic [{func_name}]: {msg}"
            ));
            default
        }
    }
}

/// JNI 统一安全网关切面：自动注入异常拦截与日志屏障，杜绝任何裸奔入口
macro_rules! jni_fn {
    (
        $(#[$meta:meta])*
        fn $name:ident($($arg:ident : $arg_ty:ty),*) -> $ret:ty, default = $default:expr; $body:block
    ) => {
        $(#[$meta])*
        extern "system" fn $name($($arg : $arg_ty),*) -> $ret {
            catch_jni_panic(stringify!($name), $default, std::panic::AssertUnwindSafe(|| $body))
        }
    };
    (
        $(#[$meta:meta])*
        fn $name:ident($($arg:ident : $arg_ty:ty),*) $body:block
    ) => {
        $(#[$meta])*
        extern "system" fn $name($($arg : $arg_ty),*) {
            catch_jni_panic(stringify!($name), (), std::panic::AssertUnwindSafe(|| $body));
        }
    };
}

fn register_gyro_natives(env: &mut JNIEnv, class: &JClass) -> Result<(), jni::errors::Error> {
    let methods = [
        jni::NativeMethod {
            name: "create".into(),
            sig: "(Landroid/content/Context;)V".into(),
            fn_ptr: native_create as *mut c_void,
        },
        jni::NativeMethod {
            name: "init".into(),
            sig: "()V".into(),
            fn_ptr: native_init as *mut c_void,
        },
        jni::NativeMethod {
            name: "destroy".into(),
            sig: "()V".into(),
            fn_ptr: native_destroy as *mut c_void,
        },
        jni::NativeMethod {
            name: "attachSurface".into(),
            sig: "(Landroid/view/Surface;)V".into(),
            fn_ptr: native_attach_surface as *mut c_void,
        },
        jni::NativeMethod {
            name: "detachSurface".into(),
            sig: "()V".into(),
            fn_ptr: native_detach_surface as *mut c_void,
        },
        jni::NativeMethod {
            name: "redraw".into(),
            sig: "()V".into(),
            fn_ptr: native_redraw as *mut c_void,
        },
        jni::NativeMethod {
            name: "rebuildSurface".into(),
            sig: "()V".into(),
            fn_ptr: native_rebuild_surface as *mut c_void,
        },
        jni::NativeMethod {
            name: "captureFrameIntoBitmap".into(),
            sig: "(Landroid/graphics/Bitmap;Z)Z".into(),
            fn_ptr: native_capture_frame_into_bitmap as *mut c_void,
        },
        jni::NativeMethod {
            name: "setContentTransform".into(),
            sig: "([FZ)V".into(),
            fn_ptr: native_set_content_transform as *mut c_void,
        },
        jni::NativeMethod {
            name: "setRenderBackend".into(),
            sig: "(I)V".into(),
            fn_ptr: native_set_render_backend as *mut c_void,
        },
        jni::NativeMethod {
            name: "getActiveRenderBackend".into(),
            sig: "()I".into(),
            fn_ptr: native_get_active_render_backend as *mut c_void,
        },
        jni::NativeMethod {
            name: "isRenderContextReady".into(),
            sig: "()Z".into(),
            fn_ptr: native_is_render_context_ready as *mut c_void,
        },
        jni::NativeMethod {
            name: "getRenderBackendFailure".into(),
            sig: "()I".into(),
            fn_ptr: native_get_render_backend_failure as *mut c_void,
        },
        jni::NativeMethod {
            name: "getRenderBackendSnapshot".into(),
            sig: "()J".into(),
            fn_ptr: native_get_render_backend_snapshot as *mut c_void,
        },
        jni::NativeMethod {
            name: "command".into(),
            sig: "([Ljava/lang/String;)V".into(),
            fn_ptr: native_command as *mut c_void,
        },
        jni::NativeMethod {
            name: "setOptionString".into(),
            sig: "(Ljava/lang/String;Ljava/lang/String;)I".into(),
            fn_ptr: native_set_option_string as *mut c_void,
        },
        jni::NativeMethod {
            name: "getPropertyLong".into(),
            sig: "(Ljava/lang/String;)J".into(),
            fn_ptr: native_get_property_long as *mut c_void,
        },
        jni::NativeMethod {
            name: "getPropertyDouble".into(),
            sig: "(Ljava/lang/String;)D".into(),
            fn_ptr: native_get_property_double as *mut c_void,
        },
        jni::NativeMethod {
            name: "getPropertyBoolean".into(),
            sig: "(Ljava/lang/String;)B".into(),
            fn_ptr: native_get_property_boolean as *mut c_void,
        },
        jni::NativeMethod {
            name: "getPropertyString".into(),
            sig: "(Ljava/lang/String;)Ljava/lang/String;".into(),
            fn_ptr: native_get_property_string as *mut c_void,
        },
        jni::NativeMethod {
            name: "setPropertyLong".into(),
            sig: "(Ljava/lang/String;J)V".into(),
            fn_ptr: native_set_property_long as *mut c_void,
        },
        jni::NativeMethod {
            name: "setPropertyDouble".into(),
            sig: "(Ljava/lang/String;D)V".into(),
            fn_ptr: native_set_property_double as *mut c_void,
        },
        jni::NativeMethod {
            name: "setPropertyBoolean".into(),
            sig: "(Ljava/lang/String;Z)V".into(),
            fn_ptr: native_set_property_boolean as *mut c_void,
        },
        jni::NativeMethod {
            name: "setPropertyString".into(),
            sig: "(Ljava/lang/String;Ljava/lang/String;)V".into(),
            fn_ptr: native_set_property_string as *mut c_void,
        },
        jni::NativeMethod {
            name: "observeProperty".into(),
            sig: "(Ljava/lang/String;I)V".into(),
            fn_ptr: native_observe_property as *mut c_void,
        },
        jni::NativeMethod {
            name: "unobserveProperty".into(),
            sig: "(Ljava/lang/String;)V".into(),
            fn_ptr: native_unobserve_property as *mut c_void,
        },
        jni::NativeMethod {
            name: "hdrColorSpaceSupport".into(),
            sig: "()I".into(),
            fn_ptr: native_hdr_colorspace_support as *mut c_void,
        },
        jni::NativeMethod {
            name: "isZeroCopySafe".into(),
            sig: "()Z".into(),
            fn_ptr: native_is_zero_copy_safe as *mut c_void,
        },
        jni::NativeMethod {
            name: "getGpuRenderer".into(),
            sig: "()Ljava/lang/String;".into(),
            fn_ptr: native_get_gpu_renderer as *mut c_void,
        },
        jni::NativeMethod {
            name: "nativeNextEpoch".into(),
            sig: "()J".into(),
            fn_ptr: native_next_epoch as *mut c_void,
        },
        jni::NativeMethod {
            name: "nativeCurrentEpoch".into(),
            sig: "()J".into(),
            fn_ptr: native_current_epoch as *mut c_void,
        },
        jni::NativeMethod {
            name: "extractAudioPcmToFile".into(),
            sig: "(Ljava/lang/String;Ljava/lang/String;IJJLjava/lang/String;)Z".into(),
            fn_ptr: native_extract_audio_pcm_to_file as *mut c_void,
        },
        jni::NativeMethod {
            name: "cancelAudioExtraction".into(),
            sig: "()V".into(),
            fn_ptr: native_cancel_audio_extraction as *mut c_void,
        },
        jni::NativeMethod {
            name: "openFfmpegAudioStream".into(),
            sig: "(Ljava/lang/String;IIJLjava/lang/String;)J".into(),
            fn_ptr: native_open_ffmpeg_audio_stream as *mut c_void,
        },
        jni::NativeMethod {
            name: "readFfmpegAudioStream".into(),
            sig: "(JI)[B".into(),
            fn_ptr: native_read_ffmpeg_audio_stream as *mut c_void,
        },
        jni::NativeMethod {
            name: "seekFfmpegAudioStream".into(),
            sig: "(JJ)Z".into(),
            fn_ptr: native_seek_ffmpeg_audio_stream as *mut c_void,
        },
        jni::NativeMethod {
            name: "cancelFfmpegAudioStream".into(),
            sig: "(J)V".into(),
            fn_ptr: native_cancel_ffmpeg_audio_stream as *mut c_void,
        },
        jni::NativeMethod {
            name: "closeFfmpegAudioStream".into(),
            sig: "(J)V".into(),
            fn_ptr: native_close_ffmpeg_audio_stream as *mut c_void,
        },
        jni::NativeMethod {
            name: "isMpvAudioTapAvailable".into(),
            sig: "()Z".into(),
            fn_ptr: native_is_mpv_audio_tap_available as *mut c_void,
        },
        jni::NativeMethod {
            name: "openMpvAudioTap".into(),
            sig: "(J)J".into(),
            fn_ptr: native_open_mpv_audio_tap as *mut c_void,
        },
        jni::NativeMethod {
            name: "readMpvAudioTap".into(),
            sig: "(JI)[B".into(),
            fn_ptr: native_read_mpv_audio_tap as *mut c_void,
        },
        jni::NativeMethod {
            name: "cancelMpvAudioTap".into(),
            sig: "(J)V".into(),
            fn_ptr: native_cancel_mpv_audio_tap as *mut c_void,
        },
        jni::NativeMethod {
            name: "closeMpvAudioTap".into(),
            sig: "(J)V".into(),
            fn_ptr: native_close_mpv_audio_tap as *mut c_void,
        },
        jni::NativeMethod {
            name: "getNativeLogs".into(),
            sig: "()Ljava/lang/String;".into(),
            fn_ptr: native_get_native_logs as *mut c_void,
        },
        jni::NativeMethod {
            name: "clearNativeLogs".into(),
            sig: "()V".into(),
            fn_ptr: native_clear_native_logs as *mut c_void,
        },
        jni::NativeMethod {
            name: "setNativeLogLevel".into(),
            sig: "(Ljava/lang/String;)V".into(),
            fn_ptr: native_set_native_log_level as *mut c_void,
        },
    ];
    env.register_native_methods(class, &methods)
}

#[no_mangle]
pub extern "system" fn JNI_OnLoad(vm: *mut JavaVM, _reserved: *mut c_void) -> jint {
    crate::install_panic_hook();
    catch_jni_panic(
        "JNI_OnLoad",
        jni::sys::JNI_ERR,
        std::panic::AssertUnwindSafe(|| {
            if !vm.is_null() {
                let _ = G_VM.set(crate::events::VmPtr(vm));
                if let Ok(vm_ref) = unsafe { JavaVM::from_raw(vm as *mut jni::sys::JavaVM) } {
                    if let Ok(mut env) = vm_ref.get_env() {
                        cache_class(&mut env);
                        if let Ok(class) = env.find_class(crate::events::GYRO_NATIVE_CLASS) {
                            if let Err(e) = register_gyro_natives(&mut env, &class) {
                                nlog(&format!("FATAL: JNI 动态注册失败: {e}"));
                                return jni::sys::JNI_ERR;
                            }
                            nlog("JNI_OnLoad: 成功动态注册 GyroNative 全部原生方法 (RegisterNatives)");
                        }
                    }
                }
            }
            JNI_VERSION_1_6
        }),
    )
}

jni_fn! {
    fn native_create(
        env: JNIEnv,
        _class: JClass,
        appctx: jobject
    ) {
        let mut env = env;
        cache_class(&mut env);

        let global_ctx_raw = if !appctx.is_null() {
            if G_APP_CTX.get().is_none() {
                let obj = unsafe { JObject::from_raw(appctx) };
                if let Ok(g) = env.new_global_ref(&obj) {
                    let _ = G_APP_CTX.set(g);
                }
            }
            G_APP_CTX.get().map(|g| g.as_obj().as_raw().cast::<c_void>())
        } else {
            None
        };

        let _ = with_api(|api| unsafe {
            let old = take_mpv_handle_for_teardown();
            if !old.is_null() {
                safe_terminate_engine(api, old);
            }
            reset_engine_lifecycle_state();

            let handle = (api.mpv_create)();
            if handle.is_null() { return; }
            G_EVENT_THREAD_EXIT.store(false, Ordering::Release);
            match crate::mpv::try_lock_lifecycle_for_swap() {
                Some(mut guard) => {
                    G_MPVP.store(handle, Ordering::Release);
                    HANDLE_VALID.store(true, Ordering::Release);
                    *guard = handle as usize;
                }
                None => {
                    // The previous instance is wedged: a call is stuck inside mpv and holds the
                    // read lock forever. It was already abandoned (and leaked) by teardown, so no
                    // code uses it any more — start the new instance without waiting for the lock.
                    nlog("create: 生命周期锁被卡住的旧实例占用，跳过写锁直接启用新实例");
                    G_MPVP.store(handle, Ordering::Release);
                    HANDLE_VALID.store(true, Ordering::Release);
                }
            }

            if let Some(crate::events::VmPtr(vm_ptr)) = G_VM.get() {
                type JniSetter = unsafe extern "C" fn(*mut c_void, *mut c_void) -> c_int;
                let set_vm = resolve_avcodec_symbol("av_jni_set_java_vm");
                if !set_vm.is_null() {
                    let f: JniSetter = std::mem::transmute(set_vm);
                    f(vm_ptr.cast::<c_void>(), std::ptr::null_mut());
                    nlog("JNI: av_jni_set_java_vm 注入成功");
                }
                let set_ctx = resolve_avcodec_symbol("av_jni_set_android_app_ctx");
                if !set_ctx.is_null() {
                    if let Some(ctx_ptr) = global_ctx_raw {
                        let f: JniSetter = std::mem::transmute(set_ctx);
                        let res = f(ctx_ptr, std::ptr::null_mut());
                        nlog(&format!("JNI: av_jni_set_android_app_ctx 注入全局引用完成 res={res}"));
                    }
                }
            }
        });
    }
}

jni_fn! {
    fn native_init(
        env: JNIEnv,
        _class: JClass
    ) {
        let mut env = env;
        cache_class(&mut env);
        ensure_render_thread();
        let _ = with_api(|api| unsafe {
            let (_guard, handle) = match mpv_handle_guarded() {
                Ok(h) => h,
                Err(_) => return,
            };
            // 调试开关：优先应用内设置的日志级别，其次 `adb shell setprop debug.gyro.mpv_log_level v`。
            // 只抬 request 级别不够：msg-level 不放开，verbose 消息在进 log 回调前就被丢掉。
            // 非 Android 目标（host 单元测试）没有 __system_property_get，保持默认级别。
            let log_level = resolve_effective_log_level();
            if log_level != "info" {
                if let Ok(modules) =
                    CString::new(format!("libplacebo=v,vo=v,gpu-next=v,all={log_level}"))
                {
                    (api.mpv_set_option_string)(handle, c"msg-level".as_ptr(), modules.as_ptr());
                }
            }
            let rc = (api.mpv_initialize)(handle);
            if rc < 0 {
                nlog(&format!("init: mpv_initialize 失败 rc={rc}"));
                return;
            }
            let log_level = CString::new(log_level).unwrap_or_default();
            (api.mpv_request_log_messages)(handle, log_level.as_ptr());
            for counter in FrameCounter::ALL {
                if let Ok(name) = CString::new(counter.property()) {
                    (api.mpv_observe_property)(handle, 0, name.as_ptr(), MPV_FORMAT_INT64);
                }
            }
            nlog("init: 已订阅 mpv 帧丢失计数");
            G_EVENT_THREAD_EXIT.store(false, Ordering::Release);
            if let Ok(jh) = std::thread::Builder::new()
                .name("gyro-event".into())
                .spawn(event_thread)
            {
                if let Ok(mut lock) = EVENT_THREAD.lock() {
                    *lock = Some(jh);
                }
            }
            nlog("init: mpv 初始化完成并已拉起事件泵");

            if let Some(sender) = render_sender() {
                let _ = sender.send(RenderCommand::NotifyFrame);
            }
        });
    }
}

jni_fn! {
    fn native_destroy(
        _env: JNIEnv,
        _class: JClass
    ) {
        let _ = with_api(|api| unsafe {
            let handle = take_mpv_handle_for_teardown();
            if !handle.is_null() {
                safe_terminate_engine(api, handle);
            }
        });
        // Always retire the work lane, including when the instance was abandoned because it could
        // not be terminated: a worker still stuck inside that instance must not be reused.
        crate::work::stop();

        if let Some(sender) = render_sender() {
            let _ = sender.send(RenderCommand::Shutdown);
        }
        clear_render_thread();
        clear_observed_property_ids();
        reset_engine_lifecycle_state();
    }
}

jni_fn! {
    fn native_attach_surface(
        _env: JNIEnv,
        _class: JClass,
        _surface: jobject
    ) {
        #[cfg(target_os = "android")]
        unsafe {
            if _surface.is_null() { return; }
            let env = _env;
            let raw_env = env.get_native_interface();
            let win = ANativeWindow_fromSurface(raw_env, _surface);
            if win.is_null() {
                nlog("attachSurface: ANativeWindow_fromSurface 返回 null");
                return;
            }
            ANativeWindow_acquire(win);
            window_ref(2, "attachSurface handoff (fromSurface + acquire)");

            ensure_render_thread();
            match render_sender() {
                Some(sender) => {
                    if sender.send(RenderCommand::AttachSurface(NativeWindowPtr(win))).is_err() {
                        nlog("attachSurface: 渲染线程已退出，归还窗口引用");
                        window_ref(-2, "attachSurface(send failed) release handoff");
                        ANativeWindow_release(win);
                        ANativeWindow_release(win);
                    }
                }
                None => {
                    nlog("attachSurface: 渲染线程不存在，归还窗口引用");
                    window_ref(-2, "attachSurface(no render thread) release handoff");
                    ANativeWindow_release(win);
                    ANativeWindow_release(win);
                }
            }
        }
    }
}

jni_fn! {
    fn native_detach_surface(
        _env: JNIEnv,
        _class: JClass
    ) {
        crate::render::detach_surface_sync();
    }
}

jni_fn! {
    fn native_redraw(
        _env: JNIEnv,
        _class: JClass
    ) {
        crate::render::request_redraw();
    }
}

jni_fn! {
    /// Recreates the EGL window surface on the current window.
    ///
    /// Called after the view changed the window's buffer format (8-bit <-> 10-bit) so the surface is
    /// rebuilt with the HDR colourspace matching it. No-op when nothing is attached.
    fn native_rebuild_surface(
        _env: JNIEnv,
        _class: JClass
    ) {
        if let Some(sender) = render_sender() {
            let _ = sender.send(RenderCommand::RebuildSurface);
        }
    }
}

jni_fn! {
    fn native_set_content_transform(
        env: JNIEnv,
        _class: JClass,
        matrix_array: jfloatArray,
        is_identity: jboolean
    ) {
        let is_identity = is_identity != 0;
        let mut mat = [0.0f32; 16];
        if !is_identity && !matrix_array.is_null() {
            let env_raw = env.get_native_interface();
            unsafe {
                if let Some(get_float_region) = (**env_raw).GetFloatArrayRegion {
                    get_float_region(
                        env_raw,
                        matrix_array,
                        0,
                        16,
                        mat.as_mut_ptr(),
                    );
                }
            }
        }
        crate::render::transform::set_content_transform(mat, is_identity);
        let now_ms = crate::monotonic_ms() as u64;
        if crate::render::should_redraw_for_transform_update(
            now_ms,
            &crate::render::G_SESSION,
            crate::render::G_FRAME_GATE.is_pending(),
        ) {
            crate::render::request_redraw();
        }
    }
}

jni_fn! {
    fn native_set_render_backend(
        _env: JNIEnv,
        _class: JClass,
        backend: jint
    ) {
        let target = if backend == crate::render::MPV_RENDERER_GPU_NEXT as jint {
            crate::render::MPV_RENDERER_GPU_NEXT
        } else {
            crate::render::MPV_RENDERER_GPU
        };
        // 后端是创建参数：这里只记录配置，真正的应用发生在 attach 创建 render context 时。
        crate::render::set_desired_mpv_renderer(target);
        // 期望值变了就请求一次收敛：ctx 缺失时补建（显式后端创建失败后切档位的恢复路径），
        // 已有 ctx 时不动，等下一次 attach 生效。
        crate::render::thread::request_reconcile_render_context();
    }
}

jni_fn! {
    fn native_get_active_render_backend(
        _env: JNIEnv,
        _class: JClass
    ) -> jint, default = 0; {
        crate::render::active_mpv_renderer() as jint
    }
}

jni_fn! {
    fn native_is_render_context_ready(
        _env: JNIEnv,
        _class: JClass
    ) -> jboolean, default = 0; {
        // loadfile 的前置条件：mpv 的 render API 要求 vo 初始化时 context 已存在。
        crate::render::is_render_context_ready() as jboolean
    }
}

jni_fn! {
    /// 最近一次为期望后端创建 render context 的 mpv 错误码；0 表示没有失败。
    fn native_get_render_backend_failure(
        _env: JNIEnv,
        _class: JClass
    ) -> jint, default = 0; {
        crate::render::last_renderer_error() as jint
    }
}

jni_fn! {
    /// 一次读回全部渲染后端状态，打包进一个 `jlong`，避免调用方连读五次时读到半新半旧的值：
    ///
    /// ```text
    /// bits  0..8    desired
    /// bits  8..16   active
    /// bits 16..24   attempted
    /// bit  24       reserved (0)
    /// bit  25       context_ready
    /// bits 32..64   error（i32 按位保留符号）
    /// ```
    fn native_get_render_backend_snapshot(
        _env: JNIEnv,
        _class: JClass
    ) -> jlong, default = 0; {
        let snapshot = crate::render::render_backend_snapshot();
        (snapshot.desired as jlong)
            | ((snapshot.active as jlong) << 8)
            | ((snapshot.attempted as jlong) << 16)
            | ((u8::from(snapshot.context_ready) as jlong) << 25)
            | (((snapshot.error as u32) as jlong) << 32)
    }
}

jni_fn! {
    fn native_command(
        env: JNIEnv,
        _class: JClass,
        args: JObjectArray
    ) {
        let mut env = env;
        let _ = with_api(|api| unsafe {
            let count = env.get_array_length(&args).unwrap_or(0);
            if count <= 0 {
                return;
            }

            let (_guard, handle) = match mpv_handle_guarded() {
                Ok(h) => h,
                Err(_) => return,
            };

            const STACK_MAX: usize = 8;
            if (count as usize) <= STACK_MAX {
                // 栈快速路径：针对绝大多数 mpv 控制命令（参数 <= 8）实现零堆内存申请
                let mut c_args_buf: [Option<CString>; STACK_MAX] = Default::default();
                let mut ptrs_buf: [*mut c_char; STACK_MAX + 1] = [std::ptr::null_mut(); STACK_MAX + 1];

                for i in 0..count {
                    let item = match env.get_object_array_element(&args, i) {
                        Ok(o) => JString::from(o),
                        Err(_) => return,
                    };
                    let s: String = match env.get_string(&item) {
                        Ok(s) => s.to_string_lossy().into_owned(),
                        Err(_) => return,
                    };
                    let _ = env.delete_local_ref(item);

                    match CString::new(s) {
                        Ok(c) => {
                            ptrs_buf[i as usize] = c.as_ptr() as *mut c_char;
                            c_args_buf[i as usize] = Some(c);
                        }
                        Err(e) => {
                            log_error!("native_command: 参数 [{i}] 含有空字节导致 CString 构造失败: {e}");
                            return;
                        }
                    }
                }

                let rc = (api.mpv_command)(handle, ptrs_buf.as_mut_ptr());
                if rc < 0 {
                    nlog(&format!("mpv_command 失败: rc={rc}"));
                }
            } else {
                // 兜底路径：超长参数回退到动态 Vec 分配
                let mut c_args: Vec<CString> = Vec::with_capacity(count as usize);
                for i in 0..count {
                    let item = match env.get_object_array_element(&args, i) {
                        Ok(o) => JString::from(o),
                        Err(_) => return,
                    };
                    let s: String = match env.get_string(&item) {
                        Ok(s) => s.to_string_lossy().into_owned(),
                        Err(_) => return,
                    };
                    let _ = env.delete_local_ref(item);

                    match CString::new(s) {
                        Ok(c) => {
                            c_args.push(c);
                        }
                        Err(e) => {
                            log_error!("native_command (long): 参数 [{i}] 含有空字节导致 CString 构造失败: {e}");
                            return;
                        }
                    }
                }
                let mut ptrs: Vec<*mut c_char> = c_args.iter().map(|s| s.as_ptr() as *mut c_char).collect();
                ptrs.push(std::ptr::null_mut());
                let rc = (api.mpv_command)(handle, ptrs.as_mut_ptr());
                if rc < 0 {
                    nlog(&format!("mpv_command (long) 失败: rc={rc}"));
                }
            }
        });
    }
}

jni_fn! {
    fn native_set_option_string(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        value: JString
    ) -> jint, default = -1; {
        let mut env = env;
        let result = (|| -> Result<i32, String> {
            let n = jstr_to_cstring(&mut env, &name)?;
            let v = jstr_to_cstring(&mut env, &value)?;
            let n_str = n.to_str().unwrap_or("");
            let v_str = v.to_str().unwrap_or("");
            if n_str == "hdr-output" {
                crate::render::set_output_colorspace(parse_output_colorspace(v_str));
                return Ok(0);
            }
            if n_str == "hdr-capable" {
                // Not an mpv option: decides whether the EGL config may be 10-bit, which has to be
                // known before the render surface (and therefore before any file) exists.
                let capable = v_str == "yes" || v_str == "auto" || v_str == "true" || v_str == "1";
                crate::render::set_hdr_capable(capable);
                return Ok(0);
            }
            with_api(|api| unsafe {
                let (_guard, handle) = mpv_handle_guarded()?;
                Ok((api.mpv_set_option_string)(handle, n.as_ptr(), v.as_ptr()))
            })?
        })();
        result.unwrap_or(-1)
    }
}

#[inline]
fn with_mpv_property<R: Copy>(
    env: &mut JNIEnv,
    name: &JString,
    default: R,
    op: impl FnOnce(&crate::mpv::MpvApi, *mut c_void, &CStr) -> Result<R, String>,
) -> R {
    let res = with_property_cstr(env, name, |n| {
        with_api(|api| unsafe {
            let (_guard, handle) = mpv_handle_guarded()?;
            op(api, handle, n)
        })?
    });
    res.unwrap_or(default)
}

jni_fn! {
    fn native_get_property_long(
        env: JNIEnv,
        _class: JClass,
        name: JString
    ) -> jlong, default = i64::MIN; {
        let mut env = env;
        with_mpv_property(&mut env, &name, i64::MIN, |api, handle, n| unsafe {
            let mut out: i64 = i64::MIN;
            let rc = (api.mpv_get_property)(handle, n.as_ptr(), MPV_FORMAT_INT64, std::ptr::from_mut(&mut out).cast::<c_void>());
            if rc == MPV_ERROR_SUCCESS { Ok(out) } else { Err("get failed".into()) }
        })
    }
}

jni_fn! {
    fn native_get_property_double(
        env: JNIEnv,
        _class: JClass,
        name: JString
    ) -> jdouble, default = f64::NAN; {
        let mut env = env;
        with_mpv_property(&mut env, &name, f64::NAN, |api, handle, n| unsafe {
            let mut out: f64 = f64::NAN;
            let rc = (api.mpv_get_property)(handle, n.as_ptr(), MPV_FORMAT_DOUBLE, std::ptr::from_mut(&mut out).cast::<c_void>());
            if rc == MPV_ERROR_SUCCESS { Ok(out) } else { Err("get failed".into()) }
        })
    }
}

jni_fn! {
    fn native_get_property_boolean(
        env: JNIEnv,
        _class: JClass,
        name: JString
    ) -> jboolean, default = 2u8; {
        let mut env = env;
        with_mpv_property(&mut env, &name, 2u8, |api, handle, n| unsafe {
            let mut out: c_int = 0;
            let rc = (api.mpv_get_property)(handle, n.as_ptr(), MPV_FORMAT_FLAG, std::ptr::from_mut(&mut out).cast::<c_void>());
            if rc == MPV_ERROR_SUCCESS { Ok((out != 0) as u8) } else { Err("get failed".into()) }
        })
    }
}

jni_fn! {
    fn native_get_property_string(
        env: JNIEnv,
        _class: JClass,
        name: JString
    ) -> jobject, default = std::ptr::null_mut(); {
        let mut env = env;
        let result = (|| -> Result<jobject, String> {
            let s: String = with_property_cstr(&mut env, &name, |n| {
                with_api(|api| -> Result<String, String> {
                    unsafe {
                        let (_guard, handle) = mpv_handle_guarded()?;
                        let mut out: *mut c_char = std::ptr::null_mut();
                        let rc = (api.mpv_get_property)(handle, n.as_ptr(), MPV_FORMAT_STRING, std::ptr::from_mut(&mut out).cast::<c_void>());
                        if rc != MPV_ERROR_SUCCESS || out.is_null() { return Err("get failed".into()); }
                        let s = CStr::from_ptr(out).to_string_lossy().into_owned();
                        (api.mpv_free)(out as *mut c_void);
                        Ok(s)
                    }
                })?
            })?;
            let j = env.new_string(s).map_err(|_| "new_string failed")?;
            Ok(j.into_raw())
        })();
        result.unwrap_or(std::ptr::null_mut())
    }
}

jni_fn! {
    fn native_set_property_long(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        value: jlong
    ) {
        let mut env = env;
        with_mpv_property(&mut env, &name, (), |api, handle, n| unsafe {
            let mut v: i64 = value;
            (api.mpv_set_property)(handle, n.as_ptr(), MPV_FORMAT_INT64, std::ptr::from_mut(&mut v).cast::<c_void>());
            Ok(())
        });
    }
}

jni_fn! {
    fn native_set_property_double(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        value: jdouble
    ) {
        let mut env = env;
        with_mpv_property(&mut env, &name, (), |api, handle, n| unsafe {
            let mut v: f64 = value;
            (api.mpv_set_property)(handle, n.as_ptr(), MPV_FORMAT_DOUBLE, std::ptr::from_mut(&mut v).cast::<c_void>());
            Ok(())
        });
    }
}

jni_fn! {
    fn native_set_property_boolean(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        value: jboolean
    ) {
        let mut env = env;
        with_mpv_property(&mut env, &name, (), |api, handle, n| unsafe {
            let mut v: c_int = (value != 0) as c_int;
            (api.mpv_set_property)(handle, n.as_ptr(), MPV_FORMAT_FLAG, std::ptr::from_mut(&mut v).cast::<c_void>());
            Ok(())
        });
    }
}

jni_fn! {
    fn native_set_property_string(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        value: JString
    ) {
        let mut env = env;
        let _ = (|| -> Result<(), String> {
            let n_str_res = (|| -> Result<String, String> {
                let n = jstr_to_cstring(&mut env, &name)?;
                Ok(n.to_str().unwrap_or("").to_string())
            })();
            let v = jstr_to_cstring(&mut env, &value)?;
            if let Ok(ref n_str) = n_str_res {
                if n_str == "hdr-output" {
                    let v_str = v.to_str().unwrap_or("");
                    crate::render::set_output_colorspace(parse_output_colorspace(v_str));
                }
            }
            with_property_cstr(&mut env, &name, |n| {
                with_api(|api| unsafe {
                    let (_guard, handle) = mpv_handle_guarded()?;
                    let mut value_ptr: *const c_char = v.as_ptr();
                    (api.mpv_set_property)(handle, n.as_ptr(), MPV_FORMAT_STRING, std::ptr::from_mut(&mut value_ptr).cast::<c_void>());
                    Ok(())
                })?
            })
        })();
    }
}

type ObservedPropertyMap = (u64, HashMap<String, (u64, jint)>);

static OBSERVED_PROPERTY_IDS: OnceLock<Mutex<ObservedPropertyMap>> = OnceLock::new();

fn observed_property_ids() -> &'static Mutex<ObservedPropertyMap> {
    OBSERVED_PROPERTY_IDS.get_or_init(|| Mutex::new((1, HashMap::new())))
}

fn clear_observed_property_ids() {
    if let Ok(mut state) = observed_property_ids().lock() {
        state.0 = 1;
        state.1.clear();
    }
}

jni_fn! {
    fn native_observe_property(
        env: JNIEnv,
        _class: JClass,
        name: JString,
        format: jint
    ) {
        let mut env = env;
        let Ok(prop_name): Result<String, _> = env.get_string(&name).map(Into::into) else {
            return;
        };
        if prop_name.is_empty() {
            return;
        }
        let Ok(cname) = CString::new(prop_name.as_str()) else {
            return;
        };
        let (obs_id, prev_id_to_remove) = match observed_property_ids().lock() {
            Ok(mut state) => {
                if let Some(&(existing_id, existing_format)) = state.1.get(&prop_name) {
                    if existing_format == format {
                        return;
                    }
                    let id = state.0;
                    state.0 = state.0.saturating_add(1).max(1);
                    state.1.insert(prop_name, (id, format));
                    (id, Some(existing_id))
                } else {
                    let id = state.0;
                    state.0 = state.0.saturating_add(1).max(1);
                    state.1.insert(prop_name, (id, format));
                    (id, None)
                }
            }
            Err(_) => return,
        };
        let _ = with_api(|api| unsafe {
            let (_guard, handle) = mpv_handle_guarded()?;
            if let Some(old_id) = prev_id_to_remove {
                (api.mpv_unobserve_property)(handle, old_id);
            }
            (api.mpv_observe_property)(handle, obs_id, cname.as_ptr(), format);
            Ok::<(), String>(())
        });
    }
}

jni_fn! {
    fn native_unobserve_property(
        env: JNIEnv,
        _class: JClass,
        name: JString
    ) {
        let mut env = env;
        let Ok(prop_name): Result<String, _> = env.get_string(&name).map(Into::into) else {
            return;
        };
        let removed_id = observed_property_ids()
            .lock()
            .ok()
            .and_then(|mut state| state.1.remove(&prop_name))
            .map(|(id, _)| id);
        if let Some(id) = removed_id {
            let _ = with_api(|api| unsafe {
                let (_guard, handle) = mpv_handle_guarded()?;
                (api.mpv_unobserve_property)(handle, id);
                Ok::<(), String>(())
            });
        }
    }
}

jni_fn! {
    fn native_is_zero_copy_safe(
        _env: JNIEnv,
        _class: JClass
    ) -> jboolean, default = 0; {
        G_ZERO_COPY_SAFE.load(Ordering::Acquire) as jboolean
    }
}

jni_fn! {
    /// EGL 能创建哪些 BT.2020 window surface：`-1` 未探测，否则 bit0 = PQ、bit1 = HLG。
    fn native_hdr_colorspace_support(
        _env: JNIEnv,
        _class: JClass
    ) -> jint, default = -1; {
        crate::render::hdr_colorspace_support_mask()
    }
}

jni_fn! {
    fn native_get_gpu_renderer(
        env: JNIEnv,
        _class: JClass
    ) -> jobject, default = std::ptr::null_mut(); {
        let renderer = G_GPU_RENDERER.get().map(|s| s.as_str()).unwrap_or("unknown");
        match env.new_string(renderer) {
            Ok(j) => j.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }
}

jni_fn! {
    fn native_next_epoch(
        _env: JNIEnv,
        _class: JClass
    ) -> jlong, default = 0; {
        crate::events::next_epoch() as jlong
    }
}

jni_fn! {
    fn native_current_epoch(
        _env: JNIEnv,
        _class: JClass
    ) -> jlong, default = 0; {
        crate::events::current_epoch() as jlong
    }
}

jni_fn! {
    fn native_capture_frame_into_bitmap(
        env: JNIEnv,
        _class: JClass,
        bitmap: JObject,
        include_subtitles: jboolean
    ) -> jboolean, default = 0; {
        #[cfg(target_os = "android")]
        {
            if bitmap.is_null() {
                return 0;
            }
            let raw_env = env.get_raw();
            let raw_bitmap = bitmap.as_raw();
            let mut info = AndroidBitmapInfo::default();
            let info_rc = unsafe { AndroidBitmap_getInfo(raw_env, raw_bitmap, &mut info) };
            if info_rc != ANDROID_BITMAP_RESULT_SUCCESS
                || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888
                || info.width == 0
                || info.height == 0
                || info.width > i32::MAX as u32
                || info.height > i32::MAX as u32
            {
                return 0;
            }
            let row_bytes = (info.width as usize).saturating_mul(4);
            let dst_stride = info.stride as usize;
            if dst_stride < row_bytes {
                return 0;
            }
            let Some((w, h, rgba)) = crate::render::capture_frame_sync(
                info.width as i32,
                info.height as i32,
                include_subtitles != 0,
            ) else {
                return 0;
            };
            let expected_bytes = match row_bytes.checked_mul(info.height as usize) {
                Some(n) => n,
                None => return 0,
            };
            if w != info.width as i32 || h != info.height as i32 || rgba.len() != expected_bytes {
                return 0;
            }
            let mut pixels_ptr: *mut c_void = std::ptr::null_mut();
            let lock_rc = unsafe { AndroidBitmap_lockPixels(raw_env, raw_bitmap, &mut pixels_ptr) };
            if lock_rc != ANDROID_BITMAP_RESULT_SUCCESS || pixels_ptr.is_null() {
                return 0;
            }
            unsafe {
                let dst_base = pixels_ptr as *mut u8;
                if dst_stride == row_bytes {
                    std::ptr::copy_nonoverlapping(rgba.as_ptr(), dst_base, rgba.len());
                } else {
                    for y in 0..(info.height as usize) {
                        std::ptr::copy_nonoverlapping(
                            rgba.as_ptr().add(y * row_bytes),
                            dst_base.add(y * dst_stride),
                            row_bytes,
                        );
                    }
                }
                let _ = AndroidBitmap_unlockPixels(raw_env, raw_bitmap);
            }
            1
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (env, bitmap, include_subtitles);
            0
        }
    }
}

jni_fn! {
    fn native_extract_audio_pcm_to_file(
        env: JNIEnv,
        _class: JClass,
        uri: JString,
        output_path: JString,
        audio_track_index: jint,
        from_ms: jlong,
        max_duration_ms: jlong,
        http_headers: JString
    ) -> jboolean, default = 0; {
        let mut env = env;
        let uri_str = match jstr_to_cstring(&mut env, &uri) {
            Ok(c) => c.to_string_lossy().into_owned(),
            Err(_) => return 0,
        };
        let path_str = match jstr_to_cstring(&mut env, &output_path) {
            Ok(c) => c.to_string_lossy().into_owned(),
            Err(_) => return 0,
        };
        let headers_str = if http_headers.is_null() {
            None
        } else {
            jstr_to_cstring(&mut env, &http_headers)
                .ok()
                .map(|c| c.to_string_lossy().into_owned())
        };
        match crate::audio_extract::extract_pcm_to_file(
            &uri_str,
            &path_str,
            audio_track_index,
            from_ms,
            max_duration_ms,
            headers_str.as_deref(),
        ) {
            Ok(()) => 1,
            Err(err) => {
                nlog(&format!("audio_extract: {err}"));
                0
            }
        }
    }
}

jni_fn! {
    fn native_cancel_audio_extraction(
        _env: JNIEnv,
        _class: JClass
    ) {
        crate::audio_extract::cancel_audio_extraction();
    }
}

jni_fn! {
    fn native_open_ffmpeg_audio_stream(
        env: JNIEnv,
        _class: JClass,
        uri: JString,
        fd: jint,
        audio_track_index: jint,
        start_ms: jlong,
        http_headers: JString
    ) -> jlong, default = 0; {
        let mut env = env;
        let uri_str = match jstr_to_cstring(&mut env, &uri) {
            Ok(c) => c.to_string_lossy().into_owned(),
            Err(_) => return 0,
        };
        let headers_str = if http_headers.is_null() {
            None
        } else {
            jstr_to_cstring(&mut env, &http_headers)
                .ok()
                .map(|c| c.to_string_lossy().into_owned())
        };
        match crate::ffmpeg_audio::open_stream(
            &uri_str,
            fd,
            audio_track_index,
            start_ms,
            headers_str.as_deref(),
        ) {
            Ok(handle) => handle,
            Err(err) => {
                nlog(&format!("ffmpeg_audio open: {err}"));
                0
            }
        }
    }
}

jni_fn! {
    fn native_read_ffmpeg_audio_stream(
        env: JNIEnv,
        _class: JClass,
        handle: jlong,
        max_samples: jint
    ) -> jni::sys::jbyteArray, default = std::ptr::null_mut(); {
        match crate::ffmpeg_audio::read_stream(handle, max_samples) {
            Ok(crate::ffmpeg_audio::ReadChunk::Samples {
                pcm_le,
                start_ms,
                end_ms,
            }) => {
                let mut framed = Vec::with_capacity(16 + pcm_le.len());
                framed.extend_from_slice(&start_ms.to_le_bytes());
                framed.extend_from_slice(&end_ms.to_le_bytes());
                framed.extend_from_slice(&pcm_le);
                match env.byte_array_from_slice(&framed) {
                    Ok(arr) => arr.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Ok(crate::ffmpeg_audio::ReadChunk::Eof) => {
                match env.new_byte_array(0) {
                    Ok(arr) => arr.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Err(err) => {
                nlog(&format!("ffmpeg_audio read: {err}"));
                std::ptr::null_mut()
            }
        }
    }
}

jni_fn! {
    fn native_seek_ffmpeg_audio_stream(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong,
        position_ms: jlong
    ) -> jboolean, default = 0; {
        match crate::ffmpeg_audio::seek_stream(handle, position_ms) {
            Ok(()) => 1,
            Err(err) => {
                nlog(&format!("ffmpeg_audio seek: {err}"));
                0
            }
        }
    }
}

jni_fn! {
    fn native_cancel_ffmpeg_audio_stream(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong
    ) {
        crate::ffmpeg_audio::cancel_stream(handle);
    }
}

jni_fn! {
    fn native_close_ffmpeg_audio_stream(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong
    ) {
        crate::ffmpeg_audio::close_stream(handle);
    }
}

jni_fn! {
    fn native_is_mpv_audio_tap_available(
        _env: JNIEnv,
        _class: JClass
    ) -> jboolean, default = 0; {
        if crate::audio_tap::is_available() { 1 } else { 0 }
    }
}

jni_fn! {
    fn native_open_mpv_audio_tap(
        _env: JNIEnv,
        _class: JClass,
        start_ms: jlong
    ) -> jlong, default = 0; {
        match crate::audio_tap::open_tap(start_ms) {
            Ok(handle) => handle,
            Err(err) => {
                nlog(&format!("audio_tap open: {err}"));
                0
            }
        }
    }
}

jni_fn! {
    fn native_read_mpv_audio_tap(
        env: JNIEnv,
        _class: JClass,
        handle: jlong,
        max_samples: jint
    ) -> jni::sys::jbyteArray, default = std::ptr::null_mut(); {
        match crate::audio_tap::read_tap(handle, max_samples) {
            Ok(crate::ffmpeg_audio::ReadChunk::Samples {
                pcm_le,
                start_ms,
                end_ms,
            }) => {
                let mut framed = Vec::with_capacity(16 + pcm_le.len());
                framed.extend_from_slice(&start_ms.to_le_bytes());
                framed.extend_from_slice(&end_ms.to_le_bytes());
                framed.extend_from_slice(&pcm_le);
                match env.byte_array_from_slice(&framed) {
                    Ok(arr) => arr.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Ok(crate::ffmpeg_audio::ReadChunk::Eof) => {
                match env.new_byte_array(0) {
                    Ok(arr) => arr.into_raw(),
                    Err(_) => std::ptr::null_mut(),
                }
            }
            Err(err) => {
                nlog(&format!("audio_tap read: {err}"));
                std::ptr::null_mut()
            }
        }
    }
}

jni_fn! {
    fn native_cancel_mpv_audio_tap(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong
    ) {
        crate::audio_tap::cancel_tap(handle);
    }
}

jni_fn! {
    fn native_close_mpv_audio_tap(
        _env: JNIEnv,
        _class: JClass,
        handle: jlong
    ) {
        crate::audio_tap::close_tap(handle);
    }
}

static G_DESIRED_LOG_LEVEL: OnceLock<Mutex<Option<String>>> = OnceLock::new();

fn desired_log_level_lock() -> &'static Mutex<Option<String>> {
    G_DESIRED_LOG_LEVEL.get_or_init(|| Mutex::new(None))
}

fn sanitize_mpv_log_level(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "error" => "error",
        "warn" => "warn",
        "info" => "info",
        "v" | "verbose" => "v",
        "debug" => "debug",
        _ => "info",
    }
}

fn resolve_effective_log_level() -> String {
    if let Ok(guard) = desired_log_level_lock().lock() {
        if let Some(level) = guard.as_ref() {
            return level.clone();
        }
    }
    #[cfg(target_os = "android")]
    {
        extern "C" {
            fn __system_property_get(name: *const c_char, value: *mut c_char) -> c_int;
        }
        let mut buf = [0 as c_char; 92];
        let len = unsafe {
            __system_property_get(c"debug.gyro.mpv_log_level".as_ptr(), buf.as_mut_ptr())
        };
        if len > 0 {
            let value = unsafe { CStr::from_ptr(buf.as_ptr()) }
                .to_string_lossy()
                .trim()
                .to_string();
            if !value.is_empty() {
                return value;
            }
        }
    }
    String::from("info")
}

jni_fn! {
    fn native_get_native_logs(
        env: JNIEnv,
        _class: JClass
    ) -> jobject, default = std::ptr::null_mut(); {
        let text = crate::log_buffer::snapshot();
        match env.new_string(text) {
            Ok(j) => j.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    }
}

jni_fn! {
    fn native_clear_native_logs(
        _env: JNIEnv,
        _class: JClass
    ) {
        crate::log_buffer::clear();
    }
}

jni_fn! {
    fn native_set_native_log_level(
        env: JNIEnv,
        _class: JClass,
        level: JString
    ) {
        let mut env = env;
        let raw: String = match env.get_string(&level) {
            Ok(s) => s.into(),
            Err(_) => return,
        };
        let sanitized = sanitize_mpv_log_level(&raw);
        if let Ok(mut guard) = desired_log_level_lock().lock() {
            *guard = Some(sanitized.to_string());
        }
        let _ = with_api(|api| {
            let (_guard, handle) = match unsafe { mpv_handle_guarded() } {
                Ok(pair) => pair,
                Err(_) => return,
            };
            let msg_level = if sanitized == "info" {
                String::from("all=info")
            } else {
                format!("libplacebo=v,vo=v,gpu-next=v,all={sanitized}")
            };
            if let Ok(c_msg_level) = CString::new(msg_level) {
                let mut ptr = c_msg_level.as_ptr() as *mut c_char;
                unsafe {
                    (api.mpv_set_property)(
                        handle,
                        c"msg-level".as_ptr(),
                        MPV_FORMAT_STRING,
                        std::ptr::from_mut(&mut ptr).cast::<c_void>(),
                    );
                }
            }
            if let Ok(c_level) = CString::new(sanitized) {
                unsafe {
                    (api.mpv_request_log_messages)(handle, c_level.as_ptr());
                }
            }
        });
    }
}
