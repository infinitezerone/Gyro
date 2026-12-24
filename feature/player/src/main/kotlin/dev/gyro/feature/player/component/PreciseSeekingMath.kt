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

internal data class PlaybackInterpolationState(
    val interpolatedMs: Double,
    val lastEngineMs: Long,
    val engineStalledNs: Long = 0L,
    val engineAdvancing: Boolean = false,
)

/**
 * Closed-loop vsync playhead interpolator for Gallery mode.
 *
 * Waits for the first advancing [engineTimeMs] tick after resuming from pause so the filmstrip
 * never races ahead during decoder wakeup, freezes in place when [engineTimeMs] stalls past
 * [stallFreezeNs] without jumping backward, damps small drift smoothly on every engine update,
 * and snaps immediately only on large discontinuities (seek / A-B loop wrap).
 */
internal fun stepPlaybackInterpolation(
    state: PlaybackInterpolationState,
    engineTimeMs: Long,
    deltaNanos: Long,
    playbackSpeed: Float,
    durationMs: Long,
    driftSnapMs: Double = 350.0,
    stallFreezeNs: Long = 200_000_000L,
    maxFrameDeltaMs: Double = 50.0,
    dampingFactor: Double = 0.25,
): PlaybackInterpolationState {
    if (durationMs <= 0L) {
        return PlaybackInterpolationState(0.0, 0L, 0L, engineAdvancing = false)
    }
    val clampedEngine = engineTimeMs.coerceIn(0L, durationMs)
    val safeDeltaNs = deltaNanos.coerceAtLeast(0L)
    val engineChanged = clampedEngine != state.lastEngineMs

    if (abs(clampedEngine.toDouble() - state.interpolatedMs) > driftSnapMs) {
        return PlaybackInterpolationState(
            interpolatedMs = clampedEngine.toDouble(),
            lastEngineMs = clampedEngine,
            engineStalledNs = 0L,
            engineAdvancing = false,
        )
    }

    val stalledNs = if (engineChanged) {
        0L
    } else {
        (state.engineStalledNs + safeDeltaNs).coerceAtMost(stallFreezeNs + 1L)
    }
    val advancing = when {
        clampedEngine > state.lastEngineMs -> true
        engineChanged -> false
        stalledNs > stallFreezeNs -> false
        else -> state.engineAdvancing
    }

    if (!advancing) {
        val heldMs = if (stalledNs > stallFreezeNs) {
            state.interpolatedMs.coerceIn(0.0, durationMs.toDouble())
        } else {
            clampedEngine.toDouble()
        }
        return PlaybackInterpolationState(
            interpolatedMs = heldMs,
            lastEngineMs = clampedEngine,
            engineStalledNs = stalledNs,
            engineAdvancing = false,
        )
    }

    val rawDeltaMs = (safeDeltaNs / 1_000_000.0).coerceAtMost(maxFrameDeltaMs)
    val stepped = state.interpolatedMs + rawDeltaMs * playbackSpeed.coerceAtLeast(0.1f)
    val corrected = if (engineChanged) {
        stepped + (clampedEngine.toDouble() - stepped) * dampingFactor
    } else {
        stepped
    }
    return PlaybackInterpolationState(
        interpolatedMs = corrected.coerceIn(0.0, durationMs.toDouble()),
        lastEngineMs = clampedEngine,
        engineStalledNs = stalledNs,
        engineAdvancing = true,
    )
}
