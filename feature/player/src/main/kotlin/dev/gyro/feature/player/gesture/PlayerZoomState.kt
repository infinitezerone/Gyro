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
import kotlinx.coroutines.CancellationException

/**
 * Center-based 2D similarity transform state (scale, rotation, translation) in screen pixels.
 *
 * All gestures operate around the resting video center `bounds.center` with `TransformOrigin.Center`.
 * Compose `graphicsLayer` handles uniform scale, translation, horizontal flip, and AABB expansion
 * for arbitrary rotations, while native GLES `BlitPipeline` executes only the pure rotation within
 * the AABB (staying bypassed on zero-copy FBO 0 when `rotation == 0°`).
 */
class PlayerZoomState(
    initialScale: Float = 1.0f,
    val minScale: Float = 0.5f,
    val maxScale: Float = 5.0f
) {
    var scale by mutableFloatStateOf(initialScale)
        private set

    /** Clockwise screen rotation in degrees. */
    var rotation by mutableFloatStateOf(0f)
        private set

    /** Screen-pixel offset of the transformed video center relative to resting `bounds.center`. */
    var translation by mutableStateOf(Offset.Zero)
        private set

    val translationX: Float
        get() = translation.x

    val translationY: Float
        get() = translation.y

    val transformOrigin: TransformOrigin = TransformOrigin.Center

    val isZoomed: Boolean
        get() = scale > 1.01f

    val isRotated: Boolean
        get() = normalizedRotationDegrees(rotation) != 0f

    val isTransformed: Boolean
        get() = kotlin.math.abs(scale - 1.0f) > 0.01f ||
            isRotated ||
            kotlin.math.abs(translation.x) > 0.5f ||
            kotlin.math.abs(translation.y) > 0.5f

    var savedScale: Float? = null
        private set

    var savedRotation: Float? = null
        private set

    var savedTranslation: Offset? = null
        private set

    val hasSavedZoom: Boolean
        get() = savedScale != null && savedTranslation != null

    private var pinchInProgress = false
    private var gestureStartScale = initialScale
    private var gestureStartRotation = 0f
    private var transformVersion = 0

    private fun resolvedBounds(viewportSize: Size, contentBounds: Rect?): Rect {
        return if (contentBounds != null && contentBounds.width > 0f && contentBounds.height > 0f) {
            contentBounds
        } else {
            Rect(0f, 0f, viewportSize.width.coerceAtLeast(0f), viewportSize.height.coerceAtLeast(0f))
        }
    }

    private fun isSidewaysAngle(deg: Float): Boolean {
        val q = kotlin.math.round(deg / 90f).toInt()
        return kotlin.math.abs(q % 2) == 1
    }

    private fun rotateCw(v: Offset, degrees: Float): Offset {
        if (degrees == 0f) return v
        val rad = Math.toRadians(degrees.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()
        return Offset(
            x = v.x * c - v.y * s,
            y = v.x * s + v.y * c
        )
    }

    /**
     * Ideal resting scale factor at [rotationDeg]: 1.0f for 0°/180°, or the largest scale fitting
     * the 90°/270° sideways video cleanly inside [viewportSize].
     */
    fun computeRestingFitScale(
        rotationDeg: Float,
        viewportSize: Size,
        contentBounds: Rect? = null
    ): Float {
        if (!isSidewaysAngle(rotationDeg) || viewportSize.width <= 0f || viewportSize.height <= 0f) {
            return 1.0f
        }
        val b = resolvedBounds(viewportSize, contentBounds)
        if (b.width <= 0f || b.height <= 0f) return 1.0f
        return minOf(viewportSize.width / b.height, viewportSize.height / b.width)
    }

    /**
     * True when single-finger panning / long-press block should treat the video as zoomed beyond its
     * current orientation fit (or overflowing either screen dimension).
     */
    fun isZoomedBeyondFit(
        viewportSize: Size,
        contentBounds: Rect? = null
    ): Boolean {
        if (viewportSize.width <= 0f || viewportSize.height <= 0f) {
            return scale > 1.05f
        }
        val b = resolvedBounds(viewportSize, contentBounds)
        val rad = Math.toRadians(rotation.toDouble())
        val absC = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val absS = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        val dispW = scale * (b.width * absC + b.height * absS)
        val dispH = scale * (b.width * absS + b.height * absC)
        val restingFit = computeRestingFitScale(rotation, viewportSize, contentBounds)
        return scale > restingFit * 1.05f ||
            dispW > viewportSize.width + 1f ||
            dispH > viewportSize.height + 1f
    }

    /**
     * Maps a resting screen-space point [point] (inside or around [contentBounds]) to its current
     * transformed screen coordinates.
     */
    fun transformPoint(
        point: Offset,
        viewportSize: Size,
        contentBounds: Rect? = null
    ): Offset {
        val c0 = resolvedBounds(viewportSize, contentBounds).center
        val offsetFromCenter = rotateCw(point - c0, rotation) * scale
        return c0 + translation + offsetFromCenter
    }

    /**
     * Clamps [targetTranslation] within rotated AABB boundaries against [viewportSize].
     */
    fun clampTranslation(
        targetTranslation: Offset,
        targetScale: Float,
        targetRotation: Float,
        viewportSize: Size,
        contentBounds: Rect? = null
    ): Offset {
        val w = viewportSize.width
        val h = viewportSize.height
        if (w <= 0f || h <= 0f) return Offset.Zero

        val b = resolvedBounds(viewportSize, contentBounds)
        val c0 = b.center
        val rad = Math.toRadians(targetRotation.toDouble())
        val absC = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val absS = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        val dispW = targetScale * (b.width * absC + b.height * absS)
        val dispH = targetScale * (b.width * absS + b.height * absC)

        val cx = if (dispW <= w) {
            w / 2f
        } else {
            val maxPanX = (dispW - w) / 2f
            (c0.x + targetTranslation.x).coerceIn(w / 2f - maxPanX, w / 2f + maxPanX)
        }

        val cy = if (dispH <= h) {
            h / 2f
        } else {
            val maxPanY = (dispH - h) / 2f
            (c0.y + targetTranslation.y).coerceIn(h / 2f - maxPanY, h / 2f + maxPanY)
        }

        return Offset(cx - c0.x, cy - c0.y)
    }

    /**
     * Executes anchored zoom/rotate/pan transformation around the two-finger [centroid] (or screen pan).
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

        transformVersion++
        if (isPinch && !pinchInProgress) {
            pinchInProgress = true
            gestureStartScale = scale
            gestureStartRotation = rotation
        }

        val effectiveRotChange = if (isPinch) rotationChange else 0f
        val targetRot = rotation + effectiveRotChange
        val sidewaysFit = computeRestingFitScale(90f, viewportSize, contentBounds)
        val useRotatedBounds = isRotated ||
            kotlin.math.abs(effectiveRotChange) > 0.001f ||
            normalizedRotationDegrees(targetRot) != 0f
        val baseMin = if (useRotatedBounds) minOf(minScale, minScale * sidewaysFit) else minScale
        val baseMax = if (useRotatedBounds) maxOf(maxScale, maxScale * sidewaysFit) else maxScale
        val targetScale = (scale * zoomChange).coerceIn(minOf(baseMin, scale), maxOf(baseMax, scale))
        val actualZoom = if (scale > 0f) targetScale / scale else 1f

        val b = resolvedBounds(viewportSize, contentBounds)
        val p = centroid - b.center
        val rel = translation - p
        val rotatedRel = rotateCw(rel, effectiveRotChange)
        val unclamped = p + panDelta + rotatedRel * actualZoom

        translation = if (isPinch) {
            unclamped
        } else {
            clampTranslation(unclamped, targetScale, targetRot, viewportSize, contentBounds)
        }
        scale = targetScale
        rotation = targetRot
    }

    /**
     * Resets scale, rotation, and translation back to identity immediately.
     */
    fun reset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null,
        clearSaved: Boolean = true
    ) {
        transformVersion++
        pinchInProgress = false
        if (clearSaved) {
            savedScale = null
            savedRotation = null
            savedTranslation = null
        }
        scale = 1.0f
        rotation = 0f
        translation = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampTranslation(Offset.Zero, 1.0f, 0f, viewportSize, contentBounds)
        } else {
            Offset.Zero
        }
    }

    /**
     * Stashes current zoom, rotation, and translation (if transformed) and resets to identity.
     */
    fun saveAndReset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ) {
        if (isTransformed) {
            savedScale = scale
            savedRotation = normalizedRotationDegrees(rotation)
            savedTranslation = translation
        }
        reset(viewportSize, contentBounds, clearSaved = false)
    }

    /**
     * Restores previously stashed zoom, rotation, and translation upon exiting PiP.
     */
    fun restore(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ): Boolean {
        val stashedScale = savedScale ?: return false
        val stashedTrans = savedTranslation ?: return false
        val stashedRotation = savedRotation ?: 0f

        transformVersion++
        pinchInProgress = false
        savedScale = null
        savedRotation = null
        savedTranslation = null

        scale = stashedScale
        rotation = stashedRotation
        translation = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampTranslation(stashedTrans, stashedScale, stashedRotation, viewportSize, contentBounds)
        } else {
            stashedTrans
        }
        return true
    }

    /**
     * Smoothly animates scale, rotation, and translation back to identity (taking the shortest
     * angular path to 0°).
     */
    suspend fun animateReset(
        viewportSize: Size? = null,
        contentBounds: Rect? = null
    ) {
        val myVersion = ++transformVersion
        pinchInProgress = false
        savedScale = null
        savedRotation = null
        savedTranslation = null

        val startScale = scale
        val startTrans = translation
        val startRot = ((rotation % 360f) + 360f) % 360f
        val targetRot = if (startRot > 180f) 360f else 0f

        val targetTrans = if (viewportSize != null && viewportSize.width > 0f && viewportSize.height > 0f) {
            clampTranslation(Offset.Zero, 1.0f, 0f, viewportSize, contentBounds)
        } else {
            Offset.Zero
        }

        if (kotlin.math.abs(startScale - 1.0f) < 0.001f &&
            normalizedRotationDegrees(startRot) == 0f &&
            startTrans == targetTrans
        ) {
            scale = 1.0f
            rotation = 0f
            translation = targetTrans
            return
        }

        rotation = startRot
        val anim = Animatable(0f)
        anim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing)
        ) {
            if (transformVersion != myVersion) {
                throw CancellationException("Zoom reset interrupted by newer gesture")
            }
            val progress = value
            scale = startScale + (1.0f - startScale) * progress
            rotation = startRot + (targetRot - startRot) * progress
            translation = Offset(
                x = startTrans.x + (targetTrans.x - startTrans.x) * progress,
                y = startTrans.y + (targetTrans.y - startTrans.y) * progress
            )
        }

        if (transformVersion != myVersion) return
        scale = 1.0f
        rotation = 0f
        translation = targetTrans
    }

    /**
     * Smoothly snaps rotation to the nearest 90° step, restores scale to resting fit when shrunk
     * below fit or returning to portrait/landscape baseline parity, and clamps translation inside bounds.
     */
    suspend fun animateSettle(
        viewportSize: Size,
        contentBounds: Rect? = null
    ) {
        val myVersion = ++transformVersion
        val wasPinch = pinchInProgress
        val startGestureScale = gestureStartScale
        val startGestureRot = gestureStartRotation
        pinchInProgress = false

        val targetRot = kotlin.math.round(rotation / 90f) * 90f
        val startFit = computeRestingFitScale(startGestureRot, viewportSize, contentBounds)
        val targetFit = computeRestingFitScale(targetRot, viewportSize, contentBounds)
        val maxAllowed = maxOf(maxScale, maxScale * targetFit)
        val orientationParityChanged = wasPinch &&
            (isSidewaysAngle(startGestureRot) != isSidewaysAngle(targetRot))

        val targetScale = when {
            scale < targetFit -> targetFit
            orientationParityChanged &&
                kotlin.math.abs(startGestureScale - startFit) <= startFit * 0.08f &&
                kotlin.math.abs(scale - startGestureScale) <= startGestureScale * 0.18f -> targetFit
            else -> scale.coerceIn(targetFit, maxAllowed)
        }

        val targetTrans = clampTranslation(translation, targetScale, targetRot, viewportSize, contentBounds)

        if (targetTrans != translation || targetRot != rotation || targetScale != scale) {
            val startScale = scale
            val startTrans = translation
            val startRot = rotation
            val anim = Animatable(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            ) {
                if (transformVersion != myVersion) {
                    throw CancellationException("Zoom settle interrupted by newer gesture")
                }
                val progress = value
                scale = startScale + (targetScale - startScale) * progress
                rotation = startRot + (targetRot - startRot) * progress
                translation = Offset(
                    x = startTrans.x + (targetTrans.x - startTrans.x) * progress,
                    y = startTrans.y + (targetTrans.y - startTrans.y) * progress
                )
            }
        }

        if (transformVersion != myVersion) return
        val normalizedRot = normalizedRotationDegrees(targetRot)
        rotation = normalizedRot
        if (kotlin.math.abs(targetScale - 1.0f) < 0.005f &&
            normalizedRot == 0f &&
            kotlin.math.hypot(targetTrans.x, targetTrans.y) < 0.5f
        ) {
            scale = 1.0f
            translation = Offset.Zero
        } else {
            scale = targetScale
            translation = targetTrans
        }
    }

    /**
     * Compose `graphicsLayer` AABB expansion multipliers `(scaleXFactor, scaleYFactor)` so a
     * SurfaceView rotated by [rotation] fills its axis-aligned bounding box without clipping.
     */
    fun computeAabbScale(videoWidth: Float, videoHeight: Float): Pair<Float, Float> {
        if (!isRotated || videoWidth <= 0f || videoHeight <= 0f) {
            return 1.0f to 1.0f
        }
        val aspect = videoWidth / videoHeight
        val rad = Math.toRadians(rotation.toDouble())
        val absC = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val absS = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        return (absC + absS / aspect) to (absC + absS * aspect)
    }

    /**
     * Builds a column-major 4x4 OpenGL MVP matrix encoding ONLY the pure rotation inside the
     * expanded AABB. Compose `graphicsLayer` owns uniform [scale], [translation], and [hFlip].
     */
    fun buildContentTransformMatrix(
        videoWidth: Float,
        videoHeight: Float,
        hFlip: Boolean = false
    ): FloatArray {
        if (!isRotated || videoWidth <= 0f || videoHeight <= 0f) {
            return IDENTITY_MATRIX
        }

        val aspect = videoWidth / videoHeight
        val effectiveRotDeg = if (hFlip) -rotation else rotation
        // Y-up OpenGL convention: screen clockwise matches negative math angle.
        val rad = Math.toRadians(-effectiveRotDeg.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val s = kotlin.math.sin(rad).toFloat()
        val denomX = aspect * kotlin.math.abs(c) + kotlin.math.abs(s)
        val denomY = aspect * kotlin.math.abs(s) + kotlin.math.abs(c)
        if (denomX <= 0f || denomY <= 0f) {
            return IDENTITY_MATRIX
        }

        return floatArrayOf(
            (aspect * c) / denomX,
            (aspect * s) / denomY,
            0f,
            0f,

            -s / denomX,
            c / denomY,
            0f,
            0f,

            0f,
            0f,
            1f,
            0f,

            0f,
            0f,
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

        fun normalizedRotationDegrees(deg: Float): Float {
            val norm = ((deg % 360f) + 360f) % 360f
            return if (norm < 0.01f || norm > 359.99f) 0f else norm
        }
    }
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
