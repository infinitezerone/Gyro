//! Zero-black-flash hybrid offscreen FBO + 2D matrix quad blit for `gpu-next`.
//!
//! When `gpu-next` is active and a non-identity transform (`scale`, `rotation`, `pan`, `hFlip`,
//! or bottom-sheet avoidance) is requested, `mpv_render_context_render` renders into a matching
//! offscreen FBO (only when a new video frame arrives or the cache is cold), and this module draws
//! a transformed fullscreen quad onto `FBO 0` with full GLES state save/restore so `libplacebo`
//! never observes mutated GL state. When `transform.is_identity` is true, rendering goes 1-pass
//! straight to `FBO 0` with zero offscreen overhead.

#![cfg_attr(
    not(target_os = "android"),
    allow(dead_code, unused_variables, unused_imports)
)]

#[cfg(target_os = "android")]
use std::ffi::c_void;

#[cfg(target_os = "android")]
use super::types::*;
#[cfg(target_os = "android")]
use crate::nlog;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct OffscreenSpec {
    pub width: i32,
    pub height: i32,
    pub prefer_hdr: bool,
}

impl OffscreenSpec {
    pub fn matches(&self, width: i32, height: i32, prefer_hdr: bool) -> bool {
        self.width == width && self.height == height && self.prefer_hdr == prefer_hdr
    }
}

/// Computes tight offscreen FBO dimensions matching the video's display aspect ratio (`video_dw:video_dh`
/// after `rotate`) so `mpv_render_context_render` renders pure video with zero letterbox bars.
///
/// Using the larger area across `0` deg (`surface_w x surface_h`) and `90` deg (`surface_h x surface_w`)
/// preserves crisp resolution even when a landscape clip is rotated 90 deg on a portrait screen,
/// while still fitting `OUTPUT_TRANSFORM`'s normalized local video quad `[-1, 1]^2` contract.
///
/// `rotate` is mandatory, not cosmetic: mpv keeps `dwidth/dheight` in coded orientation, so a
/// portrait clip reports `1920x1080` with `rotate=90`. Skipping the swap makes the offscreen
/// texture landscape while the Kotlin-side matrix still assumes portrait, which stretches the
/// picture by ~3x along one axis.
pub fn compute_offscreen_dimensions(
    surface_w: i32,
    surface_h: i32,
    video_dw: i64,
    video_dh: i64,
    rotate: i64,
) -> (i32, i32) {
    if surface_w <= 0 || surface_h <= 0 || video_dw <= 0 || video_dh <= 0 {
        return (surface_w.max(1), surface_h.max(1));
    }
    let (video_dw, video_dh) = if rotate % 180 != 0 {
        (video_dh, video_dw)
    } else {
        (video_dw, video_dh)
    };
    let aspect = video_dw as f64 / video_dh as f64;
    if !aspect.is_finite() || aspect <= 0.0 {
        return (surface_w, surface_h);
    }
    let fit = |box_w: f64, box_h: f64| -> (i32, i32) {
        let (fw, fh) = if box_w / box_h > aspect {
            (box_h * aspect, box_h)
        } else {
            (box_w, box_w / aspect)
        };
        ((fw.round() as i32).max(1), (fh.round() as i32).max(1))
    };
    let (w0, h0) = fit(surface_w as f64, surface_h as f64);
    let (w90, h90) = fit(surface_h as f64, surface_w as f64);
    if (w90 as i64) * (h90 as i64) > (w0 as i64) * (h0 as i64) {
        (w90, h90)
    } else {
        (w0, h0)
    }
}

/// Computes a column-major 4x4 fit matrix that scales the tight offscreen video quad (`off_w x off_h`)
/// to fit cleanly inside the SurfaceView (`view_w x view_h`) without distortion.
pub fn compute_fit_matrix(view_w: i32, view_h: i32, off_w: i32, off_h: i32) -> [f32; 16] {
    if view_w <= 0 || view_h <= 0 || off_w <= 0 || off_h <= 0 {
        return [
            1.0, 0.0, 0.0, 0.0, //
            0.0, 1.0, 0.0, 0.0, //
            0.0, 0.0, 1.0, 0.0, //
            0.0, 0.0, 0.0, 1.0, //
        ];
    }
    let view_aspect = view_w as f32 / view_h as f32;
    let video_aspect = off_w as f32 / off_h as f32;
    let (sx, sy) = if view_aspect > video_aspect {
        (video_aspect / view_aspect, 1.0)
    } else {
        (1.0, view_aspect / video_aspect)
    };
    [
        sx, 0.0, 0.0, 0.0, //
        0.0, sy, 0.0, 0.0, //
        0.0, 0.0, 1.0, 0.0, //
        0.0, 0.0, 0.0, 1.0, //
    ]
}

#[cfg(target_os = "android")]
type GlGenVertexArraysFn = unsafe extern "C" fn(n: i32, arrays: *mut u32);
#[cfg(target_os = "android")]
type GlBindVertexArrayFn = unsafe extern "C" fn(array: u32);
#[cfg(target_os = "android")]
type GlDeleteVertexArraysFn = unsafe extern "C" fn(n: i32, arrays: *const u32);

#[cfg(target_os = "android")]
const AMBIENT_MID_SIZE: i32 = 16;
#[cfg(target_os = "android")]
const AMBIENT_SMALL_SIZE: i32 = 2;
#[cfg(target_os = "android")]
const AMBIENT_KEYFRAME_INTERVAL_MS: i64 = 1200;
#[cfg(target_os = "android")]
const AMBIENT_KEYFRAME_BLEND: f32 = 0.50;

#[cfg(target_os = "android")]
struct BlitState {
    fbo: u32,
    tex: u32,
    spec: Option<OffscreenSpec>,
    internal_format: i32,
    valid: bool,
    ambient_mid_fbo: u32,
    ambient_mid_tex: u32,
    ambient_smooth_fbo: [u32; 2],
    ambient_smooth_tex: [u32; 2],
    ambient_smooth_idx: usize,
    ambient_valid: bool,
    last_ambient_update_ms: i64,
    program: u32,
    ambient_program: u32,
    downsample_program: u32,
    blend_program: u32,
    vbo: u32,
    vao: u32,
    pos_loc: i32,
    tex_loc: i32,
    matrix_loc: i32,
    sampler_loc: i32,
    ambient_pos_loc: i32,
    ambient_tex_loc: i32,
    ambient_sampler_loc: i32,
    ambient_prev_loc: i32,
    ambient_mix_loc: i32,
    downsample_pos_loc: i32,
    downsample_tex_loc: i32,
    downsample_sampler_loc: i32,
    downsample_offset_loc: i32,
    blend_pos_loc: i32,
    blend_tex_loc: i32,
    blend_sampler_loc: i32,
    blend_prev_loc: i32,
    blend_offset_loc: i32,
    blend_alpha_loc: i32,
    vao_procs_resolved: bool,
    gl_gen_vaos: Option<GlGenVertexArraysFn>,
    gl_bind_vao: Option<GlBindVertexArrayFn>,
    gl_delete_vaos: Option<GlDeleteVertexArraysFn>,
}

#[cfg(target_os = "android")]
impl BlitState {
    const fn new() -> Self {
        Self {
            fbo: 0,
            tex: 0,
            spec: None,
            internal_format: 0,
            valid: false,
            ambient_mid_fbo: 0,
            ambient_mid_tex: 0,
            ambient_smooth_fbo: [0, 0],
            ambient_smooth_tex: [0, 0],
            ambient_smooth_idx: 0,
            ambient_valid: false,
            last_ambient_update_ms: 0,
            program: 0,
            ambient_program: 0,
            downsample_program: 0,
            blend_program: 0,
            vbo: 0,
            vao: 0,
            pos_loc: -1,
            tex_loc: -1,
            matrix_loc: -1,
            sampler_loc: -1,
            ambient_pos_loc: -1,
            ambient_tex_loc: -1,
            ambient_sampler_loc: -1,
            ambient_prev_loc: -1,
            ambient_mix_loc: -1,
            downsample_pos_loc: -1,
            downsample_tex_loc: -1,
            downsample_sampler_loc: -1,
            downsample_offset_loc: -1,
            blend_pos_loc: -1,
            blend_tex_loc: -1,
            blend_sampler_loc: -1,
            blend_prev_loc: -1,
            blend_offset_loc: -1,
            blend_alpha_loc: -1,
            vao_procs_resolved: false,
            gl_gen_vaos: None,
            gl_bind_vao: None,
            gl_delete_vaos: None,
        }
    }
}

#[cfg(target_os = "android")]
static BLIT_STATE: std::sync::Mutex<BlitState> = std::sync::Mutex::new(BlitState::new());

/// Marks the offscreen frame cache invalid (for example when returning to `FBO 0` direct mode
/// or after detaching a surface) so the next entry into transform mode always seeds a fresh frame.
pub fn invalidate_cache() {
    #[cfg(target_os = "android")]
    if let Ok(mut state) = BLIT_STATE.lock() {
        state.valid = false;
        state.ambient_valid = false;
        state.last_ambient_update_ms = 0;
    }
}

/// Drops GL resource handles without calling `glDelete*` after `EGL_CONTEXT_LOST`.
pub fn forget_blit_resources() {
    #[cfg(target_os = "android")]
    if let Ok(mut state) = BLIT_STATE.lock() {
        state.fbo = 0;
        state.tex = 0;
        state.spec = None;
        state.internal_format = 0;
        state.valid = false;
        state.ambient_mid_fbo = 0;
        state.ambient_mid_tex = 0;
        state.ambient_smooth_fbo = [0, 0];
        state.ambient_smooth_tex = [0, 0];
        state.ambient_smooth_idx = 0;
        state.ambient_valid = false;
        state.last_ambient_update_ms = 0;
        state.program = 0;
        state.ambient_program = 0;
        state.downsample_program = 0;
        state.blend_program = 0;
        state.vbo = 0;
        state.vao = 0;
        state.pos_loc = -1;
        state.tex_loc = -1;
        state.matrix_loc = -1;
        state.sampler_loc = -1;
        state.ambient_pos_loc = -1;
        state.ambient_tex_loc = -1;
        state.ambient_sampler_loc = -1;
        state.ambient_prev_loc = -1;
        state.ambient_mix_loc = -1;
        state.downsample_pos_loc = -1;
        state.downsample_tex_loc = -1;
        state.downsample_sampler_loc = -1;
        state.downsample_offset_loc = -1;
        state.blend_pos_loc = -1;
        state.blend_tex_loc = -1;
        state.blend_sampler_loc = -1;
        state.blend_prev_loc = -1;
        state.blend_offset_loc = -1;
        state.blend_alpha_loc = -1;
    }
}

/// Releases GL resources owned by the offscreen blit pipeline on the current GL context.
///
/// # Safety
/// Must be called on the render thread while the owning GL context is current.
pub unsafe fn destroy_blit_resources() {
    #[cfg(target_os = "android")]
    if let Ok(mut state) = BLIT_STATE.lock() {
        if state.fbo != 0 {
            glDeleteFramebuffers(1, &state.fbo);
            state.fbo = 0;
        }
        if state.tex != 0 {
            glDeleteTextures(1, &state.tex);
            state.tex = 0;
        }
        if state.ambient_mid_fbo != 0 {
            glDeleteFramebuffers(1, &state.ambient_mid_fbo);
            state.ambient_mid_fbo = 0;
        }
        if state.ambient_mid_tex != 0 {
            glDeleteTextures(1, &state.ambient_mid_tex);
            state.ambient_mid_tex = 0;
        }
        for i in 0..2 {
            if state.ambient_smooth_fbo[i] != 0 {
                glDeleteFramebuffers(1, &state.ambient_smooth_fbo[i]);
                state.ambient_smooth_fbo[i] = 0;
            }
            if state.ambient_smooth_tex[i] != 0 {
                glDeleteTextures(1, &state.ambient_smooth_tex[i]);
                state.ambient_smooth_tex[i] = 0;
            }
        }
        if state.program != 0 {
            glDeleteProgram(state.program);
            state.program = 0;
        }
        if state.ambient_program != 0 {
            glDeleteProgram(state.ambient_program);
            state.ambient_program = 0;
        }
        if state.downsample_program != 0 {
            glDeleteProgram(state.downsample_program);
            state.downsample_program = 0;
        }
        if state.blend_program != 0 {
            glDeleteProgram(state.blend_program);
            state.blend_program = 0;
        }
        if state.vbo != 0 {
            glDeleteBuffers(1, &state.vbo);
            state.vbo = 0;
        }
        if state.vao != 0 {
            if let Some(del_vao) = state.gl_delete_vaos {
                del_vao(1, &state.vao);
            }
            state.vao = 0;
        }
        state.spec = None;
        state.internal_format = 0;
        state.valid = false;
        state.ambient_smooth_idx = 0;
        state.ambient_valid = false;
        state.last_ambient_update_ms = 0;
        state.pos_loc = -1;
        state.tex_loc = -1;
        state.matrix_loc = -1;
        state.sampler_loc = -1;
        state.ambient_pos_loc = -1;
        state.ambient_tex_loc = -1;
        state.ambient_sampler_loc = -1;
        state.ambient_prev_loc = -1;
        state.ambient_mix_loc = -1;
        state.downsample_pos_loc = -1;
        state.downsample_tex_loc = -1;
        state.downsample_sampler_loc = -1;
        state.downsample_offset_loc = -1;
        state.blend_pos_loc = -1;
        state.blend_tex_loc = -1;
        state.blend_sampler_loc = -1;
        state.blend_prev_loc = -1;
        state.blend_offset_loc = -1;
        state.blend_alpha_loc = -1;
    }
}

#[cfg(target_os = "android")]
struct SavedGlState {
    fbo: i32,
    program: i32,
    vao: i32,
    vbo: i32,
    active_texture: i32,
    tex_2d: i32,
    tex_2d_1: i32,
    viewport: [i32; 4],
    clear_color: [f32; 4],
    scissor_enabled: bool,
    blend_enabled: bool,
    depth_enabled: bool,
    cull_enabled: bool,
    bind_vao: Option<GlBindVertexArrayFn>,
}

#[cfg(target_os = "android")]
impl SavedGlState {
    unsafe fn capture(bind_vao: Option<GlBindVertexArrayFn>) -> Self {
        let mut fbo = 0;
        let mut program = 0;
        let mut vao = 0;
        let mut vbo = 0;
        let mut active_texture = GL_TEXTURE0 as i32;
        let mut tex_2d = 0;
        let mut tex_2d_1 = 0;
        let mut viewport = [0i32; 4];
        let mut clear_color = [0f32; 4];

        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &mut fbo);
        glGetIntegerv(GL_CURRENT_PROGRAM, &mut program);
        if bind_vao.is_some() {
            glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &mut vao);
        }
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &mut vbo);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &mut active_texture);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &mut tex_2d);
        glActiveTexture(GL_TEXTURE1);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &mut tex_2d_1);
        glGetIntegerv(GL_VIEWPORT, viewport.as_mut_ptr());
        glGetFloatv(GL_COLOR_CLEAR_VALUE, clear_color.as_mut_ptr());

        let scissor_enabled = glIsEnabled(GL_SCISSOR_TEST) != GL_FALSE;
        let blend_enabled = glIsEnabled(GL_BLEND) != GL_FALSE;
        let depth_enabled = glIsEnabled(GL_DEPTH_TEST) != GL_FALSE;
        let cull_enabled = glIsEnabled(GL_CULL_FACE) != GL_FALSE;

        Self {
            fbo,
            program,
            vao,
            vbo,
            active_texture,
            tex_2d,
            tex_2d_1,
            viewport,
            clear_color,
            scissor_enabled,
            blend_enabled,
            depth_enabled,
            cull_enabled,
            bind_vao,
        }
    }

    unsafe fn restore(self) {
        if let Some(bind_vao) = self.bind_vao {
            bind_vao(self.vao as u32);
        }
        glBindBuffer(GL_ARRAY_BUFFER, self.vbo as u32);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, self.tex_2d_1 as u32);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, self.tex_2d as u32);
        glActiveTexture(self.active_texture as u32);
        glUseProgram(self.program as u32);
        glBindFramebuffer(GL_FRAMEBUFFER, self.fbo as u32);
        glViewport(
            self.viewport[0],
            self.viewport[1],
            self.viewport[2],
            self.viewport[3],
        );
        glClearColor(
            self.clear_color[0],
            self.clear_color[1],
            self.clear_color[2],
            self.clear_color[3],
        );
        if self.scissor_enabled {
            glEnable(GL_SCISSOR_TEST);
        } else {
            glDisable(GL_SCISSOR_TEST);
        }
        if self.blend_enabled {
            glEnable(GL_BLEND);
        } else {
            glDisable(GL_BLEND);
        }
        if self.depth_enabled {
            glEnable(GL_DEPTH_TEST);
        } else {
            glDisable(GL_DEPTH_TEST);
        }
        if self.cull_enabled {
            glEnable(GL_CULL_FACE);
        } else {
            glDisable(GL_CULL_FACE);
        }
    }
}

#[cfg(target_os = "android")]
unsafe fn resolve_vao_procs(state: &mut BlitState, context_major: i32) {
    if state.vao_procs_resolved {
        return;
    }
    state.vao_procs_resolved = true;
    if context_major >= 3 {
        let gen = eglGetProcAddress(c"glGenVertexArrays".as_ptr().cast());
        let bind = eglGetProcAddress(c"glBindVertexArray".as_ptr().cast());
        let del = eglGetProcAddress(c"glDeleteVertexArrays".as_ptr().cast());
        if !gen.is_null() && !bind.is_null() && !del.is_null() {
            state.gl_gen_vaos = Some(std::mem::transmute::<*mut c_void, GlGenVertexArraysFn>(gen));
            state.gl_bind_vao = Some(std::mem::transmute::<*mut c_void, GlBindVertexArrayFn>(
                bind,
            ));
            state.gl_delete_vaos = Some(
                std::mem::transmute::<*mut c_void, GlDeleteVertexArraysFn>(del),
            );
        }
    }
}

#[cfg(target_os = "android")]
unsafe fn compile_shader(shader_type: u32, source: &std::ffi::CStr) -> Option<u32> {
    let shader = glCreateShader(shader_type);
    if shader == 0 {
        return None;
    }
    let ptr = source.as_ptr();
    glShaderSource(shader, 1, &ptr, std::ptr::null());
    glCompileShader(shader);
    let mut ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &mut ok);
    if ok == 0 {
        let mut buf = [0u8; 256];
        let mut len = 0;
        glGetShaderInfoLog(shader, buf.len() as i32, &mut len, buf.as_mut_ptr().cast());
        let msg = String::from_utf8_lossy(&buf[..(len.max(0) as usize).min(buf.len())]);
        nlog(&format!("BLIT: shader 编译失败: {msg}"));
        glDeleteShader(shader);
        return None;
    }
    Some(shader)
}

#[cfg(target_os = "android")]
unsafe fn ensure_program_and_geometry(state: &mut BlitState) -> bool {
    if state.program != 0 && state.vbo != 0 {
        return true;
    }

    let vs_src = c"attribute vec2 aPos;
attribute vec2 aTexCoord;
uniform mat4 uTransform;
varying vec2 vTexCoord;
void main() {
    gl_Position = uTransform * vec4(aPos, 0.0, 1.0);
    vTexCoord = aTexCoord;
}";
    let fs_src = c"precision mediump float;
uniform sampler2D uTexture;
varying vec2 vTexCoord;
void main() {
    gl_FragColor = texture2D(uTexture, vTexCoord);
}";

    let Some(vs) = compile_shader(GL_VERTEX_SHADER, vs_src) else {
        return false;
    };
    let Some(fs) = compile_shader(GL_FRAGMENT_SHADER, fs_src) else {
        glDeleteShader(vs);
        return false;
    };
    let program = glCreateProgram();
    if program == 0 {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return false;
    }
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glBindAttribLocation(program, 0, c"aPos".as_ptr().cast());
    glBindAttribLocation(program, 1, c"aTexCoord".as_ptr().cast());
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);

    let mut linked = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &mut linked);
    if linked == 0 {
        glDeleteProgram(program);
        nlog("BLIT: shader program 链接失败");
        return false;
    }

    let pos_loc = glGetAttribLocation(program, c"aPos".as_ptr().cast());
    let tex_loc = glGetAttribLocation(program, c"aTexCoord".as_ptr().cast());
    let matrix_loc = glGetUniformLocation(program, c"uTransform".as_ptr().cast());
    let sampler_loc = glGetUniformLocation(program, c"uTexture".as_ptr().cast());

    let mut vbo = 0u32;
    glGenBuffers(1, &mut vbo);
    if vbo == 0 || pos_loc < 0 || tex_loc < 0 || matrix_loc < 0 || sampler_loc < 0 {
        if vbo != 0 {
            glDeleteBuffers(1, &vbo);
        }
        glDeleteProgram(program);
        nlog("BLIT: 获取 uniform/attrib 或创建 VBO 失败");
        return false;
    }

    #[rustfmt::skip]
    let quad_verts: [f32; 16] = [
        -1.0, -1.0, 0.0, 0.0,
         1.0, -1.0, 1.0, 0.0,
        -1.0,  1.0, 0.0, 1.0,
         1.0,  1.0, 1.0, 1.0,
    ];

    let mut vao = 0u32;
    if let (Some(gen_vao), Some(bind_vao)) = (state.gl_gen_vaos, state.gl_bind_vao) {
        gen_vao(1, &mut vao);
        if vao != 0 {
            bind_vao(vao);
        }
    }

    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(
        GL_ARRAY_BUFFER,
        std::mem::size_of_val(&quad_verts) as isize,
        quad_verts.as_ptr().cast(),
        GL_STATIC_DRAW,
    );
    if vao != 0 {
        let stride = (4 * std::mem::size_of::<f32>()) as i32;
        glEnableVertexAttribArray(pos_loc as u32);
        glVertexAttribPointer(
            pos_loc as u32,
            2,
            GL_FLOAT,
            GL_FALSE,
            stride,
            std::ptr::null(),
        );
        glEnableVertexAttribArray(tex_loc as u32);
        glVertexAttribPointer(
            tex_loc as u32,
            2,
            GL_FLOAT,
            GL_FALSE,
            stride,
            (2 * std::mem::size_of::<f32>()) as *const c_void,
        );
    }

    state.program = program;
    state.vbo = vbo;
    state.vao = vao;
    state.pos_loc = pos_loc;
    state.tex_loc = tex_loc;
    state.matrix_loc = matrix_loc;
    state.sampler_loc = sampler_loc;

    ensure_ambient_program(state);
    true
}

#[cfg(target_os = "android")]
unsafe fn link_quad_program(
    vs_src: &std::ffi::CStr,
    fs_src: &std::ffi::CStr,
    tag: &str,
) -> Option<u32> {
    let vs = compile_shader(GL_VERTEX_SHADER, vs_src)?;
    let Some(fs) = compile_shader(GL_FRAGMENT_SHADER, fs_src) else {
        glDeleteShader(vs);
        return None;
    };
    let program = glCreateProgram();
    if program == 0 {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return None;
    }
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glBindAttribLocation(program, 0, c"aPos".as_ptr().cast());
    glBindAttribLocation(program, 1, c"aTexCoord".as_ptr().cast());
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);

    let mut linked = 0;
    glGetProgramiv(program, GL_LINK_STATUS, &mut linked);
    if linked == 0 {
        glDeleteProgram(program);
        nlog(&format!("BLIT: {tag} shader program 链接失败"));
        return None;
    }
    Some(program)
}

#[cfg(target_os = "android")]
unsafe fn ensure_ambient_program(state: &mut BlitState) {
    let vs_src = c"attribute vec2 aPos;
attribute vec2 aTexCoord;
varying vec2 vTexCoord;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
    vTexCoord = aTexCoord;
}";

    if state.downsample_program == 0 {
        let ds_fs_src = c"precision mediump float;
uniform sampler2D uTexture;
uniform vec2 uOffset;
varying vec2 vTexCoord;
void main() {
    vec3 c = texture2D(uTexture, clamp(vTexCoord + vec2(-uOffset.x, -uOffset.y), 0.0, 1.0)).rgb;
    c += texture2D(uTexture, clamp(vTexCoord + vec2( uOffset.x, -uOffset.y), 0.0, 1.0)).rgb;
    c += texture2D(uTexture, clamp(vTexCoord + vec2(-uOffset.x,  uOffset.y), 0.0, 1.0)).rgb;
    c += texture2D(uTexture, clamp(vTexCoord + vec2( uOffset.x,  uOffset.y), 0.0, 1.0)).rgb;
    gl_FragColor = vec4(c * 0.25, 1.0);
}";
        if let Some(program) = link_quad_program(vs_src, ds_fs_src, "downsample") {
            let pos_loc = glGetAttribLocation(program, c"aPos".as_ptr().cast());
            let tex_loc = glGetAttribLocation(program, c"aTexCoord".as_ptr().cast());
            let sampler_loc = glGetUniformLocation(program, c"uTexture".as_ptr().cast());
            let offset_loc = glGetUniformLocation(program, c"uOffset".as_ptr().cast());
            if pos_loc >= 0 && tex_loc >= 0 && sampler_loc >= 0 && offset_loc >= 0 {
                state.downsample_program = program;
                state.downsample_pos_loc = pos_loc;
                state.downsample_tex_loc = tex_loc;
                state.downsample_sampler_loc = sampler_loc;
                state.downsample_offset_loc = offset_loc;
            } else {
                glDeleteProgram(program);
                nlog("BLIT: downsample shader 获取 uniform/attrib 失败");
            }
        }
    }

    if state.blend_program == 0 {
        let blend_fs_src = c"precision mediump float;
uniform sampler2D uTexture;
uniform sampler2D uPrevTexture;
uniform vec2 uOffset;
uniform float uAlpha;
varying vec2 vTexCoord;
void main() {
    vec3 curr = texture2D(uTexture, clamp(vTexCoord + vec2(-uOffset.x, -uOffset.y), 0.0, 1.0)).rgb;
    curr += texture2D(uTexture, clamp(vTexCoord + vec2( uOffset.x, -uOffset.y), 0.0, 1.0)).rgb;
    curr += texture2D(uTexture, clamp(vTexCoord + vec2(-uOffset.x,  uOffset.y), 0.0, 1.0)).rgb;
    curr += texture2D(uTexture, clamp(vTexCoord + vec2( uOffset.x,  uOffset.y), 0.0, 1.0)).rgb;
    curr *= 0.25;
    vec3 prev = texture2D(uPrevTexture, vTexCoord).rgb;
    gl_FragColor = vec4(clamp(mix(prev, curr, uAlpha), 0.0, 1.0), 1.0);
}";
        if let Some(program) = link_quad_program(vs_src, blend_fs_src, "ambient_blend") {
            let pos_loc = glGetAttribLocation(program, c"aPos".as_ptr().cast());
            let tex_loc = glGetAttribLocation(program, c"aTexCoord".as_ptr().cast());
            let sampler_loc = glGetUniformLocation(program, c"uTexture".as_ptr().cast());
            let prev_loc = glGetUniformLocation(program, c"uPrevTexture".as_ptr().cast());
            let offset_loc = glGetUniformLocation(program, c"uOffset".as_ptr().cast());
            let alpha_loc = glGetUniformLocation(program, c"uAlpha".as_ptr().cast());
            if pos_loc >= 0
                && tex_loc >= 0
                && sampler_loc >= 0
                && prev_loc >= 0
                && offset_loc >= 0
                && alpha_loc >= 0
            {
                state.blend_program = program;
                state.blend_pos_loc = pos_loc;
                state.blend_tex_loc = tex_loc;
                state.blend_sampler_loc = sampler_loc;
                state.blend_prev_loc = prev_loc;
                state.blend_offset_loc = offset_loc;
                state.blend_alpha_loc = alpha_loc;
            } else {
                glDeleteProgram(program);
                nlog("BLIT: ambient_blend shader 获取 uniform/attrib 失败");
            }
        }
    }

    if state.ambient_program == 0 {
        let amb_fs_src = c"precision mediump float;
uniform sampler2D uTexture;
uniform sampler2D uPrevTexture;
uniform float uMix;
varying vec2 vTexCoord;
void main() {
    vec2 t = vTexCoord * 2.0 - 0.5;
    vec2 f = fract(t);
    vec2 smoothUv = clamp((floor(t) + f * f * (3.0 - 2.0 * f) + 0.5) / 2.0, 0.0, 1.0);
    vec3 prevRgb = texture2D(uPrevTexture, smoothUv).rgb;
    vec3 currRgb = texture2D(uTexture, smoothUv).rgb;
    float w = uMix * uMix * (3.0 - 2.0 * uMix);
    vec3 rgb = mix(prevRgb, currRgb, w);
    float luma = dot(rgb, vec3(0.299, 0.587, 0.114));
    rgb = mix(vec3(luma), rgb, 1.25);
    vec2 centered = (vTexCoord - 0.5) * 2.0;
    float dist = clamp(length(centered) * 0.78, 0.0, 1.0);
    float brightness = mix(0.36, 0.04, pow(dist, 1.4));
    rgb = clamp(rgb * brightness, 0.0, 0.32);
    gl_FragColor = vec4(rgb, 1.0);
}";
        if let Some(program) = link_quad_program(vs_src, amb_fs_src, "ambient") {
            let pos_loc = glGetAttribLocation(program, c"aPos".as_ptr().cast());
            let tex_loc = glGetAttribLocation(program, c"aTexCoord".as_ptr().cast());
            let sampler_loc = glGetUniformLocation(program, c"uTexture".as_ptr().cast());
            let prev_loc = glGetUniformLocation(program, c"uPrevTexture".as_ptr().cast());
            let mix_loc = glGetUniformLocation(program, c"uMix".as_ptr().cast());
            if pos_loc >= 0 && tex_loc >= 0 && sampler_loc >= 0 && prev_loc >= 0 && mix_loc >= 0 {
                state.ambient_program = program;
                state.ambient_pos_loc = pos_loc;
                state.ambient_tex_loc = tex_loc;
                state.ambient_sampler_loc = sampler_loc;
                state.ambient_prev_loc = prev_loc;
                state.ambient_mix_loc = mix_loc;
            } else {
                glDeleteProgram(program);
                nlog("BLIT: ambient shader 获取 uniform/attrib 失败");
            }
        }
    }
}

#[cfg(target_os = "android")]
unsafe fn ensure_ambient_targets(state: &mut BlitState) -> bool {
    if state.ambient_mid_fbo != 0
        && state.ambient_mid_tex != 0
        && state.ambient_smooth_fbo[0] != 0
        && state.ambient_smooth_tex[0] != 0
        && state.ambient_smooth_fbo[1] != 0
        && state.ambient_smooth_tex[1] != 0
    {
        return true;
    }
    if state.ambient_mid_fbo != 0 {
        glDeleteFramebuffers(1, &state.ambient_mid_fbo);
        state.ambient_mid_fbo = 0;
    }
    if state.ambient_mid_tex != 0 {
        glDeleteTextures(1, &state.ambient_mid_tex);
        state.ambient_mid_tex = 0;
    }
    for i in 0..2 {
        if state.ambient_smooth_fbo[i] != 0 {
            glDeleteFramebuffers(1, &state.ambient_smooth_fbo[i]);
            state.ambient_smooth_fbo[i] = 0;
        }
        if state.ambient_smooth_tex[i] != 0 {
            glDeleteTextures(1, &state.ambient_smooth_tex[i]);
            state.ambient_smooth_tex[i] = 0;
        }
    }
    let Some((mid_fbo, mid_tex)) = allocate_offscreen_fbo(
        AMBIENT_MID_SIZE,
        AMBIENT_MID_SIZE,
        GL_RGBA8,
        GL_UNSIGNED_BYTE,
    ) else {
        return false;
    };
    let Some((s0_fbo, s0_tex)) = allocate_offscreen_fbo(
        AMBIENT_SMALL_SIZE,
        AMBIENT_SMALL_SIZE,
        GL_RGBA8,
        GL_UNSIGNED_BYTE,
    ) else {
        glDeleteFramebuffers(1, &mid_fbo);
        glDeleteTextures(1, &mid_tex);
        return false;
    };
    let Some((s1_fbo, s1_tex)) = allocate_offscreen_fbo(
        AMBIENT_SMALL_SIZE,
        AMBIENT_SMALL_SIZE,
        GL_RGBA8,
        GL_UNSIGNED_BYTE,
    ) else {
        glDeleteFramebuffers(1, &mid_fbo);
        glDeleteTextures(1, &mid_tex);
        glDeleteFramebuffers(1, &s0_fbo);
        glDeleteTextures(1, &s0_tex);
        return false;
    };
    state.ambient_mid_fbo = mid_fbo;
    state.ambient_mid_tex = mid_tex;
    state.ambient_smooth_fbo = [s0_fbo, s1_fbo];
    state.ambient_smooth_tex = [s0_tex, s1_tex];
    state.ambient_smooth_idx = 0;
    state.ambient_valid = false;
    state.last_ambient_update_ms = 0;
    true
}

#[cfg(target_os = "android")]
unsafe fn update_ambient_pyramid(state: &mut BlitState, has_new_frame: bool) {
    if state.downsample_program == 0 || state.blend_program == 0 || !ensure_ambient_targets(state) {
        return;
    }
    let now_ms = crate::monotonic_ms() as i64;
    if state.ambient_valid
        && (!has_new_frame || now_ms - state.last_ambient_update_ms < AMBIENT_KEYFRAME_INTERVAL_MS)
    {
        return;
    }
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);

    // Pass A: Full video FBO -> 16x16
    glUseProgram(state.downsample_program);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, state.tex);
    glUniform1i(state.downsample_sampler_loc, 0);
    glUniform2f(state.downsample_offset_loc, 0.03125, 0.03125);
    glBindFramebuffer(GL_FRAMEBUFFER, state.ambient_mid_fbo);
    glViewport(0, 0, AMBIENT_MID_SIZE, AMBIENT_MID_SIZE);
    draw_bound_quad(state, state.downsample_pos_loc, state.downsample_tex_loc);

    // Pass B: 16x16 -> 2x2 keyframe
    glUseProgram(state.blend_program);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, state.ambient_mid_tex);
    glUniform1i(state.blend_sampler_loc, 0);
    glUniform2f(state.blend_offset_loc, 0.125, 0.125);
    glViewport(0, 0, AMBIENT_SMALL_SIZE, AMBIENT_SMALL_SIZE);

    if !state.ambient_valid {
        // Seed both ping-pong buffers with the initial frame so prev == curr on frame 0
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, state.ambient_smooth_tex[0]);
        glUniform1i(state.blend_prev_loc, 1);
        glUniform1f(state.blend_alpha_loc, 1.0);
        for i in 0..2 {
            glBindFramebuffer(GL_FRAMEBUFFER, state.ambient_smooth_fbo[i]);
            draw_bound_quad(state, state.blend_pos_loc, state.blend_tex_loc);
        }
        state.ambient_smooth_idx = 0;
    } else {
        let curr_idx = state.ambient_smooth_idx;
        let next_idx = 1 - curr_idx;
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, state.ambient_smooth_tex[curr_idx]);
        glUniform1i(state.blend_prev_loc, 1);
        glUniform1f(state.blend_alpha_loc, AMBIENT_KEYFRAME_BLEND);
        glBindFramebuffer(GL_FRAMEBUFFER, state.ambient_smooth_fbo[next_idx]);
        draw_bound_quad(state, state.blend_pos_loc, state.blend_tex_loc);
        state.ambient_smooth_idx = next_idx;
    }

    state.ambient_valid = true;
    state.last_ambient_update_ms = now_ms;
}

#[cfg(target_os = "android")]
unsafe fn allocate_offscreen_fbo(
    w: i32,
    h: i32,
    internal_format: i32,
    tex_type: u32,
) -> Option<(u32, u32)> {
    let mut tex = 0u32;
    let mut fbo = 0u32;
    glGenTextures(1, &mut tex);
    glGenFramebuffers(1, &mut fbo);
    if tex == 0 || fbo == 0 {
        if fbo != 0 {
            glDeleteFramebuffers(1, &fbo);
        }
        if tex != 0 {
            glDeleteTextures(1, &tex);
        }
        return None;
    }
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(
        GL_TEXTURE_2D,
        0,
        internal_format,
        w,
        h,
        0,
        GL_RGBA,
        tex_type,
        std::ptr::null(),
    );
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
    if glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteFramebuffers(1, &fbo);
        glDeleteTextures(1, &tex);
        return None;
    }
    Some((fbo, tex))
}

#[cfg(target_os = "android")]
unsafe fn ensure_offscreen_target(state: &mut BlitState, w: i32, h: i32, prefer_hdr: bool) -> bool {
    let target_spec = OffscreenSpec {
        width: w,
        height: h,
        prefer_hdr,
    };
    if state.fbo != 0 && state.tex != 0 && state.spec == Some(target_spec) {
        return true;
    }

    if state.fbo != 0 {
        glDeleteFramebuffers(1, &state.fbo);
        state.fbo = 0;
    }
    if state.tex != 0 {
        glDeleteTextures(1, &state.tex);
        state.tex = 0;
    }
    state.spec = None;
    state.valid = false;
    state.ambient_valid = false;
    state.last_ambient_update_ms = 0;
    state.internal_format = 0;

    let allocated = if prefer_hdr {
        allocate_offscreen_fbo(w, h, GL_RGB10_A2, GL_UNSIGNED_INT_2_10_10_10_REV)
            .map(|(f, t)| (f, t, GL_RGB10_A2))
            .or_else(|| {
                allocate_offscreen_fbo(w, h, GL_RGBA8, GL_UNSIGNED_BYTE)
                    .map(|(f, t)| (f, t, GL_RGBA8))
            })
    } else {
        allocate_offscreen_fbo(w, h, GL_RGBA8, GL_UNSIGNED_BYTE).map(|(f, t)| (f, t, GL_RGBA8))
    };

    let Some((fbo, tex, fmt)) = allocated else {
        nlog(&format!(
            "BLIT: 创建离屏 FBO 失败 ({w}x{h}, hdr={prefer_hdr})"
        ));
        return false;
    };

    state.fbo = fbo;
    state.tex = tex;
    state.internal_format = fmt;
    state.spec = Some(target_spec);
    true
}

/// Outcome of the hybrid `gpu-next` offscreen + quad blit draw pass.
#[cfg(target_os = "android")]
pub struct BlitDrawResult {
    pub mpv_rendered: bool,
}

/// Parameters for one hybrid `gpu-next` offscreen render + transformed quad blit pass.
#[cfg(target_os = "android")]
pub struct BlitDrawParams<'a> {
    pub offscreen_spec: OffscreenSpec,
    pub viewport_width: i32,
    pub viewport_height: i32,
    pub has_new_mpv_frame: bool,
    pub matrix: &'a [f32; 16],
    pub ambient_mode: bool,
    pub context_major: i32,
}

/// Renders into the offscreen FBO when needed (new frame or cold cache) and blits onto `FBO 0`
/// using `params.matrix` without disturbing `libplacebo` GL state.
///
/// Returns `None` if offscreen allocation or `mpv_render_context_render` failed so the caller can
/// skip `eglSwapBuffers` and preserve the previous frame cleanly (zero black flash).
///
/// # Safety
/// Must be called on the render thread with a current GL context and valid `mpv_render_ctx`.
#[cfg(target_os = "android")]
pub unsafe fn render_and_blit_transformed(
    api: &crate::mpv::MpvApi,
    mpv_render_ctx: *mut c_void,
    params: BlitDrawParams<'_>,
) -> Option<BlitDrawResult> {
    let off_w = params.offscreen_spec.width;
    let off_h = params.offscreen_spec.height;
    let prefer_hdr = params.offscreen_spec.prefer_hdr;
    let view_w = params.viewport_width;
    let view_h = params.viewport_height;
    let Ok(mut state) = BLIT_STATE.lock() else {
        return None;
    };
    resolve_vao_procs(&mut state, params.context_major);
    let saved = SavedGlState::capture(state.gl_bind_vao);

    if !ensure_program_and_geometry(&mut state)
        || !ensure_offscreen_target(&mut state, off_w, off_h, prefer_hdr)
    {
        saved.restore();
        return None;
    }

    let needs_mpv_render = params.has_new_mpv_frame || !state.valid;
    if needs_mpv_render {
        let offscreen_fbo = crate::mpv::MpvOpenGLFbo {
            fbo: state.fbo as std::ffi::c_int,
            w: off_w,
            h: off_h,
            internal_format: state.internal_format,
        };
        let flip: std::ffi::c_int = 1;
        let block_for_target: std::ffi::c_int = 0;
        let mut render_params = [
            crate::mpv::MpvRenderParam {
                param_type: crate::mpv::MPV_RENDER_PARAM_OPENGL_FBO,
                data: &offscreen_fbo as *const _ as *mut c_void,
            },
            crate::mpv::MpvRenderParam {
                param_type: crate::mpv::MPV_RENDER_PARAM_FLIP_Y,
                data: &flip as *const _ as *mut c_void,
            },
            crate::mpv::MpvRenderParam {
                param_type: crate::mpv::MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                data: &block_for_target as *const _ as *mut c_void,
            },
            crate::mpv::MpvRenderParam {
                param_type: 0,
                data: std::ptr::null_mut(),
            },
        ];

        // Restore GL state before handing control back to libplacebo so it sees clean bindings.
        saved.restore();
        let rc = (api.mpv_render_context_render)(mpv_render_ctx, render_params.as_mut_ptr());
        if rc != crate::mpv::MPV_ERROR_SUCCESS {
            nlog(&format!(
                "BLIT: 离屏 mpv_render_context_render 失败 rc={rc}"
            ));
            return None;
        }
        state.valid = true;
        // Re-capture after mpv_render_context_render so we restore libplacebo's latest bindings.
        let after_mpv = SavedGlState::capture(state.gl_bind_vao);
        if params.ambient_mode {
            update_ambient_pyramid(&mut state, true);
        }
        draw_quad_to_fbo0(&state, view_w, view_h, params.matrix, params.ambient_mode);
        after_mpv.restore();
        return Some(BlitDrawResult { mpv_rendered: true });
    }

    if params.ambient_mode {
        update_ambient_pyramid(&mut state, false);
    }
    draw_quad_to_fbo0(&state, view_w, view_h, params.matrix, params.ambient_mode);
    saved.restore();
    Some(BlitDrawResult {
        mpv_rendered: false,
    })
}

#[cfg(target_os = "android")]
unsafe fn draw_bound_quad(state: &BlitState, pos_loc: i32, tex_loc: i32) {
    if state.vao != 0 {
        if let Some(bind_vao) = state.gl_bind_vao {
            bind_vao(state.vao);
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    } else {
        glBindBuffer(GL_ARRAY_BUFFER, state.vbo);
        let stride = (4 * std::mem::size_of::<f32>()) as i32;
        glEnableVertexAttribArray(pos_loc as u32);
        glVertexAttribPointer(
            pos_loc as u32,
            2,
            GL_FLOAT,
            GL_FALSE,
            stride,
            std::ptr::null(),
        );
        glEnableVertexAttribArray(tex_loc as u32);
        glVertexAttribPointer(
            tex_loc as u32,
            2,
            GL_FLOAT,
            GL_FALSE,
            stride,
            (2 * std::mem::size_of::<f32>()) as *const c_void,
        );
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray(pos_loc as u32);
        glDisableVertexAttribArray(tex_loc as u32);
    }
}

#[cfg(target_os = "android")]
unsafe fn draw_quad_to_fbo0(
    state: &BlitState,
    w: i32,
    h: i32,
    matrix: &[f32; 16],
    ambient_mode: bool,
) {
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, w, h);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glClearColor(0.0, 0.0, 0.0, 1.0);
    glClear(GL_COLOR_BUFFER_BIT);

    glActiveTexture(GL_TEXTURE0);

    let curr_ambient_tex = state.ambient_smooth_tex[state.ambient_smooth_idx];
    let prev_ambient_tex = state.ambient_smooth_tex[1 - state.ambient_smooth_idx];
    if ambient_mode
        && state.ambient_program != 0
        && curr_ambient_tex != 0
        && prev_ambient_tex != 0
        && state.ambient_valid
    {
        let elapsed_ms = (crate::monotonic_ms() as i64 - state.last_ambient_update_ms).max(0);
        let mix_t = (elapsed_ms as f32 / AMBIENT_KEYFRAME_INTERVAL_MS as f32).clamp(0.0, 1.0);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, curr_ambient_tex);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, prev_ambient_tex);
        glUseProgram(state.ambient_program);
        glUniform1i(state.ambient_sampler_loc, 0);
        glUniform1i(state.ambient_prev_loc, 1);
        glUniform1f(state.ambient_mix_loc, mix_t);
        draw_bound_quad(state, state.ambient_pos_loc, state.ambient_tex_loc);
        glActiveTexture(GL_TEXTURE0);
    }

    glBindTexture(GL_TEXTURE_2D, state.tex);
    glUseProgram(state.program);
    glUniform1i(state.sampler_loc, 0);
    glUniformMatrix4fv(state.matrix_loc, 1, GL_FALSE, matrix.as_ptr());
    draw_bound_quad(state, state.pos_loc, state.tex_loc);
}

#[cfg(test)]
mod tests {
    use super::{compute_fit_matrix, compute_offscreen_dimensions, OffscreenSpec};

    #[test]
    fn offscreen_spec_matches_identical_dimensions_and_hdr_only() {
        let spec = OffscreenSpec {
            width: 1920,
            height: 1080,
            prefer_hdr: false,
        };
        assert!(spec.matches(1920, 1080, false));
        assert!(!spec.matches(1280, 720, false));
        assert!(!spec.matches(1920, 1080, true));
    }

    #[test]
    fn compute_offscreen_dimensions_preserves_video_aspect_across_orientations() {
        // 9:16 portrait video on 1272x2772 screen fills width cleanly without black bars.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 720, 1280, 0),
            (1272, 2261)
        );
        // 16:9 landscape video on 1272x2772 portrait screen picks 90-deg fitted res so rotation stays sharp.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1920, 1080, 0),
            (2261, 1272)
        );
        // Square video picks symmetric tight box.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1080, 1080, 0),
            (1272, 1272)
        );
        // Unknown geometry falls back to surface dimensions.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 0, 0, 0),
            (1272, 2772)
        );
    }

    #[test]
    fn compute_offscreen_dimensions_applies_rotate_before_fitting() {
        // Portrait clip reported in coded orientation (dwidth=1920, dheight=1080, rotate=90)
        // must allocate a portrait texture, matching the Kotlin content box (9:16).
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1920, 1080, 90),
            (1272, 2261)
        );
        // 270 deg behaves like 90 deg.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1920, 1080, 270),
            (1272, 2261)
        );
        // 180 deg is not a quarter turn: coded orientation already matches the display.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1920, 1080, 180),
            (2261, 1272)
        );
        // Landscape clip rotated upright on a portrait screen stays 16:9 after the swap.
        assert_eq!(
            compute_offscreen_dimensions(1272, 2772, 1080, 1920, 90),
            (2261, 1272)
        );
    }

    #[test]
    fn compute_fit_matrix_preserves_aspect_ratio() {
        // 9:16 portrait video in 16:9 landscape screen -> pillarbox (sx < 1, sy == 1)
        let pillar = compute_fit_matrix(1920, 1080, 720, 1280);
        assert!((pillar[0] - (9.0 / 16.0) / (16.0 / 9.0)).abs() < 1e-4);
        assert!((pillar[5] - 1.0).abs() < 1e-4);

        // 16:9 landscape video in 9:16 portrait screen -> letterbox (sx == 1, sy < 1)
        let letter = compute_fit_matrix(1080, 1920, 1920, 1080);
        assert!((letter[0] - 1.0).abs() < 1e-4);
        assert!((letter[5] - (9.0 / 16.0) / (16.0 / 9.0)).abs() < 1e-4);

        // Equal aspect -> identity
        let eq = compute_fit_matrix(1920, 1080, 1280, 720);
        assert!((eq[0] - 1.0).abs() < 1e-4);
        assert!((eq[5] - 1.0).abs() < 1e-4);
    }
}
