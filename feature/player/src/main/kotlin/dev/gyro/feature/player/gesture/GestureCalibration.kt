package dev.gyro.feature.player.gesture

/**
 * Calibration for the three continuous gestures. There is no platform or industry standard for any
 * of these numbers — Android only standardises touch slop — so they are expressed as ratios that can
 * be reasoned about, and each one is multiplied by the user-facing sensitivity in [dev.gyro.core.model.PlayerGestureConfig].
 */

/**
 * Fraction of the timeline covered by one full screen width of horizontal travel. Five percent put a
 * 45 minute episode at ~135s per screen, which felt sluggish; ten percent lands at ~270s per screen
 * (~25s per centimetre) while a feature hits the ceiling below.
 */
internal const val SEEK_SPAN_RATIO = 0.10f

/** Floor for short clips: below this the span is capped by the duration itself. */
internal const val SEEK_SPAN_MIN_MS = 90_000f

/** Ceiling so a long film still needs a handful of screens to cross, not dozens. */
internal const val SEEK_SPAN_MAX_MS = 600_000f

/**
 * Travel that covers the whole volume/brightness range: 40% of the portrait height, 65% of the
 * landscape one. With 15 system volume steps that is roughly one step per 6mm — below ~5mm a
 * deliberate swipe and a thumb tremor look the same.
 */
internal const val VERTICAL_SPAN_PORTRAIT_RATIO = 0.40f
internal const val VERTICAL_SPAN_LANDSCAPE_RATIO = 0.65f

/** Full timeline travel of a horizontal swipe, before the user's sensitivity multiplier. */
internal fun seekSpanMs(totalDurationMs: Long): Float =
    (totalDurationMs * SEEK_SPAN_RATIO)
        .coerceIn(SEEK_SPAN_MIN_MS, SEEK_SPAN_MAX_MS)
        .coerceAtMost(totalDurationMs.toFloat())

/** Full-range travel of a vertical volume/brightness swipe, before the sensitivity multiplier. */
internal fun verticalGestureSpanPx(width: Float, height: Float): Float =
    if (width > height) {
        (height * VERTICAL_SPAN_LANDSCAPE_RATIO).coerceAtLeast(100f)
    } else {
        (height * VERTICAL_SPAN_PORTRAIT_RATIO).coerceAtLeast(100f)
    }
