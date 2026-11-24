package dev.gyro.feature.player.gesture

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin

/**
 * Anchored zoom & pan math model,
 * strictly maintaining the touch centroid as the anchor across all scales (both > 1f, = 1f, and < 1f).
 *
 * Separates Screen/Viewport coordinates from Content coordinates:
 * - Content Point: screenPoint / scale + offset
 * - Screen Point: (contentPoint - offset) * scale
 * - graphicsLayer translation: -offset * scale
 * - graphicsLayer transformOrigin: TransformOrigin(0f, 0f) for strict coordinate alignment
 */
class PlayerZoomState(
    initialScale: Float = 1.0f,
    val minScale: Float = 0.5f,
    val maxScale: Float = 5.0f
) {
    var scale by mutableFloatStateOf(initialScale)
        private set

    /** Rotation in degrees around the viewport center */
    var rotation by mutableFloatStateOf(0f)
        private set

    /** Viewport top-left origin in content coordinate space */
    var contentOffset by mutableStateOf(Offset.Zero)
        private set

    val isTransformed: Boolean
        get() = kotlin.math.abs(scale - 1.0f) > 0.02f ||
            contentOffset != Offset.Zero ||
            kotlin.math.abs(rotation) > 1.0f

    val isZoomed: Boolean
        get() = scale > 1.05f

    var savedScale: Float? = null
        private set

    var savedRotation: Float? = null
        private set

    var savedContentOffset: Offset? = null
        private set

    val hasSavedZoom: Boolean
        get() = savedScale != null

    /**
     * Executes anchored zoom transformation:
     * Maintains the exact content point under [centroid] at [centroid + panDelta] across scale changes,
     * ensuring zooming in and shrinking down both anchor strictly to the two fingers without sudden snapping.
     *
     * @param contentBounds Physical bounding rect of actual video content within viewport (stripping black bars).
     * @param isPinch true for multi-touch pinch gestures where the content must remain anchored
     *                to the fingers without boundary clamping snapping the view to origin at 1.0f.
     */
    fun onGesture(
        zoomChange: Float,
        panDelta: Offset,
        centroid: Offset,
        viewportSize: Size,
        contentBounds: Rect? = null,
        isPinch: Boolean = false,
        rotationChange: Float = 0f
    ) {
        if (viewportSize.width <= 0f || viewportSize.height <= 0f) return

        val currentScale = scale
        val targetScale = (currentScale * zoomChange).coerceIn(minScale, maxScale)

        // Anchored offset formula:
        // screenPoint = (contentPoint - offset) * scale
        // anchoredContentPoint = contentOffset + centroid / currentScale
        // target screen position = centroid + panDelta
        // nextOffset = anchoredContentPoint - (centroid + panDelta) / targetScale
        val nextOffset = if (currentScale > 0f && targetScale > 0f) {
            (contentOffset + centroid / currentScale) - (centroid + panDelta) / targetScale
        } else {
            contentOffset
        }

        scale = targetScale
        if (isPinch && rotationChange != 0f) {
            rotation += rotationChange
        }
        contentOffset = if (isPinch) {
            // Keep anchor locked to fingers during pinch gesture (even across 1.0f or below 1.0f)
            nextOffset
        } else {
            // Single-finger drag clamped within actual content boundaries (both X and Y)
            clampOffset(nextOffset, targetScale, viewportSize, contentBounds)
        }
    }

    /**
     * Clamps content offset within physical content boundaries in both horizontal (X) and vertical (Y) axes:
     * - When scaled content is wider/taller than viewport: clamped strictly so video edges never expose black void.
     * - When scaled content is narrower/shorter than viewport: locked centered in that dimension.
     */
    fun clampOffset(
        offset: Offset,
        targetScale: Float,
        viewportSize: Size,
        contentBounds: Rect? = null
    ): Offset {
        val w = viewportSize.width
        val h = viewportSize.height
        if (w <= 0f || h <= 0f) return Offset.Zero

        val videoW = contentBounds?.width?.takeIf { it > 0f } ?: w
        val videoH = contentBounds?.height?.takeIf { it > 0f } ?: h
        val xOffset = contentBounds?.left ?: 0f
        val yOffset = contentBounds?.top ?: 0f

        val scaledW = videoW * targetScale
        val scaledH = videoH * targetScale

        // Horizontal Clamping (X)
        val clampedX = if (scaledW <= w) {
            // Content narrower than viewport: center horizontally
            xOffset - (w / targetScale - videoW) / 2f
        } else {
            // Content wider than viewport: clamp between left and right video edges
            val minX = xOffset
            val maxX = (xOffset + videoW) - w / targetScale
            offset.x.coerceIn(minX, maxX)
        }

        // Vertical Clamping (Y)
        val clampedY = if (scaledH <= h) {
            // Content shorter than viewport: center vertically
            yOffset - (h / targetScale - videoH) / 2f
        } else {
            // Content taller than viewport: clamp between top and bottom video edges
            val minY = yOffset
            val maxY = (yOffset + videoH) - h / targetScale
            offset.y.coerceIn(minY, maxY)
        }

        return Offset(clampedX, clampedY)
    }

    /**
     * Resets scale and offset back to 1.0x resting center immediately.
     */
    fun reset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null,
        clearSaved: Boolean = true
    ) {
        if (clearSaved) {
            savedScale = null
            savedRotation = null
            savedContentOffset = null
        }
        scale = 1.0f
        rotation = 0f
        contentOffset = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampOffset(Offset.Zero, 1.0f, viewportSize, contentBounds)
        } else {
            Offset.Zero
        }
    }

    /**
     * Stashes current zoom & pan & rotation (if currently transformed) and resets to identity (1.0x, 0°).
     * Used when entering Picture-in-Picture mode so the floating window displays full video context.
     */
    fun saveAndReset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ) {
        if (isTransformed) {
            savedScale = scale
            savedRotation = rotation
            savedContentOffset = contentOffset
        }
        reset(viewportSize, contentBounds, clearSaved = false)
    }

    /**
     * Restores previously stashed zoom & pan state upon exiting Picture-in-Picture mode.
     * @return true if a previous zoom state was successfully restored.
     */
    fun restore(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ): Boolean {
        val stashedScale = savedScale ?: return false
        val stashedOffset = savedContentOffset ?: return false
        val stashedRotation = savedRotation ?: 0f
        savedScale = null
        savedRotation = null
        savedContentOffset = null
        scale = stashedScale
        rotation = stashedRotation
        contentOffset = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampOffset(stashedOffset, stashedScale, viewportSize, contentBounds)
        } else {
            stashedOffset
        }
        return true
    }

    /**
     * Smoothly animates scale, rotation, and screen translation back to 1.0x / 0° resting center.
     */
    suspend fun animateReset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ) {
        savedScale = null
        savedRotation = null
        savedContentOffset = null
        val startScale = scale
        val startRotation = rotation
        val startTransX = translationX
        val startTransY = translationY

        val targetOffset = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampOffset(Offset.Zero, 1.0f, viewportSize, contentBounds)
        } else {
            Offset.Zero
        }
        val targetTransX = -targetOffset.x * 1.0f
        val targetTransY = -targetOffset.y * 1.0f

        if (startScale == 1.0f && startRotation == 0f && startTransX == targetTransX && startTransY == targetTransY) return

        val anim = Animatable(0f)
        anim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
        ) {
            val progress = value
            val curScale = startScale + (1.0f - startScale) * progress
            val curRotation = startRotation * (1f - progress)
            val curTransX = startTransX + (targetTransX - startTransX) * progress
            val curTransY = startTransY + (targetTransY - startTransY) * progress

            scale = curScale
            rotation = curRotation
            contentOffset = if (curScale > 0f) {
                Offset(-curTransX / curScale, -curTransY / curScale)
            } else {
                targetOffset
            }
        }
        scale = 1.0f
        rotation = 0f
        contentOffset = targetOffset
    }

    /**
     * Smoothly springs contentOffset back into valid resting boundaries,
     * and snaps rotation to nearest 90-degree angle or 0 degrees.
     */
    suspend fun animateSettle(
        viewportSize: Size,
        contentBounds: Rect? = null
    ) {
        // 严格以 90 度为刻度进行吸附（0°、90°、180°、270°、360°...）
        val targetRot = kotlin.math.round(rotation / 90f) * 90f

        val targetScale = if (scale < 1.0f) 1.0f else scale
        val targetOffset = clampOffset(contentOffset, targetScale, viewportSize, contentBounds)
        if (targetOffset == contentOffset && targetRot == rotation && targetScale == scale) return

        val startOffset = contentOffset
        val startRot = rotation
        val startScale = scale
        val anim = Animatable(0f)
        anim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
        ) {
            val progress = value
            scale = startScale + (targetScale - startScale) * progress
            contentOffset = Offset(
                x = startOffset.x + (targetOffset.x - startOffset.x) * progress,
                y = startOffset.y + (targetOffset.y - startOffset.y) * progress
            )
            rotation = startRot + (targetRot - startRot) * progress
        }
        scale = targetScale
        contentOffset = targetOffset
        // 动画到位后规格化至 [0, 360)，360° 归位为 0°，避免倒转
        val normalized = ((targetRot % 360f) + 360f) % 360f
        rotation = if (kotlin.math.abs(normalized - 360f) < 0.1f) 0f else normalized
    }

    /**
     * Builds a column-major 4x4 OpenGL MVP matrix for native ContentTransform inside SurfaceView.
     * Incorporates aspect-preserving rotation, anchored zoom, and normalized pan translation.
     */
    fun buildContentTransformMatrix(
        viewportWidth: Float,
        viewportHeight: Float
    ): FloatArray {
        if (viewportWidth <= 0f || viewportHeight <= 0f) {
            return IDENTITY_MATRIX
        }

        val aspect = viewportWidth / viewportHeight
        val rad = Math.toRadians(-rotation.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()

        // 旋转时自适应拟合：防止旋转时画面被屏幕边界 (NDC [-1, 1]) 异常裁剪
        val absC = kotlin.math.abs(c)
        val absS = kotlin.math.abs(s)
        val fitScale = if (absS > 0.001f) {
            val maxExtent = maxOf(absC + (1f / aspect) * absS, aspect * absS + absC)
            if (maxExtent > 1f) 1f / maxExtent else 1f
        } else {
            1f
        }

        val effScale = scale * fitScale

        val tx = (1f - (2f * contentOffset.x) / viewportWidth) * effScale - 1f
        val ty = -((1f - (2f * contentOffset.y) / viewportHeight) * effScale - 1f)

        return floatArrayOf(
            effScale * c,
            effScale * s * aspect,
            0f,
            0f,

            -effScale * s / aspect,
            effScale * c,
            0f,
            0f,

            0f,
            0f,
            1f,
            0f,

            tx,
            ty,
            0f,
            1f
        )
    }

    companion object {
        val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
    }

    /**
     * GraphicsLayer translation in screen pixel coordinates.
     * translation = -contentOffset * scale with TransformOrigin(0f, 0f)
     */
    val translationX: Float
        get() = -contentOffset.x * scale

    val translationY: Float
        get() = -contentOffset.y * scale

    val transformOrigin: TransformOrigin = TransformOrigin(0f, 0f)
}

@Composable
fun rememberPlayerZoomState(
    initialScale: Float = 1.0f,
    minScale: Float = 0.5f,
    maxScale: Float = 5.0f
): PlayerZoomState {
    return remember {
        PlayerZoomState(
            initialScale = initialScale,
            minScale = minScale,
            maxScale = maxScale
        )
    }
}
