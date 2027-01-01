//! EGL / OpenGL ES native context, Surface slot and render strategy implementation

#![cfg_attr(
    not(target_os = "android"),
    allow(dead_code, unused_variables, unused_imports)
)]

use std::ffi::c_void;
use std::sync::atomic::{AtomicI64, Ordering};

use super::frame::{
    draw_frame_native, ensure_render_context, free_render_context, recover_gl_context,
    revive_dead_pipeline, skip_frame_native,
};
use super::probe::probe_graphics_environment;
use super::thread::assert_render_thread;
use super::types::*;
use super::G_SESSION;
use crate::logic::{egl_config_attempts, EglConfigRequest};
use crate::nlog;
use crate::strategy::{DrawOutcome, RenderBackend, RenderStrategy};

pub const EGL_BAD_SURFACE: EGLint = 0x300D;
pub const EGL_CONTEXT_MAJOR_VERSION_KHR: EGLint = 0x3098;
pub const EGL_CONTEXT_MINOR_VERSION_KHR: EGLint = 0x30FB;

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub struct GlVersionAttempt {
    pub major: EGLint,
    pub minor: EGLint,
}

pub const CONTEXT_VERSION_ATTEMPTS: [GlVersionAttempt; 4] = [
    GlVersionAttempt { major: 3, minor: 2 },
    GlVersionAttempt { major: 3, minor: 1 },
    GlVersionAttempt { major: 3, minor: 0 },
    GlVersionAttempt { major: 2, minor: 0 },
];

pub const CONTEXT_CLIENT_VERSIONS: [EGLint; 2] = [3, 2];

/// `EGL_GL_COLORSPACE_KHR`: window surface colourspace selector.
#[cfg(target_os = "android")]
const EGL_GL_COLORSPACE_KHR: EGLint = 0x309D;
/// `EGL_GL_COLORSPACE_BT2020_PQ_EXT`: HDR10 (PQ/BT.2020) window colours.
#[cfg(target_os = "android")]
const EGL_GL_COLORSPACE_BT2020_PQ_EXT: EGLint = 0x3340;
/// `EGL_GL_COLORSPACE_BT2020_HLG_EXT`: BT.2100 HLG window colours.
#[cfg(target_os = "android")]
const EGL_GL_COLORSPACE_BT2020_HLG_EXT: EGLint = 0x3540;

/// Extension name: the EGL implementation must declare it to tag a window surface as BT.2020/PQ.
#[cfg(target_os = "android")]
const EGL_PQ_COLORSPACE_EXTENSION: &str = "EGL_EXT_gl_colorspace_bt2020_pq";
/// Extension name: same as above, for BT.2020/HLG.
#[cfg(target_os = "android")]
const EGL_HLG_COLORSPACE_EXTENSION: &str = "EGL_EXT_gl_colorspace_bt2020_hlg";
/// Extension name: it introduces the `EGL_GL_COLORSPACE_KHR` attribute itself; the two above only add values.
#[cfg(target_os = "android")]
const EGL_GL_COLORSPACE_EXTENSION: &str = "EGL_KHR_gl_colorspace";

/// Queries which BT.2020 window surfaces EGL can create, returning `(pq, hlg)`.
///
/// When missing, `eglCreateWindowSurface` simply fails and falls back to the default colorspace -- PQ/HLG code values in an SDR buffer
/// are what causes the washed-out screen, so ask up front instead of discovering it by a failed creation.
///
/// # Safety
/// `display` must be an initialized `EGLDisplay`.
#[cfg(target_os = "android")]
pub unsafe fn probe_hdr_colorspace(display: EGLDisplay) -> (bool, bool) {
    let raw = eglQueryString(display, EGL_EXTENSIONS);
    if raw.is_null() {
        return (false, false);
    }
    let extensions = std::ffi::CStr::from_ptr(raw).to_string_lossy();
    let mut has_pq = false;
    let mut has_hlg = false;
    let mut has_base = false;
    for extension in extensions.split_whitespace() {
        has_pq |= extension == EGL_PQ_COLORSPACE_EXTENSION;
        has_hlg |= extension == EGL_HLG_COLORSPACE_EXTENSION;
        has_base |= extension == EGL_GL_COLORSPACE_EXTENSION;
    }
    // Both HDR variants build on EGL_KHR_gl_colorspace; without it the attribute is meaningless.
    (has_base && has_pq, has_base && has_hlg)
}

pub fn egl_error_name(code: EGLint) -> &'static str {
    match code {
        0x3000 => "EGL_SUCCESS",
        0x3001 => "EGL_NOT_INITIALIZED",
        0x3002 => "EGL_BAD_ACCESS",
        0x3003 => "EGL_BAD_ALLOC",
        0x3004 => "EGL_BAD_ATTRIBUTE",
        0x3005 => "EGL_BAD_CONFIG",
        0x3006 => "EGL_BAD_CONTEXT",
        0x3007 => "EGL_BAD_CURRENT_SURFACE",
        0x3008 => "EGL_BAD_DISPLAY",
        0x3009 => "EGL_BAD_MATCH",
        0x300A => "EGL_BAD_NATIVE_PIXMAP",
        0x300B => "EGL_BAD_NATIVE_WINDOW",
        0x300C => "EGL_BAD_PARAMETER",
        0x300D => "EGL_BAD_SURFACE",
        0x300E => "EGL_CONTEXT_LOST",
        _ => "EGL_UNKNOWN",
    }
}

pub(crate) fn egl_failure(what: &str) -> EGLint {
    #[cfg(target_os = "android")]
    {
        let err = unsafe { eglGetError() };
        nlog(&format!(
            "EGL: {what} 失败 (error={} / 0x{err:X})",
            egl_error_name(err)
        ));
        err
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = what;
        0
    }
}

#[cfg(target_os = "android")]
fn egl_config_attributes(request: &EglConfigRequest, out: &mut Vec<EGLint>) {
    out.clear();
    out.extend_from_slice(&[
        EGL_RENDERABLE_TYPE,
        if request.require_es3 {
            EGL_OPENGL_ES3_BIT
        } else {
            EGL_OPENGL_ES2_BIT
        },
        EGL_RED_SIZE,
        request.red_bits as EGLint,
        EGL_GREEN_SIZE,
        request.green_bits as EGLint,
        EGL_BLUE_SIZE,
        request.blue_bits as EGLint,
        EGL_ALPHA_SIZE,
        request.alpha_bits as EGLint,
        EGL_DEPTH_SIZE,
        request.depth_bits as EGLint,
        EGL_STENCIL_SIZE,
        request.stencil_bits as EGLint,
    ]);
    if request.require_window {
        out.extend_from_slice(&[EGL_SURFACE_TYPE, EGL_WINDOW_BIT]);
    }
    out.push(EGL_NONE);
}

#[cfg(target_os = "android")]
unsafe fn config_attrib(
    display: EGLDisplay,
    config: EGLConfig,
    attribute: EGLint,
    default: EGLint,
) -> EGLint {
    let mut value: EGLint = default;
    if eglGetConfigAttrib(display, config, attribute, &mut value) != EGL_TRUE {
        egl_failure(&format!("eglGetConfigAttrib(0x{attribute:X})"));
        return default;
    }
    value
}

pub struct ChosenConfig {
    pub config: EGLConfig,
    pub visual_id: EGLint,
}

/// Selects an EGLConfig matching the requested color depth preference.
///
/// # Safety
/// `display` must be an initialized `EGLDisplay`.
pub unsafe fn choose_egl_config(display: EGLDisplay, prefer_10bit: bool) -> Option<ChosenConfig> {
    #[cfg(target_os = "android")]
    {
        let mut configs: [EGLConfig; 4] = [std::ptr::null_mut(); 4];
        let mut attributes: Vec<EGLint> = Vec::with_capacity(16);
        let attempts = egl_config_attempts(prefer_10bit);
        for request in attempts {
            egl_config_attributes(request, &mut attributes);
            let mut matched: EGLint = 0;
            let accepted = eglChooseConfig(
                display,
                attributes.as_ptr(),
                configs.as_mut_ptr(),
                configs.len() as EGLint,
                &mut matched,
            );
            if accepted == EGL_TRUE && matched > 0 {
                let chosen = configs[0];
                let r = config_attrib(display, chosen, EGL_RED_SIZE, 0);
                let g = config_attrib(display, chosen, EGL_GREEN_SIZE, 0);
                let b = config_attrib(display, chosen, EGL_BLUE_SIZE, 0);
                let a = config_attrib(display, chosen, EGL_ALPHA_SIZE, 0);
                let caveat = config_attrib(display, chosen, EGL_CONFIG_CAVEAT, EGL_NONE);
                let visual_id = config_attrib(display, chosen, EGL_NATIVE_VISUAL_ID, 0);
                nlog(&format!(
                    "EGL: 选中配置 ({}) RGBA={r}/{g}/{b}/{a} caveat=0x{caveat:X} visual_id=0x{visual_id:X} (matched={matched})",
                    request.name,
                ));
                return Some(ChosenConfig {
                    config: chosen,
                    visual_id,
                });
            }
        }
        egl_failure("eglChooseConfig(exhausted)");
        None
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (display, prefer_10bit);
        None
    }
}

// ---------- ANativeWindow reference ledger ----------

pub static WINDOW_REF_BALANCE: AtomicI64 = AtomicI64::new(0);

pub fn window_ref(delta: i64, site: &str) {
    let balance = WINDOW_REF_BALANCE.fetch_add(delta, Ordering::AcqRel) + delta;
    nlog(&format!("WINREF: {site} {delta:+} balance={balance}"));
}

pub struct EglCore {
    pub display: EGLDisplay,
    pub config: EGLConfig,
    pub context: EGLContext,
    pub context_major: EGLint,
    pub visual_id: EGLint,
}

impl EglCore {
    /// Creates an EGL context for the specified OpenGL ES `(major, minor)` version.
    ///
    /// # Safety
    /// `display` and `config` must be valid EGL handles for the current process.
    #[cfg(target_os = "android")]
    pub unsafe fn create_context_with_version(
        display: EGLDisplay,
        config: EGLConfig,
        major: EGLint,
        minor: EGLint,
    ) -> EGLContext {
        let attribs = [
            EGL_CONTEXT_MAJOR_VERSION_KHR,
            major,
            EGL_CONTEXT_MINOR_VERSION_KHR,
            minor,
            EGL_NONE,
        ];
        let ctx = eglCreateContext(display, config, EGL_NO_CONTEXT, attribs.as_ptr());
        if ctx != EGL_NO_CONTEXT {
            return ctx;
        }
        if minor == 0 {
            let legacy_attribs = [EGL_CONTEXT_CLIENT_VERSION, major, EGL_NONE];
            eglCreateContext(display, config, EGL_NO_CONTEXT, legacy_attribs.as_ptr())
        } else {
            EGL_NO_CONTEXT
        }
    }

    /// Stub on non-Android hosts; always returns null.
    ///
    /// # Safety
    /// Provided only to match the Android signature; no EGL handles are dereferenced.
    #[cfg(not(target_os = "android"))]
    pub unsafe fn create_context_with_version(
        _display: EGLDisplay,
        _config: EGLConfig,
        _major: EGLint,
        _minor: EGLint,
    ) -> EGLContext {
        std::ptr::null_mut()
    }

    /// Creates an EGL context for the specified OpenGL ES major version.
    ///
    /// # Safety
    /// `display` and `config` must be valid EGL handles.
    pub unsafe fn create_context_with_major(
        display: EGLDisplay,
        config: EGLConfig,
        major: EGLint,
    ) -> EGLContext {
        Self::create_context_with_version(display, config, major, 0)
    }

    /// Recreates the EGL context on the render thread after context loss.
    ///
    /// # Safety
    /// Must be called on the render thread while `self.display` and `self.config` are valid.
    #[cfg(target_os = "android")]
    pub unsafe fn recreate_context(&mut self) -> bool {
        assert_render_thread("recreate_context");
        if self.context != EGL_NO_CONTEXT {
            eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            let _ = eglDestroyContext(self.display, self.context);
            self.context = EGL_NO_CONTEXT;
        }

        for attempt in CONTEXT_VERSION_ATTEMPTS {
            let ctx = Self::create_context_with_version(
                self.display,
                self.config,
                attempt.major,
                attempt.minor,
            );
            if ctx != EGL_NO_CONTEXT {
                nlog(&format!(
                    "EGL: 上下文重建成功 (GLES v{}.{})",
                    attempt.major, attempt.minor
                ));
                self.context = ctx;
                self.context_major = attempt.major;
                return true;
            }
        }
        egl_failure("recreate_context");
        false
    }

    /// Host stub for `recreate_context`.
    ///
    /// # Safety
    /// No-op on non-Android hosts.
    #[cfg(not(target_os = "android"))]
    pub unsafe fn recreate_context(&mut self) -> bool {
        false
    }

    /// Destroys the EGL context and terminates the EGL display.
    ///
    /// # Safety
    /// Must be called on the render thread after all surfaces and GL resources are released.
    pub unsafe fn destroy(&mut self) {
        #[cfg(target_os = "android")]
        {
            assert_render_thread("EglCore::destroy");
            if self.display == EGL_NO_DISPLAY {
                return;
            }
            eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if self.context != EGL_NO_CONTEXT {
                if eglDestroyContext(self.display, self.context) != EGL_TRUE {
                    egl_failure("eglDestroyContext");
                }
                self.context = EGL_NO_CONTEXT;
            }
            let _ = eglReleaseThread();
            let _ = eglTerminate(self.display);
            self.display = EGL_NO_DISPLAY;
        }
    }
}

#[cfg(target_os = "android")]
unsafe fn clear_window_surface(display: EGLDisplay, surface: EGLSurface, context_major: EGLint) {
    let mut prev_fbo: EGLint = 0;
    let mut prev_draw_fbo: EGLint = 0;
    let mut prev_read_fbo: EGLint = 0;
    let mut prev_clear_color: [f32; 4] = [0.0; 4];
    let mut prev_viewport: [EGLint; 4] = [0; 4];
    let mut prev_scissor_box: [EGLint; 4] = [0; 4];

    let get_integerv = eglGetProcAddress(c"glGetIntegerv".as_ptr().cast());
    let get_floatv = eglGetProcAddress(c"glGetFloatv".as_ptr().cast());
    let is_enabled = eglGetProcAddress(c"glIsEnabled".as_ptr().cast());
    let clear_color = eglGetProcAddress(c"glClearColor".as_ptr().cast());
    let clear = eglGetProcAddress(c"glClear".as_ptr().cast());
    let viewport = eglGetProcAddress(c"glViewport".as_ptr().cast());
    let disable = eglGetProcAddress(c"glDisable".as_ptr().cast());
    let enable = eglGetProcAddress(c"glEnable".as_ptr().cast());
    let scissor = eglGetProcAddress(c"glScissor".as_ptr().cast());

    if get_integerv.is_null()
        || get_floatv.is_null()
        || is_enabled.is_null()
        || clear_color.is_null()
        || clear.is_null()
        || viewport.is_null()
        || disable.is_null()
        || enable.is_null()
        || scissor.is_null()
    {
        return;
    }

    let gl_get_integerv: unsafe extern "C" fn(u32, *mut EGLint) = std::mem::transmute(get_integerv);
    let gl_get_floatv: unsafe extern "C" fn(u32, *mut f32) = std::mem::transmute(get_floatv);
    let gl_is_enabled: unsafe extern "C" fn(u32) -> u8 = std::mem::transmute(is_enabled);
    let gl_clear_color: unsafe extern "C" fn(f32, f32, f32, f32) = std::mem::transmute(clear_color);
    let gl_clear: unsafe extern "C" fn(u32) = std::mem::transmute(clear);
    let gl_viewport: unsafe extern "C" fn(EGLint, EGLint, EGLint, EGLint) =
        std::mem::transmute(viewport);
    let gl_disable: unsafe extern "C" fn(u32) = std::mem::transmute(disable);
    let gl_enable: unsafe extern "C" fn(u32) = std::mem::transmute(enable);
    let gl_scissor: unsafe extern "C" fn(EGLint, EGLint, EGLint, EGLint) =
        std::mem::transmute(scissor);

    const GL_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
    const GL_DRAW_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
    const GL_READ_FRAMEBUFFER_BINDING: u32 = 0x8CAA;
    const GL_COLOR_CLEAR_VALUE: u32 = 0x0C22;
    const GL_VIEWPORT: u32 = 0x0BA2;
    const GL_SCISSOR_BOX: u32 = 0x0C10;
    const GL_SCISSOR_TEST: u32 = 0x0C11;
    const GL_COLOR_BUFFER_BIT: u32 = 0x00004000;

    let bind_framebuffer = eglGetProcAddress(c"glBindFramebuffer".as_ptr().cast());
    if context_major >= 3 && !bind_framebuffer.is_null() {
        gl_get_integerv(GL_DRAW_FRAMEBUFFER_BINDING, &mut prev_draw_fbo);
        gl_get_integerv(GL_READ_FRAMEBUFFER_BINDING, &mut prev_read_fbo);
        let gl_bind_framebuffer: unsafe extern "C" fn(u32, u32) =
            std::mem::transmute(bind_framebuffer);
        const GL_FRAMEBUFFER: u32 = 0x8D40;
        gl_bind_framebuffer(GL_FRAMEBUFFER, 0);

        let draw_buffers = eglGetProcAddress(c"glDrawBuffers".as_ptr().cast());
        if !draw_buffers.is_null() {
            let gl_draw_buffers: unsafe extern "C" fn(EGLint, *const u32) =
                std::mem::transmute(draw_buffers);
            const GL_BACK: u32 = 0x0405;
            gl_draw_buffers(1, [GL_BACK].as_ptr());
        }
        let read_buffer = eglGetProcAddress(c"glReadBuffer".as_ptr().cast());
        if !read_buffer.is_null() {
            let gl_read_buffer: unsafe extern "C" fn(u32) = std::mem::transmute(read_buffer);
            const GL_BACK: u32 = 0x0405;
            gl_read_buffer(GL_BACK);
        }
    } else if !bind_framebuffer.is_null() {
        gl_get_integerv(GL_FRAMEBUFFER_BINDING, &mut prev_fbo);
        let gl_bind_framebuffer: unsafe extern "C" fn(u32, u32) =
            std::mem::transmute(bind_framebuffer);
        const GL_FRAMEBUFFER: u32 = 0x8D40;
        gl_bind_framebuffer(GL_FRAMEBUFFER, 0);
    }

    gl_get_floatv(GL_COLOR_CLEAR_VALUE, prev_clear_color.as_mut_ptr());
    gl_get_integerv(GL_VIEWPORT, prev_viewport.as_mut_ptr());
    gl_get_integerv(GL_SCISSOR_BOX, prev_scissor_box.as_mut_ptr());
    let prev_scissor_enabled: EGLint = gl_is_enabled(GL_SCISSOR_TEST) as EGLint;

    let mut w: EGLint = 0;
    let mut h: EGLint = 0;
    eglQuerySurface(display, surface, EGL_WIDTH, &mut w);
    eglQuerySurface(display, surface, EGL_HEIGHT, &mut h);
    if w <= 0 || h <= 0 {
        return;
    }

    gl_disable(GL_SCISSOR_TEST);
    gl_viewport(0, 0, w, h);
    gl_clear_color(0.0, 0.0, 0.0, 1.0);
    gl_clear(GL_COLOR_BUFFER_BIT);
    eglSwapBuffers(display, surface);

    gl_clear_color(
        prev_clear_color[0],
        prev_clear_color[1],
        prev_clear_color[2],
        prev_clear_color[3],
    );
    gl_viewport(
        prev_viewport[0],
        prev_viewport[1],
        prev_viewport[2],
        prev_viewport[3],
    );
    gl_scissor(
        prev_scissor_box[0],
        prev_scissor_box[1],
        prev_scissor_box[2],
        prev_scissor_box[3],
    );
    if prev_scissor_enabled != 0 {
        gl_enable(GL_SCISSOR_TEST);
    }

    if context_major >= 3 && !bind_framebuffer.is_null() {
        let gl_bind_framebuffer: unsafe extern "C" fn(u32, u32) =
            std::mem::transmute(bind_framebuffer);
        const GL_DRAW_FRAMEBUFFER: u32 = 0x8CA9;
        const GL_READ_FRAMEBUFFER: u32 = 0x8CA8;
        gl_bind_framebuffer(GL_DRAW_FRAMEBUFFER, prev_draw_fbo as u32);
        gl_bind_framebuffer(GL_READ_FRAMEBUFFER, prev_read_fbo as u32);
    } else if !bind_framebuffer.is_null() {
        let gl_bind_framebuffer: unsafe extern "C" fn(u32, u32) =
            std::mem::transmute(bind_framebuffer);
        const GL_FRAMEBUFFER: u32 = 0x8D40;
        gl_bind_framebuffer(GL_FRAMEBUFFER, prev_fbo as u32);
    }
}

pub struct SurfaceSlot {
    pub display: EGLDisplay,
    pub config: EGLConfig,
    pub surface: EGLSurface,
    pub window: *mut ANativeWindow,
    pub dummy_pbuffer: EGLSurface,
    /// Output colorspace actually used by the current window surface (`OUTPUT_COLORSPACE_*`).
    ///
    /// colorspace is a creation-time attribute; changing it requires rebuilding the surface. Remember the actual value so the render loop can detect
    /// mismatches in PQ <-> HLG switches where 'buffer format unchanged, colorspace changed' and rebuild on its own.
    colorspace: u8,
    /// Buffer format of the window when this surface was created, used to detect 'rebuild requested but nothing changed' repeats.
    window_format: i32,
}

impl SurfaceSlot {
    pub fn new(display: EGLDisplay, config: EGLConfig) -> Self {
        Self {
            display,
            config,
            surface: EGL_NO_SURFACE,
            window: std::ptr::null_mut(),
            dummy_pbuffer: EGL_NO_SURFACE,
            colorspace: super::OUTPUT_COLORSPACE_SDR,
            window_format: 0,
        }
    }

    pub fn is_ready(&self) -> bool {
        self.surface != EGL_NO_SURFACE && !self.window.is_null()
    }

    pub fn surface(&self) -> EGLSurface {
        self.surface
    }

    /// Colorspace actually used by the current surface, for the render loop to compare against the target.
    pub fn colorspace(&self) -> u8 {
        self.colorspace
    }

    /// Buffer format of the window when this surface was created.
    pub fn window_format(&self) -> i32 {
        self.window_format
    }

    /// Creates the window surface, asking for the BT.2020 colours space the current target needs.
    ///
    /// The colours space is a per-surface attribute, so every creation path (first attach, rebuild
    /// after the buffer format changed, recovery) must go through here. A request against a config
    /// or driver that cannot serve it is skipped up front — see `probe_hdr_colorspace` — instead of
    /// failing and silently landing in the default colours space with HDR data inside.
    #[cfg(target_os = "android")]
    unsafe fn create_window_surface(&self, window: *mut ANativeWindow) -> (EGLSurface, u8) {
        let requested = super::output_colorspace();
        let supported = super::hdr_colorspace_support();
        nlog(&format!("ATTACH[4a]: create_window_surface 进入 window={window:?}, requested_colorspace={requested}"));
        let colorspace = match requested {
            super::OUTPUT_COLORSPACE_PQ if supported.map(|(pq, _)| pq) != Some(false) => {
                Some((EGL_GL_COLORSPACE_BT2020_PQ_EXT, "BT2020_PQ"))
            }
            super::OUTPUT_COLORSPACE_HLG if supported.map(|(_, hlg)| hlg) == Some(true) => {
                Some((EGL_GL_COLORSPACE_BT2020_HLG_EXT, "BT2020_HLG"))
            }
            super::OUTPUT_COLORSPACE_PQ | super::OUTPUT_COLORSPACE_HLG => {
                nlog("EGL: 目标 colorspace 不受支持，退回默认（Kotlin 侧应已降级）");
                None
            }
            _ => None,
        };

        if let Some((attribute, name)) = colorspace {
            let attribs = [EGL_GL_COLORSPACE_KHR, attribute, EGL_NONE];
            nlog(&format!(
                "ATTACH[4b]: eglCreateWindowSurface(HDR {name}) 调用"
            ));
            let surface =
                eglCreateWindowSurface(self.display, self.config, window, attribs.as_ptr());
            nlog("ATTACH[4c]: eglCreateWindowSurface(HDR) 返回");
            if surface != EGL_NO_SURFACE {
                nlog(&format!("EGL: 成功创建 {name} HDR Window Surface ✨"));
                return (surface, requested);
            }
            nlog(&format!("EGL: {name} colorspace 失败，回退默认 colorspace"));
        }
        let attribs = [EGL_NONE];
        nlog("ATTACH[4b]: eglCreateWindowSurface(SDR) 调用");
        let surface = eglCreateWindowSurface(self.display, self.config, window, attribs.as_ptr());
        nlog("ATTACH[4c]: eglCreateWindowSurface(SDR) 返回");
        (surface, super::OUTPUT_COLORSPACE_SDR)
    }

    /// Attaches a new `ANativeWindow` and binds its EGL window surface as current.
    ///
    /// # Safety
    /// Must be called on the render thread; `new_window` must carry the handoff reference count.
    pub unsafe fn attach(
        &mut self,
        new_window: *mut ANativeWindow,
        context: EGLContext,
        context_major: EGLint,
        _visual_id: EGLint,
    ) -> Result<(), EGLint> {
        #[cfg(target_os = "android")]
        {
            assert_render_thread("SurfaceSlot::attach");
            if new_window.is_null() {
                return Err(EGL_BAD_SURFACE);
            }

            if !self.window.is_null() && self.window == new_window && self.surface != EGL_NO_SURFACE
            {
                nlog("ATTACH[3]: 同窗口重挂路径");
                window_ref(-2, "attach(same-window) release handoff");
                ANativeWindow_release(new_window);
                ANativeWindow_release(new_window);
                if eglMakeCurrent(self.display, self.surface, self.surface, context) != EGL_TRUE {
                    let err = egl_failure("eglMakeCurrent(reattach-same)");
                    return Err(err);
                }
                return Ok(());
            }

            nlog("ATTACH[3]: 新窗口路径，先 detach_with_context");
            self.detach_with_context(context);
            nlog("ATTACH[4]: detach_with_context 完成，创建 EGL window surface");

            let (surface, colorspace) = self.create_window_surface(new_window);
            nlog("ATTACH[5]: eglCreateWindowSurface 返回");
            if surface == EGL_NO_SURFACE {
                let err = egl_failure("eglCreateWindowSurface");
                window_ref(-2, "attach(createSurface failed) release handoff");
                ANativeWindow_release(new_window);
                ANativeWindow_release(new_window);
                return Err(err);
            }

            if eglMakeCurrent(self.display, surface, surface, context) != EGL_TRUE {
                nlog("ATTACH[6]: eglMakeCurrent 失败");
                let err = egl_failure("eglMakeCurrent(attach)");
                eglDestroySurface(self.display, surface);
                window_ref(-2, "attach(makeCurrent failed) release handoff");
                ANativeWindow_release(new_window);
                ANativeWindow_release(new_window);
                return Err(err);
            }
            nlog("ATTACH[6]: eglMakeCurrent 完成");

            eglSwapInterval(self.display, 1);
            clear_window_surface(self.display, surface, context_major);

            self.surface = surface;
            self.window = new_window;
            self.colorspace = colorspace;
            self.window_format = ANativeWindow_getFormat(new_window);
            window_ref(-1, "attach(success) release handoff, slot keeps 1");
            ANativeWindow_release(new_window);
            Ok(())
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (new_window, context, context_major, _visual_id);
            Ok(())
        }
    }

    /// Detaches and destroys the current window surface while keeping `context` bound to a pbuffer if available.
    ///
    /// # Safety
    /// Must be called on the render thread with a valid `context` or `EGL_NO_CONTEXT`.
    pub unsafe fn detach_with_context(&mut self, context: EGLContext) {
        #[cfg(target_os = "android")]
        {
            assert_render_thread("SurfaceSlot::detach");
            if self.dummy_pbuffer == EGL_NO_SURFACE
                && self.display != EGL_NO_DISPLAY
                && !self.config.is_null()
            {
                let attribs = [EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE];
                self.dummy_pbuffer =
                    eglCreatePbufferSurface(self.display, self.config, attribs.as_ptr());
            }

            if self.dummy_pbuffer != EGL_NO_SURFACE && context != EGL_NO_CONTEXT {
                if eglMakeCurrent(
                    self.display,
                    self.dummy_pbuffer,
                    self.dummy_pbuffer,
                    context,
                ) != EGL_TRUE
                {
                    let _ = egl_failure("eglMakeCurrent(pbuffer)");
                }
            } else if context != EGL_NO_CONTEXT {
                let _ = eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, context);
            } else {
                eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }

            if self.surface != EGL_NO_SURFACE {
                if eglDestroySurface(self.display, self.surface) != EGL_TRUE {
                    egl_failure("eglDestroySurface");
                }
                self.surface = EGL_NO_SURFACE;
                self.colorspace = super::OUTPUT_COLORSPACE_SDR;
                self.window_format = 0;
            }
            if !self.window.is_null() {
                window_ref(-1, "detach release slot reference");
                ANativeWindow_release(self.window);
                self.window = std::ptr::null_mut();
            }
        }
    }

    /// Detaches the window surface without preserving a bound EGL context.
    ///
    /// # Safety
    /// Must be called on the render thread.
    pub unsafe fn detach(&mut self) {
        self.detach_with_context(EGL_NO_CONTEXT);
    }

    /// Destroys the current `EGLSurface` while retaining the `ANativeWindow` reference.
    ///
    /// # Safety
    /// Must be called on the render thread.
    pub unsafe fn drop_surface(&mut self) {
        #[cfg(target_os = "android")]
        {
            assert_render_thread("SurfaceSlot::drop_surface");
            if self.surface != EGL_NO_SURFACE {
                eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                let _ = eglDestroySurface(self.display, self.surface);
                self.surface = EGL_NO_SURFACE;
                self.colorspace = super::OUTPUT_COLORSPACE_SDR;
                self.window_format = 0;
            }
        }
    }

    /// Recreates the `EGLSurface` in place for the currently held `ANativeWindow`.
    ///
    /// # Safety
    /// Must be called on the render thread with a valid `context`.
    pub unsafe fn rebuild_surface(
        &mut self,
        context: EGLContext,
        context_major: EGLint,
    ) -> Result<(), EGLint> {
        #[cfg(target_os = "android")]
        {
            assert_render_thread("SurfaceSlot::rebuild_surface");
            if self.window.is_null() {
                return Ok(());
            }
            self.drop_surface();
            let (surface, colorspace) = self.create_window_surface(self.window);
            if surface == EGL_NO_SURFACE {
                let err = egl_failure("eglCreateWindowSurface(rebuild)");
                return Err(err);
            }
            if eglMakeCurrent(self.display, surface, surface, context) != EGL_TRUE {
                let err = egl_failure("eglMakeCurrent(rebuild)");
                let _ = eglDestroySurface(self.display, surface);
                return Err(err);
            }
            eglSwapInterval(self.display, 1);
            clear_window_surface(self.display, surface, context_major);
            self.surface = surface;
            self.colorspace = colorspace;
            self.window_format = ANativeWindow_getFormat(self.window);
            Ok(())
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (context, context_major);
            Ok(())
        }
    }
}

// ---------- Strategy pattern: EGL / OpenGL ES render strategy implementation ----------

pub struct EglRenderStrategy {
    pub(crate) core: EglCore,
    pub(crate) slot: SurfaceSlot,
    /// Already logged 'waiting for a 10-bit buffer', to avoid spamming the same line every frame.
    deferred_colorspace_logged: bool,
}

unsafe impl Send for EglRenderStrategy {}
unsafe impl Sync for EglRenderStrategy {}

impl EglRenderStrategy {
    pub(crate) fn new(core: EglCore, slot: SurfaceSlot) -> Self {
        Self {
            core,
            slot,
            deferred_colorspace_logged: false,
        }
    }
}

impl RenderStrategy for EglRenderStrategy {
    fn name(&self) -> &'static str {
        "OpenGL ES (EGL)"
    }

    fn backend_type(&self) -> RenderBackend {
        RenderBackend::OpenGlEs
    }

    unsafe fn attach_surface(
        &mut self,
        window: *mut c_void,
        mpv_render_ctx: &mut *mut c_void,
    ) -> Result<(), i32> {
        nlog("ATTACH[1]: revive_dead_pipeline 开始");
        let _ = unsafe { revive_dead_pipeline(&mut self.core, mpv_render_ctx) };
        nlog("ATTACH[2]: revive_dead_pipeline 完成，进入 slot.attach");
        unsafe {
            self.slot.attach(
                window,
                self.core.context,
                self.core.context_major,
                self.core.visual_id,
            )
        }
    }

    fn detach_surface(&mut self) {
        super::blit::invalidate_cache();
        unsafe {
            self.slot.detach_with_context(self.core.context);
        }
    }

    fn rebuild_surface(&mut self) -> Result<(), i32> {
        #[cfg(target_os = "android")]
        if !self.slot.window.is_null() {
            // Two independent things ask for a rebuild around the same file switch: the view's
            // format change and the render loop's colours-space self-heal. When both the colours
            // space and the window format already match what this surface was built with, the call
            // is a pure no-op — rebuilding anyway just burns a buffer allocation per request.
            let same_colorspace = self.slot.colorspace() == super::output_colorspace();
            let same_format =
                unsafe { ANativeWindow_getFormat(self.slot.window) } == self.slot.window_format();
            if same_colorspace && same_format {
                nlog("EGL: colorspace 与 buffer 格式均未变化，跳过重复重建");
                return Ok(());
            }
        }
        unsafe {
            self.slot.drop_surface();
            self.slot
                .rebuild_surface(self.core.context, self.core.context_major)
        }
    }

    fn is_ready(&self) -> bool {
        self.slot.is_ready()
    }

    fn ensure_render_context(&mut self, mpv_render_ctx: &mut *mut c_void) -> bool {
        unsafe { ensure_render_context(mpv_render_ctx) };
        !mpv_render_ctx.is_null()
    }

    fn free_render_context(&mut self, mpv_render_ctx: &mut *mut c_void) {
        unsafe { free_render_context(self.core.display, self.core.context, mpv_render_ctx) };
    }

    fn recreate_render_context(&mut self, mpv_render_ctx: &mut *mut c_void) -> bool {
        if !self.slot.is_ready() {
            return false;
        }
        #[cfg(target_os = "android")]
        unsafe {
            if eglMakeCurrent(
                self.core.display,
                self.slot.surface,
                self.slot.surface,
                self.core.context,
            ) != EGL_TRUE
            {
                let _ = egl_failure("eglMakeCurrent(recreate_pre)");
            }
            super::frame::free_render_context_on_current(mpv_render_ctx);
            if eglMakeCurrent(
                self.core.display,
                self.slot.surface,
                self.slot.surface,
                self.core.context,
            ) != EGL_TRUE
            {
                let _ = egl_failure("eglMakeCurrent(recreate_post)");
            }
        }
        #[cfg(not(target_os = "android"))]
        unsafe {
            super::frame::free_render_context_on_current(mpv_render_ctx);
        }
        self.ensure_render_context(mpv_render_ctx)
    }

    fn draw_frame(&mut self, mpv_render_ctx: &mut *mut c_void, force: bool) -> DrawOutcome {
        if !self.slot.is_ready() || (*mpv_render_ctx).is_null() {
            return DrawOutcome::Skipped;
        }
        // The surface colours space is fixed at creation, and a PQ <-> HLG switch keeps the 10-bit
        // buffer format, so neither `surfaceChanged` nor the format check can notice it. Compare
        // against the requested one here and rebuild once, rather than trusting a Kotlin callback
        // that has no way to see this distinction.
        #[cfg(target_os = "android")]
        if self.slot.colorspace() != super::output_colorspace() {
            // Going HDR before the window carries a deep buffer would only build a PQ-tagged 8-bit
            // surface, which the format change already in flight is about to replace. Wait for it.
            let requested = super::output_colorspace();
            let deep_buffer = !self.slot.window.is_null()
                && matches!(
                    unsafe { ANativeWindow_getFormat(self.slot.window) },
                    WINDOW_FORMAT_RGBA_1010102 | WINDOW_FORMAT_RGBA_FP16
                );
            if requested != super::OUTPUT_COLORSPACE_SDR && !deep_buffer {
                if !self.deferred_colorspace_logged {
                    self.deferred_colorspace_logged = true;
                    nlog("EGL: 已请求 HDR colorspace，等待 window 切到 10-bit 后再重建 surface");
                }
            } else {
                self.deferred_colorspace_logged = false;
                nlog(&format!(
                    "EGL: colorspace 由 {} 改为 {}，重建 window surface",
                    self.slot.colorspace(),
                    requested
                ));
                unsafe {
                    let _ = self
                        .slot
                        .rebuild_surface(self.core.context, self.core.context_major);
                }
                if !self.slot.is_ready() {
                    return DrawOutcome::Skipped;
                }
            }
        }
        if G_SESSION.render_dead.load(Ordering::Acquire) {
            return DrawOutcome::Skipped;
        }
        unsafe {
            #[cfg(target_os = "android")]
            let (pre_w, pre_h) = if force {
                let mut pw: EGLint = 0;
                let mut ph: EGLint = 0;
                eglQuerySurface(self.core.display, self.slot.surface(), EGL_WIDTH, &mut pw);
                eglQuerySurface(self.core.display, self.slot.surface(), EGL_HEIGHT, &mut ph);
                (pw, ph)
            } else {
                (0, 0)
            };

            #[cfg_attr(not(target_os = "android"), allow(unused_mut))]
            let mut outcome = draw_frame_native(
                self.core.display,
                self.slot.surface(),
                *mpv_render_ctx,
                force,
                self.core.context_major,
            );
            if outcome == DrawOutcome::ContextLost {
                nlog("EGL: eglSwapBuffers 报告上下文丢失，开始重建管线");
                if recover_gl_context(&mut self.core, &mut self.slot, mpv_render_ctx) {
                    return draw_frame_native(
                        self.core.display,
                        self.slot.surface(),
                        *mpv_render_ctx,
                        true,
                        self.core.context_major,
                    );
                }
            }

            #[cfg(target_os = "android")]
            if outcome == DrawOutcome::Presented && force {
                let mut post_w: EGLint = 0;
                let mut post_h: EGLint = 0;
                eglQuerySurface(
                    self.core.display,
                    self.slot.surface(),
                    EGL_WIDTH,
                    &mut post_w,
                );
                eglQuerySurface(
                    self.core.display,
                    self.slot.surface(),
                    EGL_HEIGHT,
                    &mut post_h,
                );
                let (win_w, win_h) = if !self.slot.window.is_null() {
                    (
                        ANativeWindow_getWidth(self.slot.window),
                        ANativeWindow_getHeight(self.slot.window),
                    )
                } else {
                    (0, 0)
                };
                if (post_w, post_h) != (pre_w, pre_h)
                    || (win_w > 0 && win_h > 0 && (pre_w != win_w || pre_h != win_h))
                {
                    outcome = draw_frame_native(
                        self.core.display,
                        self.slot.surface(),
                        *mpv_render_ctx,
                        true,
                        self.core.context_major,
                    );
                }
            }

            outcome
        }
    }

    unsafe fn skip_frame(&mut self, mpv_render_ctx: *mut c_void) {
        if !mpv_render_ctx.is_null() {
            unsafe { skip_frame_native(mpv_render_ctx) };
        }
    }

    fn capture_frame(
        &mut self,
        mpv_render_ctx: &mut *mut c_void,
        width: i32,
        height: i32,
        include_subtitles: bool,
    ) -> Option<(i32, i32, Vec<u8>)> {
        #[cfg(target_os = "android")]
        {
            if !self.is_ready() || (*mpv_render_ctx).is_null() {
                return None;
            }
            unsafe {
                super::frame::capture_frame_native(
                    *mpv_render_ctx,
                    width,
                    height,
                    include_subtitles,
                )
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = (mpv_render_ctx, width, height, include_subtitles);
            None
        }
    }

    fn destroy(&mut self) {
        unsafe {
            self.slot.detach();
            #[cfg(target_os = "android")]
            {
                if self.core.context != EGL_NO_CONTEXT {
                    if let Some(target) =
                        super::frame::bind_probe_target(self.core.display, self.core.context)
                    {
                        super::blit::destroy_blit_resources();
                        target.release(self.core.display);
                    } else {
                        super::blit::forget_blit_resources();
                    }
                } else {
                    super::blit::forget_blit_resources();
                }
            }
            #[cfg(not(target_os = "android"))]
            {
                super::blit::forget_blit_resources();
            }
            self.core.destroy();
        }
    }
}

pub(crate) unsafe fn init_egl_strategy() -> Result<EglRenderStrategy, String> {
    #[cfg(target_os = "android")]
    {
        let display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if display == EGL_NO_DISPLAY {
            return Err("eglGetDisplay".into());
        }

        let mut major: EGLint = 0;
        let mut minor: EGLint = 0;
        if eglInitialize(display, &mut major, &mut minor) != EGL_TRUE {
            return Err("eglInitialize".into());
        }
        nlog(&format!("EGL: 初始化完成 version={major}.{minor}"));

        let (pq_colorspace, hlg_colorspace) = probe_hdr_colorspace(display);
        super::set_hdr_colorspace_support(pq_colorspace, hlg_colorspace);
        nlog(&format!(
            "EGL: colorspace support pq={pq_colorspace} hlg={hlg_colorspace}"
        ));

        let prefer_10bit = super::is_hdr_capable();
        let chosen = match choose_egl_config(display, prefer_10bit) {
            Some(c) => c,
            None => return Err("choose_egl_config".into()),
        };
        // The config is picked once per render thread; log the bit depth that was actually granted
        // so an HDR surface that silently fell back to 8 bits is visible in logcat.
        nlog(&format!(
            "EGL: config r/g/b/a={}/{}/{}/{} (prefer_10bit={})",
            config_attrib(display, chosen.config, EGL_RED_SIZE, 0),
            config_attrib(display, chosen.config, EGL_GREEN_SIZE, 0),
            config_attrib(display, chosen.config, EGL_BLUE_SIZE, 0),
            config_attrib(display, chosen.config, EGL_ALPHA_SIZE, 0),
            prefer_10bit,
        ));

        let mut context: EGLContext = EGL_NO_CONTEXT;
        let mut context_major: EGLint = 0;
        for attempt in CONTEXT_VERSION_ATTEMPTS {
            context = EglCore::create_context_with_version(
                display,
                chosen.config,
                attempt.major,
                attempt.minor,
            );
            if context != EGL_NO_CONTEXT {
                nlog(&format!(
                    "EGL: 成功创建 OpenGL ES 上下文 (v{}.{})",
                    attempt.major, attempt.minor
                ));
                context_major = attempt.major;
                break;
            }
        }
        if context == EGL_NO_CONTEXT {
            return Err("eglCreateContext(all-versions)".into());
        }

        probe_graphics_environment(display, context);

        let core = EglCore {
            display,
            config: chosen.config,
            context,
            context_major,
            visual_id: chosen.visual_id,
        };

        let slot = SurfaceSlot::new(display, chosen.config);
        Ok(EglRenderStrategy::new(core, slot))
    }
    #[cfg(not(target_os = "android"))]
    {
        let core = EglCore {
            display: std::ptr::null_mut(),
            config: std::ptr::null_mut(),
            context: std::ptr::null_mut(),
            context_major: 0,
            visual_id: 0,
        };
        let slot = SurfaceSlot::new(std::ptr::null_mut(), std::ptr::null_mut());
        Ok(EglRenderStrategy::new(core, slot))
    }
}
