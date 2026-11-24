//! 视频画面手势变换矩阵 (ContentTransform) 与数学模型
//!
//! 支持 SurfaceView 内原生任意角度旋转、各向同性缩放与平移，并在无手势变换时零开销直通 FBO 0。

use std::sync::Mutex;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ContentTransform {
    pub matrix: [f32; 16],
    pub is_identity: bool,
}

impl ContentTransform {
    pub const fn identity() -> Self {
        Self {
            matrix: [
                1.0, 0.0, 0.0, 0.0,
                0.0, 1.0, 0.0, 0.0,
                0.0, 0.0, 1.0, 0.0,
                0.0, 0.0, 0.0, 1.0,
            ],
            is_identity: true,
        }
    }
}

static G_CONTENT_TRANSFORM: Mutex<ContentTransform> = Mutex::new(ContentTransform::identity());

pub fn set_content_transform(matrix: [f32; 16], is_identity: bool) {
    if let Ok(mut lock) = G_CONTENT_TRANSFORM.lock() {
        *lock = ContentTransform {
            matrix,
            is_identity,
        };
    }
}

pub fn get_content_transform() -> ContentTransform {
    G_CONTENT_TRANSFORM
        .lock()
        .map(|guard| *guard)
        .unwrap_or(ContentTransform::identity())
}

/// 计算各向同性 (Aspect-Preserving) 2D 变换的 4x4 列主序 OpenGL MVP 矩阵
///
/// 消除屏幕非正方形长宽比在旋转时导致的椭圆拉伸变形。
pub fn build_content_transform_matrix(
    scale: f32,
    rotation_deg: f32,
    pan_x: f32,
    pan_y: f32,
    width: f32,
    height: f32,
) -> [f32; 16] {
    if width <= 0.0 || height <= 0.0 {
        return ContentTransform::identity().matrix;
    }

    let aspect = width / height;
    // 屏幕顺时针旋转对应 OpenGL 右手系绕 Z 轴负角度
    let rad = -rotation_deg.to_radians();
    let c = rad.cos();
    let s = rad.sin();

    // 旋转时自适应拟合：防止旋转时画面被屏幕边界 (NDC [-1, 1]) 异常裁剪
    let abs_c = c.abs();
    let abs_s = s.abs();
    let fit_scale = if abs_s > 0.001 {
        let max_extent = (abs_c + (1.0 / aspect) * abs_s).max(aspect * abs_s + abs_c);
        if max_extent > 1.0 { 1.0 / max_extent } else { 1.0 }
    } else {
        1.0
    };

    let eff_scale = scale * fit_scale;

    // 屏幕像素平移转换为 NDC 平移 [-1, 1]
    let tx = (2.0 * pan_x) / width;
    let ty = -(2.0 * pan_y) / height;

    // 列主序 OpenGL 4x4 矩阵:
    // [ m0  m4  m8  m12 ]   [ x ]
    // [ m1  m5  m9  m13 ] * [ y ]
    // [ m2  m6  m10 m14 ]   [ 0 ]
    // [ m3  m7  m11 m15 ]   [ 1 ]
    //
    // x' = eff_scale * (c * x - (s / aspect) * y) + tx
    // y' = eff_scale * (s * aspect * x + c * y) + ty
    [
        eff_scale * c,
        eff_scale * s * aspect,
        0.0,
        0.0,

        -eff_scale * s / aspect,
        eff_scale * c,
        0.0,
        0.0,

        0.0,
        0.0,
        1.0,
        0.0,

        tx,
        ty,
        0.0,
        1.0,
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_identity_transform() {
        let mat = build_content_transform_matrix(1.0, 0.0, 0.0, 0.0, 1080.0, 1920.0);
        let id = ContentTransform::identity().matrix;
        for i in 0..16 {
            assert!((mat[i] - id[i]).abs() < 1e-5, "Mismatch at {i}: {} vs {}", mat[i], id[i]);
        }
    }

    #[test]
    fn test_aspect_preserving_90_deg_rotation() {
        let width = 1080.0;
        let height = 2160.0; // aspect = 0.5
        // 顺时针旋转 90 度
        let mat = build_content_transform_matrix(1.0, 90.0, 0.0, 0.0, width, height);

        // 输入屏幕正右边缘中心点 (NDC: x=1, y=0)
        // 顺时针旋转 90 度后，在屏幕视觉上应该旋转到底部中心点
        // 在屏幕坐标系下：原点到右边距离为 width / 2 = 540 px
        // 旋转到底部后，屏幕像素距离应依然为 540 px
        // 屏幕高 2160 px，半高为 1080 px。540 px 在 NDC Y 对应 y' = - (540 / 1080) = -0.5
        let x_in = 1.0f32;
        let y_in = 0.0f32;

        let x_out = mat[0] * x_in + mat[4] * y_in + mat[12];
        let y_out = mat[1] * x_in + mat[5] * y_in + mat[13];

        // 顺时针旋转 90 度后，自适应 fit_scale = 0.5 保证不超出视口边缘
        assert!(x_out.abs() < 1e-5, "x_out should be 0, got {x_out}");
        assert!((y_out - (-0.25)).abs() < 1e-5, "y_out should be -0.25 with fit_scale, got {y_out}");
    }

    #[test]
    fn test_global_state_roundtrip() {
        let custom = [2.0f32; 16];
        set_content_transform(custom, false);
        let t = get_content_transform();
        assert!(!t.is_identity);
        assert_eq!(t.matrix, custom);

        set_content_transform(ContentTransform::identity().matrix, true);
        let t2 = get_content_transform();
        assert!(t2.is_identity);
    }
}
