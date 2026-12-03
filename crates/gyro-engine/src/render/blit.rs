//! 离屏 FBO 纹理管理与 GLES 着色器四边形渲染管线 (BlitPipeline)
//!
//! 在视频手势缩放/旋转期间，承接 mpv 渲染输出，并通过变换矩阵将四边形绘制到窗口 Surface (FBO 0)。

#![cfg_attr(not(target_os = "android"), allow(dead_code, unused_variables))]

#[cfg(target_os = "android")]
use super::types::*;
#[cfg(target_os = "android")]
use crate::nlog;
#[cfg(target_os = "android")]
use std::ffi::CString;

pub const MAX_OFFSCREEN_FBO_DIM: i32 = 3840;

pub fn compute_offscreen_fbo_size(
    surface_w: i32,
    surface_h: i32,
    dwidth: i64,
    dheight: i64,
    rotate: i64,
) -> (i32, i32) {
    if dwidth <= 0 || dheight <= 0 {
        return (surface_w.max(1), surface_h.max(1));
    }
    let (vid_w, vid_h) = if rotate % 180 != 0 {
        (dheight as f64, dwidth as f64)
    } else {
        (dwidth as f64, dheight as f64)
    };
    let vid_long = vid_w.max(vid_h);
    let surface_long = surface_w.max(surface_h).max(1) as f64;
    let target_long = vid_long.max(surface_long).min(MAX_OFFSCREEN_FBO_DIM as f64);
    let scale = target_long / vid_long;
    (
        (vid_w * scale).round().max(1.0) as i32,
        (vid_h * scale).round().max(1.0) as i32,
    )
}

pub struct BlitPipeline {
    #[cfg(target_os = "android")]
    fbo: u32,
    #[cfg(target_os = "android")]
    texture: u32,
    #[cfg(target_os = "android")]
    width: i32,
    #[cfg(target_os = "android")]
    height: i32,
    #[cfg(target_os = "android")]
    hdr_requested: bool,
    #[cfg(target_os = "android")]
    is_hdr: bool,
    #[cfg(target_os = "android")]
    has_valid_frame: bool,
    #[cfg(target_os = "android")]
    vbo: u32,
    #[cfg(target_os = "android")]
    bind_vao_fn: Option<unsafe extern "C" fn(u32)>,
    #[cfg(target_os = "android")]
    bind_vao_resolved: bool,
    #[cfg(target_os = "android")]
    program: u32,
    #[cfg(target_os = "android")]
    a_position_loc: i32,
    #[cfg(target_os = "android")]
    a_texcoord_loc: i32,
    #[cfg(target_os = "android")]
    u_matrix_loc: i32,
    #[cfg(target_os = "android")]
    u_texture_loc: i32,
}

impl Default for BlitPipeline {
    fn default() -> Self {
        Self::new()
    }
}

impl BlitPipeline {
    #[cfg(target_os = "android")]
    const QUAD_VERTICES: [f32; 16] = [
        -1.0, -1.0, 0.0, 0.0, 1.0, -1.0, 1.0, 0.0, -1.0, 1.0, 0.0, 1.0, 1.0, 1.0, 1.0, 1.0,
    ];

    pub const fn new() -> Self {
        Self {
            #[cfg(target_os = "android")]
            fbo: 0,
            #[cfg(target_os = "android")]
            texture: 0,
            #[cfg(target_os = "android")]
            width: 0,
            #[cfg(target_os = "android")]
            height: 0,
            #[cfg(target_os = "android")]
            hdr_requested: false,
            #[cfg(target_os = "android")]
            is_hdr: false,
            #[cfg(target_os = "android")]
            has_valid_frame: false,
            #[cfg(target_os = "android")]
            vbo: 0,
            #[cfg(target_os = "android")]
            bind_vao_fn: None,
            #[cfg(target_os = "android")]
            bind_vao_resolved: false,
            #[cfg(target_os = "android")]
            program: 0,
            #[cfg(target_os = "android")]
            a_position_loc: -1,
            #[cfg(target_os = "android")]
            a_texcoord_loc: -1,
            #[cfg(target_os = "android")]
            u_matrix_loc: -1,
            #[cfg(target_os = "android")]
            u_texture_loc: -1,
        }
    }

    #[cfg(target_os = "android")]
    pub fn fbo(&self) -> u32 {
        self.fbo
    }

    #[cfg(not(target_os = "android"))]
    pub fn fbo(&self) -> u32 {
        0
    }

    #[cfg(target_os = "android")]
    pub fn fbo_internal_format(&self) -> i32 {
        if self.is_hdr {
            GL_RGB10_A2
        } else {
            GL_RGBA8
        }
    }

    #[cfg(not(target_os = "android"))]
    pub fn fbo_internal_format(&self) -> i32 {
        0x8058
    }

    #[cfg(target_os = "android")]
    pub fn has_valid_frame(&self) -> bool {
        self.has_valid_frame
    }

    #[cfg(not(target_os = "android"))]
    pub fn has_valid_frame(&self) -> bool {
        false
    }

    #[cfg(target_os = "android")]
    pub fn mark_frame_valid(&mut self) {
        self.has_valid_frame = true;
    }

    #[cfg(not(target_os = "android"))]
    pub fn mark_frame_valid(&mut self) {}

    #[cfg(target_os = "android")]
    pub fn invalidate_frame(&mut self) {
        self.has_valid_frame = false;
    }

    #[cfg(not(target_os = "android"))]
    pub fn invalidate_frame(&mut self) {}

    #[cfg(target_os = "android")]
    pub fn texture(&self) -> u32 {
        self.texture
    }

    #[cfg(target_os = "android")]
    unsafe fn compile_shader(shader_type: u32, src: &str) -> Option<u32> {
        let shader = glCreateShader(shader_type);
        if shader == 0 {
            nlog("BlitPipeline: glCreateShader 失败");
            return None;
        }
        let c_str = match CString::new(src) {
            Ok(s) => s,
            Err(e) => {
                nlog(&format!("BlitPipeline: CString::new 失败: {e}"));
                glDeleteShader(shader);
                return None;
            }
        };
        let ptr = c_str.as_ptr();
        glShaderSource(shader, 1, &ptr, std::ptr::null());
        glCompileShader(shader);

        let mut status: i32 = 0;
        glGetShaderiv(shader, GL_COMPILE_STATUS, &mut status);
        if status == 0 {
            let mut log_len: i32 = 0;
            glGetShaderiv(shader, 0x8B84 /* GL_INFO_LOG_LENGTH */, &mut log_len);
            let mut log_buf = vec![0u8; (log_len.max(1)) as usize];
            glGetShaderInfoLog(
                shader,
                log_len,
                std::ptr::null_mut(),
                log_buf.as_mut_ptr() as *mut _,
            );
            nlog(&format!(
                "BlitPipeline: 着色器编译失败: {}",
                String::from_utf8_lossy(&log_buf)
            ));
            glDeleteShader(shader);
            return None;
        }
        Some(shader)
    }

    #[cfg(target_os = "android")]
    pub(crate) unsafe fn ensure_program(&mut self) -> bool {
        if !self.bind_vao_resolved {
            self.bind_vao_resolved = true;
            let proc_ptr = eglGetProcAddress(c"glBindVertexArray".as_ptr());
            if !proc_ptr.is_null() {
                self.bind_vao_fn = Some(std::mem::transmute::<
                    *mut std::ffi::c_void,
                    unsafe extern "C" fn(u32),
                >(proc_ptr));
            }
        }

        if self.program == 0 {
            const VS_SRC: &str = "\
attribute vec2 a_position;\n\
attribute vec2 a_texcoord;\n\
varying vec2 v_texcoord;\n\
uniform mat4 u_matrix;\n\
void main() {\n\
    gl_Position = u_matrix * vec4(a_position, 0.0, 1.0);\n\
    v_texcoord = a_texcoord;\n\
}\n";

            const FS_SRC: &str = "\
#ifdef GL_FRAGMENT_PRECISION_HIGH\n\
precision highp float;\n\
#else\n\
precision mediump float;\n\
#endif\n\
varying vec2 v_texcoord;\n\
uniform sampler2D u_texture;\n\
void main() {\n\
    gl_FragColor = texture2D(u_texture, v_texcoord);\n\
}\n";

            let vs = match Self::compile_shader(GL_VERTEX_SHADER, VS_SRC) {
                Some(s) => s,
                None => return false,
            };
            let fs = match Self::compile_shader(GL_FRAGMENT_SHADER, FS_SRC) {
                Some(s) => s,
                None => {
                    glDeleteShader(vs);
                    return false;
                }
            };

            let prog = glCreateProgram();
            if prog == 0 {
                glDeleteShader(vs);
                glDeleteShader(fs);
                nlog("BlitPipeline: glCreateProgram 失败");
                return false;
            }

            glAttachShader(prog, vs);
            glAttachShader(prog, fs);
            glLinkProgram(prog);

            let mut link_status: i32 = 0;
            glGetProgramiv(prog, GL_LINK_STATUS, &mut link_status);
            glDeleteShader(vs);
            glDeleteShader(fs);

            if link_status == 0 {
                let mut log_len: i32 = 0;
                glGetProgramiv(prog, 0x8B84, &mut log_len);
                let mut log_buf = vec![0u8; (log_len.max(1)) as usize];
                glGetProgramInfoLog(
                    prog,
                    log_len,
                    std::ptr::null_mut(),
                    log_buf.as_mut_ptr() as *mut _,
                );
                nlog(&format!(
                    "BlitPipeline: 程序链接失败: {}",
                    String::from_utf8_lossy(&log_buf)
                ));
                glDeleteProgram(prog);
                return false;
            }

            self.program = prog;
            let c_pos = CString::new("a_position").unwrap();
            let c_tex = CString::new("a_texcoord").unwrap();
            let c_mat = CString::new("u_matrix").unwrap();
            let c_sampler = CString::new("u_texture").unwrap();

            self.a_position_loc = glGetAttribLocation(prog, c_pos.as_ptr());
            self.a_texcoord_loc = glGetAttribLocation(prog, c_tex.as_ptr());
            self.u_matrix_loc = glGetUniformLocation(prog, c_mat.as_ptr());
            self.u_texture_loc = glGetUniformLocation(prog, c_sampler.as_ptr());

            nlog(&format!(
                "BlitPipeline: 着色器程序链接成功 (prog={}, pos={}, tex={}, mat={}, smp={})",
                self.program,
                self.a_position_loc,
                self.a_texcoord_loc,
                self.u_matrix_loc,
                self.u_texture_loc
            ));
        }

        if self.vbo == 0 {
            let mut vbo_id: u32 = 0;
            glGenBuffers(1, &mut vbo_id);
            if vbo_id != 0 {
                glBindBuffer(GL_ARRAY_BUFFER, vbo_id);
                glBufferData(
                    GL_ARRAY_BUFFER,
                    std::mem::size_of_val(&Self::QUAD_VERTICES) as isize,
                    Self::QUAD_VERTICES.as_ptr() as *const std::ffi::c_void,
                    GL_STATIC_DRAW,
                );
                glBindBuffer(GL_ARRAY_BUFFER, 0);
                self.vbo = vbo_id;
            }
        }

        true
    }

    /// Allocates or resizes the offscreen FBO and texture used by the blit pipeline.
    ///
    /// # Safety
    /// Must be called on the render thread with a current OpenGL ES context.
    #[cfg(target_os = "android")]
    pub unsafe fn ensure_resources(
        &mut self,
        w: i32,
        h: i32,
        prefer_hdr: bool,
        context_major: i32,
    ) -> bool {
        if !self.ensure_program() {
            return false;
        }

        if self.fbo != 0
            && self.texture != 0
            && self.width == w
            && self.height == h
            && self.hdr_requested == prefer_hdr
        {
            return true;
        }

        self.destroy_fbo();

        let mut tex: u32 = 0;
        glGenTextures(1, &mut tex);
        if tex == 0 {
            nlog("BlitPipeline: glGenTextures 失败");
            return false;
        }

        glBindTexture(GL_TEXTURE_2D, tex);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        // HDR 支持：GLES3 + prefer_hdr 时尝试 GL_RGB10_A2
        let use_hdr_fmt = prefer_hdr && context_major >= 3;
        let mut actual_hdr = use_hdr_fmt;
        if use_hdr_fmt {
            glTexImage2D(
                GL_TEXTURE_2D,
                0,
                GL_RGB10_A2,
                w,
                h,
                0,
                GL_RGBA,
                GL_UNSIGNED_INT_2_10_10_10_REV,
                std::ptr::null(),
            );
        } else {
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
        }

        let mut fbo_id: u32 = 0;
        glGenFramebuffers(1, &mut fbo_id);
        if fbo_id == 0 {
            glDeleteTextures(1, &tex);
            nlog("BlitPipeline: glGenFramebuffers 失败");
            return false;
        }

        glBindFramebuffer(GL_FRAMEBUFFER, fbo_id);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);

        let status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if status != GL_FRAMEBUFFER_COMPLETE {
            nlog(&format!(
                "BlitPipeline: FBO 不完整 status=0x{status:X}，回退到 SDR RGBA8"
            ));
            glDeleteFramebuffers(1, &fbo_id);
            glDeleteTextures(1, &tex);
            actual_hdr = false;

            // SDR RGBA 回退重试
            glGenTextures(1, &mut tex);
            glBindTexture(GL_TEXTURE_2D, tex);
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

            glGenFramebuffers(1, &mut fbo_id);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo_id);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);

            let retry_status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if retry_status != GL_FRAMEBUFFER_COMPLETE {
                nlog(&format!(
                    "BlitPipeline: FBO 回退仍失败 retry_status=0x{retry_status:X}"
                ));
                glDeleteFramebuffers(1, &fbo_id);
                glDeleteTextures(1, &tex);
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                return false;
            }
        }

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);

        self.fbo = fbo_id;
        self.texture = tex;
        self.width = w;
        self.height = h;
        self.hdr_requested = prefer_hdr;
        self.is_hdr = actual_hdr;
        self.has_valid_frame = false;

        nlog(&format!(
            "BlitPipeline: 创建离屏 FBO 成功 (fbo={}, tex={}, {w}x{h}, hdr={})",
            self.fbo, self.texture, self.is_hdr
        ));
        true
    }

    /// Draws the offscreen texture to the default framebuffer using `matrix`.
    ///
    /// # Safety
    /// Must be called on the render thread with a current OpenGL ES context.
    #[cfg(target_os = "android")]
    pub unsafe fn render_quad(&self, matrix: &[f32; 16], target_w: i32, target_h: i32) {
        if self.program == 0 || self.texture == 0 {
            return;
        }

        // 绑定窗口默认帧缓冲 (FBO 0) 并清理背景为纯黑
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, target_w, target_h);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);

        glClearColor(0.0, 0.0, 0.0, 1.0);
        glClear(GL_COLOR_BUFFER_BIT);

        glUseProgram(self.program);

        if let Some(bind_vao) = self.bind_vao_fn {
            bind_vao(0);
        }

        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, self.texture);
        if self.u_texture_loc >= 0 {
            glUniform1i(self.u_texture_loc, 0);
        }
        if self.u_matrix_loc >= 0 {
            glUniformMatrix4fv(self.u_matrix_loc, 1, GL_FALSE, matrix.as_ptr());
        }

        let stride = (4 * std::mem::size_of::<f32>()) as i32;
        let (pos_ptr, tex_ptr) = if self.vbo != 0 {
            glBindBuffer(GL_ARRAY_BUFFER, self.vbo);
            (
                std::ptr::null(),
                (2 * std::mem::size_of::<f32>()) as *const std::ffi::c_void,
            )
        } else {
            glBindBuffer(GL_ARRAY_BUFFER, 0);
            (
                Self::QUAD_VERTICES.as_ptr() as *const std::ffi::c_void,
                unsafe { Self::QUAD_VERTICES.as_ptr().add(2) } as *const std::ffi::c_void,
            )
        };

        if self.a_position_loc >= 0 {
            glEnableVertexAttribArray(self.a_position_loc as u32);
            glVertexAttribPointer(
                self.a_position_loc as u32,
                2,
                GL_FLOAT,
                GL_FALSE,
                stride,
                pos_ptr,
            );
        }
        if self.a_texcoord_loc >= 0 {
            glEnableVertexAttribArray(self.a_texcoord_loc as u32);
            glVertexAttribPointer(
                self.a_texcoord_loc as u32,
                2,
                GL_FLOAT,
                GL_FALSE,
                stride,
                tex_ptr,
            );
        }

        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        if self.a_position_loc >= 0 {
            glDisableVertexAttribArray(self.a_position_loc as u32);
        }
        if self.a_texcoord_loc >= 0 {
            glDisableVertexAttribArray(self.a_texcoord_loc as u32);
        }

        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        glUseProgram(0);
    }

    #[cfg(target_os = "android")]
    unsafe fn destroy_fbo(&mut self) {
        if self.fbo != 0 {
            glDeleteFramebuffers(1, &self.fbo);
            self.fbo = 0;
        }
        if self.texture != 0 {
            glDeleteTextures(1, &self.texture);
            self.texture = 0;
        }
        self.width = 0;
        self.height = 0;
        self.hdr_requested = false;
        self.is_hdr = false;
        self.has_valid_frame = false;
    }

    /// Releases the offscreen FBO, texture, VBO, and shader program.
    ///
    /// # Safety
    /// Must be called on the render thread with a current OpenGL ES context.
    #[cfg(target_os = "android")]
    pub unsafe fn destroy(&mut self) {
        self.destroy_fbo();
        if self.vbo != 0 {
            glDeleteBuffers(1, &self.vbo);
            self.vbo = 0;
        }
        if self.program != 0 {
            glDeleteProgram(self.program);
            self.program = 0;
            self.a_position_loc = -1;
            self.a_texcoord_loc = -1;
            self.u_matrix_loc = -1;
            self.u_texture_loc = -1;
        }
        nlog("BlitPipeline: OpenGL 资源已完全销毁");
    }

    #[cfg(not(target_os = "android"))]
    pub fn ensure_resources(
        &mut self,
        _w: i32,
        _h: i32,
        _prefer_hdr: bool,
        _context_major: i32,
    ) -> bool {
        true
    }

    #[cfg(not(target_os = "android"))]
    pub fn render_quad(&self, _matrix: &[f32; 16], _target_w: i32, _target_h: i32) {}

    #[cfg(not(target_os = "android"))]
    pub fn destroy(&mut self) {}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn offscreen_fbo_size_keeps_upright_video_resolution_and_clamps() {
        // 16:9 1080p video with 90°-rotated 1080x1920 surface -> upright 1920x1080
        assert_eq!(
            compute_offscreen_fbo_size(1080, 1920, 1920, 1080, 0),
            (1920, 1080)
        );
        // Portrait video (dwidth=1920, dheight=1080, rotate=90) with 1920x1080 surface -> 1080x1920
        assert_eq!(
            compute_offscreen_fbo_size(1920, 1080, 1920, 1080, 90),
            (1080, 1920)
        );
        // 4K video with 1080x2400 surface -> 3840x2160
        assert_eq!(
            compute_offscreen_fbo_size(1080, 2400, 3840, 2160, 0),
            (3840, 2160)
        );
        // 8K video clamped to MAX_OFFSCREEN_FBO_DIM (3840)
        assert_eq!(
            compute_offscreen_fbo_size(1080, 2400, 7680, 4320, 0),
            (3840, 2160)
        );
        // Low-res 360p upscaled to screen long edge
        assert_eq!(
            compute_offscreen_fbo_size(1080, 1920, 640, 360, 0),
            (1920, 1080)
        );
        // Unknown dimensions fall back to surface size
        assert_eq!(compute_offscreen_fbo_size(1080, 607, 0, 0, 0), (1080, 607));
    }
}
