package dev.gyro.feature.player

import kotlin.math.roundToInt

/** Lower bound ratio so a degenerate sheet height cannot collapse the surface to nothing. */
private const val MIN_SHEET_AVAILABLE_RATIO = 0.2f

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
