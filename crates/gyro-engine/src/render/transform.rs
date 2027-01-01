//! Video gesture transform matrix (ContentTransform) and its math
//!
//! Supports native arbitrary-angle rotation inside SurfaceView, isotropic scale and translation, with a zero-cost passthrough to FBO 0 when no gesture transform is active.

use std::sync::atomic::{AtomicBool, Ordering};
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
                1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0,
            ],
            is_identity: true,
        }
    }
}

static G_CONTENT_TRANSFORM: Mutex<ContentTransform> = Mutex::new(ContentTransform::identity());
static G_AMBIENT_MODE: AtomicBool = AtomicBool::new(false);

pub fn set_ambient_mode(enabled: bool) {
    G_AMBIENT_MODE.store(enabled, Ordering::Release);
}

pub fn is_ambient_mode() -> bool {
    G_AMBIENT_MODE.load(Ordering::Acquire)
}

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

#[cfg(test)]
mod tests {
    use super::*;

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

    #[test]
    fn test_ambient_mode_roundtrip() {
        set_ambient_mode(true);
        assert!(is_ambient_mode());
        set_ambient_mode(false);
        assert!(!is_ambient_mode());
    }
}
