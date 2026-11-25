package dev.gyro.engine.model

import kotlin.math.abs

/**
 * Normalizes content frame rate to standard broadcast/digital video nominal rates
 * if it falls within a 3.5% tolerance window. Returns the nominal rate if matched,
 * or the contentFps itself if > 1f, or 0f if non-positive.
 */
fun normalizeContentFps(contentFps: Float): Float {
    if (contentFps <= 1f) return 0f
    val nominalRates = floatArrayOf(
        23.976f, 24.0f, 25.0f, 29.97f, 30.0f,
        48.0f, 50.0f, 59.94f, 60.0f,
        72.0f, 75.0f, 90.0f, 120.0f, 144.0f, 165.0f, 240.0f
    )
    for (nominal in nominalRates) {
        if (abs(contentFps - nominal) / nominal <= 0.035f) {
            return nominal
        }
    }
    return if (contentFps in 1.0f..1000.0f) contentFps else 0f
}
