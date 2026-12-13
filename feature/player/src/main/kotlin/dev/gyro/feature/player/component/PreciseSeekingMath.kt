package dev.gyro.feature.player.component

import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.GalleryRangeMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun filmstripStepMs(durationMs: Long): Long = when {
    durationMs <= 15_000L -> 1_000L
    durationMs <= 300_000L -> 3_000L
    durationMs <= 1_800_000L -> 5_000L
    else -> 10_000L
}

internal fun filmstripStepCount(durationMs: Long, stepMs: Long): Int {
    if (durationMs <= 0L || stepMs <= 0L) return 1
    return ((durationMs + stepMs - 1L) / stepMs).toInt().coerceAtLeast(1)
}

internal fun filmstripSlotFraction(index: Int, durationMs: Long, stepMs: Long): Float {
    if (durationMs <= 0L || stepMs <= 0L) return 1f
    val startMs = index.toLong() * stepMs
    val endMs = ((index + 1).toLong() * stepMs).coerceAtMost(durationMs)
    return ((endMs - startMs).coerceAtLeast(0L).toFloat() / stepMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Maps a playback timestamp [timeMs] onto the filmstrip's `(itemIndex, offsetInItemPx)` so
 * `0ms` sits at the left edge of item 0 and `durationMs` sits at the right edge of the last item.
 */
internal fun filmstripScrollTarget(
    timeMs: Long,
    durationMs: Long,
    stepMs: Long,
    slotWidthPx: Float,
): Pair<Int, Int> {
    if (durationMs <= 0L || stepMs <= 0L || slotWidthPx <= 0f) return 0 to 0
    val totalSteps = filmstripStepCount(durationMs, stepMs)
    val clampedMs = timeMs.coerceIn(0L, durationMs)
    if (clampedMs >= durationMs) {
        val lastIdx = totalSteps - 1
        val lastSlotDurationMs = (durationMs - lastIdx.toLong() * stepMs).coerceIn(0L, stepMs)
        val lastSlotWidthPx = (lastSlotDurationMs.toFloat() / stepMs.toFloat()) * slotWidthPx
        return lastIdx to lastSlotWidthPx.roundToInt()
    }
    val targetIdx = (clampedMs / stepMs).toInt().coerceIn(0, totalSteps - 1)
    val offsetInside = (((clampedMs % stepMs).toFloat() / stepMs.toFloat()) * slotWidthPx).roundToInt()
    return targetIdx to offsetInside
}

/**
 * Inverse mapping from `LazyListLayoutInfo.visibleItemsInfo.first()` to timeline milliseconds
 * under the center cursor. Using the viewport center coordinate avoids contentPadding / clamp drift.
 */
internal fun filmstripTimeFromVisibleItem(
    firstVisibleIndex: Int,
    firstVisibleOffsetPx: Int,
    viewportStartOffsetPx: Int,
    viewportEndOffsetPx: Int,
    slotWidthPx: Float,
    stepMs: Long,
    durationMs: Long,
): Long {
    if (durationMs <= 0L || stepMs <= 0L || slotWidthPx <= 0f) return 0L
    val centerInLayout = (viewportStartOffsetPx + viewportEndOffsetPx) / 2f
    val totalScrollPx = firstVisibleIndex * slotWidthPx + (centerInLayout - firstVisibleOffsetPx)
    return ((totalScrollPx / slotWidthPx) * stepMs.toFloat()).roundToLong().coerceIn(0L, durationMs)
}

/**
 * Computes the horizontal pixel span `[startX, endX]` of a time range `[startMs, endMs]` within
 * the filmstrip viewport when [centerTimeMs] sits at the viewport center. Returns `null` when
 * inputs are invalid or the range lies completely outside `[0f, viewportWidthPx]`.
 */
internal fun filmstripRangeOverlayBoundsPx(
    startMs: Long,
    endMs: Long,
    centerTimeMs: Long,
    stepMs: Long,
    slotWidthPx: Float,
    viewportWidthPx: Float,
): Pair<Float, Float>? {
    if (stepMs <= 0L || slotWidthPx <= 0f || viewportWidthPx <= 0f || endMs <= startMs) return null
    val centerX = viewportWidthPx / 2f
    val startX = centerX + ((startMs - centerTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
    val endX = centerX + ((endMs - centerTimeMs).toFloat() / stepMs.toFloat()) * slotWidthPx
    if (endX < 0f || startX > viewportWidthPx) return null
    return startX to endX
}

/**
 * Switches into an already-calibrated Intro/Outro tool while far away from that segment:
 * returns the edge most commonly fine-tuned (`intro.endMs` or `outro.startMs`), or `null` when
 * the playhead is already near the segment or the segment has not been calibrated yet.
 */
internal fun galleryModeAutoScrollTargetMs(
    mode: GalleryRangeMode?,
    currentTimeMs: Long,
    introRange: SkipRange?,
    outroRange: SkipRange?,
    nearbyMarginMs: Long = 15_000L,
): Long? = when (mode) {
    GalleryRangeMode.SKIP_INTRO -> introRange?.let { range ->
        if (currentTimeMs !in (range.startMs - nearbyMarginMs)..(range.endMs + nearbyMarginMs)) {
            range.endMs
        } else {
            null
        }
    }

    GalleryRangeMode.SKIP_OUTRO -> outroRange?.let { range ->
        if (currentTimeMs !in (range.startMs - nearbyMarginMs)..(range.endMs + nearbyMarginMs)) {
            range.startMs
        } else {
            null
        }
    }

    GalleryRangeMode.AB_LOOP, null -> null
}

/**
 * Advances the interpolated gallery playback timestamp on each vsync frame and re-anchors to
 * [engineTimeMs] whenever drift exceeds [driftThresholdMs] (e.g. A-B loop wrap or seek).
 */
internal fun advanceInterpolatedPlaybackMs(
    currentInterpolatedMs: Long,
    engineTimeMs: Long,
    deltaNanos: Long,
    playbackSpeed: Float,
    durationMs: Long,
    driftThresholdMs: Long = 250L,
): Long {
    if (durationMs <= 0L) return 0L
    val clampedEngine = engineTimeMs.coerceIn(0L, durationMs)
    val deltaMs = if (deltaNanos > 0L) {
        ((deltaNanos / 1_000_000.0) * playbackSpeed.coerceAtLeast(0.1f)).roundToLong()
    } else {
        0L
    }
    val stepped = (currentInterpolatedMs + deltaMs).coerceIn(0L, durationMs)
    return if (abs(stepped - clampedEngine) > driftThresholdMs) clampedEngine else stepped
}
