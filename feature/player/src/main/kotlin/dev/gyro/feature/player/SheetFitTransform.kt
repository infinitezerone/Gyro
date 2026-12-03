package dev.gyro.feature.player

import kotlin.math.roundToInt

/** Lower bound ratio so a degenerate sheet height cannot collapse the surface to nothing. */
private const val MIN_SHEET_AVAILABLE_RATIO = 0.2f

/**
 * Draw-phase snapshot of the portrait bottom sheet's current and target geometry.
 */
data class PortraitSheetMetrics(
    val visibleHeightPx: Float = 0f,
    val fullHeightPx: Float = 0f,
    val openProgress: Float = 0f,
) {
    companion object {
        val Empty = PortraitSheetMetrics()
    }
}

/**
 * Computes the available viewport height (in pixels) above the portrait bottom sheet for the
 * GLES viewport projection while keeping the underlying [GyroSurfaceView] permanently full-screen.
 *
 * Keeping full width and shrinking only the projected viewport height lets the picture fill the
 * entire space above the sheet (no side letterboxing or shrinking) without triggering
 * BufferQueue / EGLSurface resize transitions.
 */
internal fun computeSheetAvailableHeightPx(
    screenHeightPx: Int,
    sheetHeightPx: Float,
    active: Boolean,
): Int {
    if (screenHeightPx <= 0) return 0
    if (!active || sheetHeightPx <= 0f) return screenHeightPx
    val minHeight = (screenHeightPx * MIN_SHEET_AVAILABLE_RATIO).roundToInt().coerceAtLeast(1)
    return (screenHeightPx - sheetHeightPx.roundToInt()).coerceIn(minHeight, screenHeightPx)
}

/**
 * Computes the vertical center (in screen px from top) so the portrait video sits flush against the
 * top edge of the open sheet whenever the sheet would otherwise overlap or leave a gap below it.
 *
 * While the sheet has not reached the resting video's bottom edge, [restingCenterY] is preserved;
 * once it meets or pushes past it, the video bottom stays aligned with [availableHeightPx] and
 * any spare letterbox space is concentrated at the top.
 */
internal fun computeSheetAlignedCenterY(
    availableHeightPx: Float,
    contentHeightPx: Float,
    restingCenterY: Float,
): Float {
    if (availableHeightPx <= 0f) return restingCenterY
    val visibleHeight = minOf(contentHeightPx, availableHeightPx).coerceAtLeast(0f)
    val halfHeight = visibleHeight / 2f
    val sheetFlushCenterY = availableHeightPx - halfHeight
    return minOf(restingCenterY, sheetFlushCenterY).coerceAtLeast(halfHeight)
}

/**
 * Synchronizes the video's vertical travel 1:1 with the sheet's [openProgress], so shorter
 * landscape videos travel proportionally along their shorter path and land back at [restingCenterY]
 * at the exact moment the sheet finishes dismissing, while resting flush at [openAvailableHeightPx]
 * when fully open.
 */
internal fun computeSheetSyncedCenterY(
    currentAvailableHeightPx: Float,
    openAvailableHeightPx: Float,
    currentContentHeightPx: Float,
    openContentHeightPx: Float,
    restingCenterY: Float,
    openProgress: Float,
): Float {
    if (currentAvailableHeightPx <= 0f) return restingCenterY
    val openTargetCenterY = computeSheetAlignedCenterY(
        availableHeightPx = openAvailableHeightPx,
        contentHeightPx = openContentHeightPx,
        restingCenterY = restingCenterY,
    )
    val p = openProgress.coerceIn(0f, 1f)
    val lerpedCenterY = restingCenterY + (openTargetCenterY - restingCenterY) * p
    val currentVisibleHeight = minOf(currentContentHeightPx, currentAvailableHeightPx).coerceAtLeast(0f)
    val currentHalfHeight = currentVisibleHeight / 2f
    val maxCenterY = (currentAvailableHeightPx - currentHalfHeight).coerceAtLeast(currentHalfHeight)
    return lerpedCenterY.coerceIn(currentHalfHeight, maxCenterY)
}
