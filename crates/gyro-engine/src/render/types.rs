//! EGL / NDK low-level types, constants and FFI extern declarations

#![cfg_attr(not(target_os = "android"), allow(dead_code, unused_imports))]

use std::ffi::{c_char, c_void};

pub type EGLDisplay = *mut c_void;
pub type EGLConfig = *mut c_void;
pub type EGLContext = *mut c_void;
pub type EGLSurface = *mut c_void;
pub type EGLint = i32;
pub type ANativeWindow = c_void;

#[derive(Clone, Copy)]
pub struct NativeWindowPtr(pub *mut ANativeWindow);
unsafe impl Send for NativeWindowPtr {}
unsafe impl Sync for NativeWindowPtr {}

pub const EGL_NO_DISPLAY: EGLDisplay = std::ptr::null_mut();
pub const EGL_NO_CONTEXT: EGLContext = std::ptr::null_mut();
pub const EGL_NO_SURFACE: EGLSurface = std::ptr::null_mut();
pub const EGL_DEFAULT_DISPLAY: *mut c_void = std::ptr::null_mut();

pub const EGL_TRUE: EGLint = 1;
pub const EGL_WIDTH: EGLint = 0x3057;
pub const EGL_HEIGHT: EGLint = 0x3056;
pub const EGL_RENDERABLE_TYPE: EGLint = 0x3040;
pub const EGL_OPENGL_ES2_BIT: EGLint = 0x00000004;
pub const EGL_OPENGL_ES3_BIT: EGLint = 0x00000040;
pub const EGL_SURFACE_TYPE: EGLint = 0x3033;
pub const EGL_WINDOW_BIT: EGLint = 0x0004;
pub const EGL_PBUFFER_BIT: EGLint = 0x0001;
pub const EGL_RED_SIZE: EGLint = 0x3024;
pub const EGL_GREEN_SIZE: EGLint = 0x3023;
pub const EGL_BLUE_SIZE: EGLint = 0x3022;
pub const EGL_ALPHA_SIZE: EGLint = 0x3021;
pub const EGL_DEPTH_SIZE: EGLint = 0x3025;
pub const EGL_STENCIL_SIZE: EGLint = 0x3026;
pub const EGL_NONE: EGLint = 0x3038;
pub const EGL_CONTEXT_CLIENT_VERSION: EGLint = 0x3098;
pub const EGL_NATIVE_VISUAL_ID: EGLint = 0x302E;
pub const EGL_EXTENSIONS: EGLint = 0x3055;
pub const EGL_CONFIG_CAVEAT: EGLint = 0x3027;
pub const EGL_CONFIG_ID: EGLint = 0x3028;
pub const EGL_CONTEXT_LOST: EGLint = 0x300E;
pub const EGL_SLOW_CONFIG: EGLint = 0x3050;
pub const EGL_NON_CONFORMANT_CONFIG: EGLint = 0x3051;

/// 10-bit buffer format of `ANativeWindow`, used to tell whether the window supports deep-color output.
pub const WINDOW_FORMAT_RGBA_FP16: i32 = 0x16;
pub const WINDOW_FORMAT_RGBA_1010102: i32 = 0x2B;

pub const GL_VENDOR: u32 = 0x1F00;
pub const GL_RENDERER: u32 = 0x1F01;
pub const GL_VERSION: u32 = 0x1F02;
pub const GL_EXTENSIONS: u32 = 0x1F03;

pub const GL_TEXTURE_2D: u32 = 0x0DE1;
pub const GL_TEXTURE0: u32 = 0x84C0;
pub const GL_TEXTURE1: u32 = 0x84C1;
pub const GL_CULL_FACE: u32 = 0x0B44;
pub const GL_DEPTH_TEST: u32 = 0x0B71;
pub const GL_BLEND: u32 = 0x0BE2;
pub const GL_SCISSOR_TEST: u32 = 0x0C11;
pub const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
pub const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
pub const GL_TEXTURE_WRAP_S: u32 = 0x2802;
pub const GL_TEXTURE_WRAP_T: u32 = 0x2803;
pub const GL_LINEAR: i32 = 0x2601;
pub const GL_CLAMP_TO_EDGE: i32 = 0x812F;
pub const GL_RGBA: u32 = 0x1908;
pub const GL_UNSIGNED_BYTE: u32 = 0x1401;
pub const GL_FLOAT: u32 = 0x1406;
pub const GL_FALSE: u8 = 0;
pub const GL_TRUE: u8 = 1;
pub const GL_FRAMEBUFFER: u32 = 0x8D40;
pub const GL_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
pub const GL_COLOR_ATTACHMENT0: u32 = 0x8CE0;
pub const GL_FRAMEBUFFER_COMPLETE: u32 = 0x8CD5;
pub const GL_VERTEX_SHADER: u32 = 0x8B31;
pub const GL_FRAGMENT_SHADER: u32 = 0x8B30;
pub const GL_COMPILE_STATUS: u32 = 0x8B81;
pub const GL_LINK_STATUS: u32 = 0x8B82;
pub const GL_CURRENT_PROGRAM: u32 = 0x8B8D;
pub const GL_TRIANGLE_STRIP: u32 = 0x0005;
pub const GL_COLOR_BUFFER_BIT: u32 = 0x00004000;
pub const GL_RGBA8: i32 = 0x8058;
pub const GL_RGB10_A2: i32 = 0x8059;
pub const GL_UNSIGNED_INT_2_10_10_10_REV: u32 = 0x8368;
pub const GL_ARRAY_BUFFER: u32 = 0x8892;
pub const GL_ARRAY_BUFFER_BINDING: u32 = 0x8894;
pub const GL_STATIC_DRAW: u32 = 0x88E4;
pub const GL_ACTIVE_TEXTURE: u32 = 0x84E0;
pub const GL_TEXTURE_BINDING_2D: u32 = 0x8069;
pub const GL_VIEWPORT: u32 = 0x0BA2;
pub const GL_COLOR_CLEAR_VALUE: u32 = 0x0C22;
pub const GL_VERTEX_ARRAY_BINDING: u32 = 0x85B5;
pub const GL_PACK_ALIGNMENT: u32 = 0x0D05;
pub const GL_NO_ERROR: u32 = 0;

pub const ANDROID_BITMAP_RESULT_SUCCESS: i32 = 0;
pub const ANDROID_BITMAP_FORMAT_RGBA_8888: i32 = 1;

#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct AndroidBitmapInfo {
    pub width: u32,
    pub height: u32,
    pub stride: u32,
    pub format: i32,
    pub flags: u32,
}

/// Upper bound on how long the DestroyContext *caller* waits for the render thread's ack.
pub const DESTROY_ACK_TIMEOUT_MS: u64 = 2000;

/// Upper bound on how long the DetachSurface *caller* waits for the render thread's ack (surfaceDestroyed sync).
pub const DETACH_ACK_TIMEOUT_MS: u64 = 150;

#[cfg(target_os = "android")]
#[link(name = "EGL")]
extern "C" {
    pub fn eglGetDisplay(display_id: *mut c_void) -> EGLDisplay;
    pub fn eglInitialize(dpy: EGLDisplay, major: *mut EGLint, minor: *mut EGLint) -> EGLint;
    pub fn eglChooseConfig(
        dpy: EGLDisplay,
        attrib_list: *const EGLint,
        configs: *mut EGLConfig,
        config_size: EGLint,
        num_config: *mut EGLint,
    ) -> EGLint;
    pub fn eglGetConfigAttrib(
        dpy: EGLDisplay,
        config: EGLConfig,
        attribute: EGLint,
        value: *mut EGLint,
    ) -> EGLint;
    pub fn eglCreateContext(
        dpy: EGLDisplay,
        config: EGLConfig,
        share_context: EGLContext,
        attrib_list: *const EGLint,
    ) -> EGLContext;
    pub fn eglCreateWindowSurface(
        dpy: EGLDisplay,
        config: EGLConfig,
        win: *mut ANativeWindow,
        attrib_list: *const EGLint,
    ) -> EGLSurface;
    pub fn eglCreatePbufferSurface(
        dpy: EGLDisplay,
        config: EGLConfig,
        attrib_list: *const EGLint,
    ) -> EGLSurface;
    pub fn eglMakeCurrent(
        dpy: EGLDisplay,
        draw: EGLSurface,
        read: EGLSurface,
        ctx: EGLContext,
    ) -> EGLint;
    pub fn eglQuerySurface(
        dpy: EGLDisplay,
        surface: EGLSurface,
        attribute: EGLint,
        value: *mut EGLint,
    ) -> EGLint;
    pub fn eglQueryString(dpy: EGLDisplay, name: EGLint) -> *const c_char;
    pub fn eglGetError() -> EGLint;
    pub fn eglSwapBuffers(dpy: EGLDisplay, surface: EGLSurface) -> EGLint;
    pub fn eglSwapInterval(dpy: EGLDisplay, interval: EGLint) -> EGLint;
    pub fn eglDestroySurface(dpy: EGLDisplay, surface: EGLSurface) -> EGLint;
    pub fn eglDestroyContext(dpy: EGLDisplay, ctx: EGLContext) -> EGLint;
    pub fn eglReleaseThread() -> EGLint;
    pub fn eglTerminate(dpy: EGLDisplay) -> EGLint;
    pub fn eglGetProcAddress(procname: *const c_char) -> *mut c_void;
}

#[cfg(target_os = "android")]
#[link(name = "android")]
extern "C" {
    pub fn ANativeWindow_fromSurface(
        env: *mut jni::sys::JNIEnv,
        surface: jni::sys::jobject,
    ) -> *mut ANativeWindow;
    pub fn ANativeWindow_acquire(window: *mut ANativeWindow);
    pub fn ANativeWindow_release(window: *mut ANativeWindow);
    /// Buffer format of the current window (`WINDOW_FORMAT_*`), used to tell whether 10-bit is active.
    pub fn ANativeWindow_getFormat(window: *mut ANativeWindow) -> i32;
    pub fn ANativeWindow_getWidth(window: *mut ANativeWindow) -> i32;
    pub fn ANativeWindow_getHeight(window: *mut ANativeWindow) -> i32;
}

#[cfg(target_os = "android")]
#[link(name = "GLESv2")]
extern "C" {
    pub fn glActiveTexture(texture: u32);
    pub fn glEnable(cap: u32);
    pub fn glDisable(cap: u32);
    pub fn glGenTextures(n: i32, textures: *mut u32);
    pub fn glBindTexture(target: u32, texture: u32);
    pub fn glTexImage2D(
        target: u32,
        level: i32,
        internalformat: i32,
        width: i32,
        height: i32,
        border: i32,
        format: u32,
        type_: u32,
        pixels: *const c_void,
    );
    pub fn glTexParameteri(target: u32, pname: u32, param: i32);
    pub fn glDeleteTextures(n: i32, textures: *const u32);
    pub fn glGenFramebuffers(n: i32, framebuffers: *mut u32);
    pub fn glBindFramebuffer(target: u32, framebuffer: u32);
    pub fn glFramebufferTexture2D(
        target: u32,
        attachment: u32,
        textarget: u32,
        texture: u32,
        level: i32,
    );
    pub fn glCheckFramebufferStatus(target: u32) -> u32;
    pub fn glDeleteFramebuffers(n: i32, framebuffers: *const u32);
    pub fn glCreateShader(type_: u32) -> u32;
    pub fn glShaderSource(
        shader: u32,
        count: i32,
        string: *const *const c_char,
        length: *const i32,
    );
    pub fn glCompileShader(shader: u32);
    pub fn glGetShaderiv(shader: u32, pname: u32, params: *mut i32);
    pub fn glGetShaderInfoLog(shader: u32, buf_size: i32, length: *mut i32, info_log: *mut c_char);
    pub fn glDeleteShader(shader: u32);
    pub fn glCreateProgram() -> u32;
    pub fn glAttachShader(program: u32, shader: u32);
    pub fn glLinkProgram(program: u32);
    pub fn glGetProgramiv(program: u32, pname: u32, params: *mut i32);
    pub fn glGetProgramInfoLog(
        program: u32,
        buf_size: i32,
        length: *mut i32,
        info_log: *mut c_char,
    );
    pub fn glUseProgram(program: u32);
    pub fn glDeleteProgram(program: u32);
    pub fn glGetUniformLocation(program: u32, name: *const c_char) -> i32;
    pub fn glGetAttribLocation(program: u32, name: *const c_char) -> i32;
    pub fn glBindAttribLocation(program: u32, index: u32, name: *const c_char);
    pub fn glUniformMatrix4fv(location: i32, count: i32, transpose: u8, value: *const f32);
    pub fn glUniform1i(location: i32, v0: i32);
    pub fn glUniform1f(location: i32, v0: f32);
    pub fn glUniform2f(location: i32, v0: f32, v1: f32);
    pub fn glEnableVertexAttribArray(index: u32);
    pub fn glVertexAttribPointer(
        index: u32,
        size: i32,
        type_: u32,
        normalized: u8,
        stride: i32,
        pointer: *const c_void,
    );
    pub fn glDisableVertexAttribArray(index: u32);
    pub fn glGenBuffers(n: i32, buffers: *mut u32);
    pub fn glBindBuffer(target: u32, buffer: u32);
    pub fn glBufferData(target: u32, size: isize, data: *const c_void, usage: u32);
    pub fn glDeleteBuffers(n: i32, buffers: *const u32);
    pub fn glDrawArrays(mode: u32, first: i32, count: i32);
    pub fn glViewport(x: i32, y: i32, width: i32, height: i32);
    pub fn glClearColor(red: f32, green: f32, blue: f32, alpha: f32);
    pub fn glClear(mask: u32);
    pub fn glGetError() -> u32;
    pub fn glGetIntegerv(pname: u32, data: *mut i32);
    pub fn glGetFloatv(pname: u32, data: *mut f32);
    pub fn glIsEnabled(cap: u32) -> u8;
    pub fn glPixelStorei(pname: u32, param: i32);
    pub fn glReadPixels(
        x: i32,
        y: i32,
        width: i32,
        height: i32,
        format: u32,
        type_: u32,
        pixels: *mut c_void,
    );
}

#[cfg(target_os = "android")]
#[link(name = "jnigraphics")]
extern "C" {
    pub fn AndroidBitmap_getInfo(
        env: *mut jni::sys::JNIEnv,
        jbitmap: jni::sys::jobject,
        info: *mut AndroidBitmapInfo,
    ) -> i32;
    pub fn AndroidBitmap_lockPixels(
        env: *mut jni::sys::JNIEnv,
        jbitmap: jni::sys::jobject,
        addr_ptr: *mut *mut c_void,
    ) -> i32;
    pub fn AndroidBitmap_unlockPixels(
        env: *mut jni::sys::JNIEnv,
        jbitmap: jni::sys::jobject,
    ) -> i32;
}
