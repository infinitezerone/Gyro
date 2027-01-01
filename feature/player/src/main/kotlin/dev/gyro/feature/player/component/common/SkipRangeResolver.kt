package dev.gyro.feature.player.component.common

import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline

/**
 * Translates 'the user just dragged/tapped a handle' into a candidate range, which is then clamped for validity by
 * `SkipTimeline.clampRangeForBar`.
 *
 * It answers a pure interaction question: when only one end moves, where should the other end stick to feel natural. The 90-second default span
 * gives the slider a readable range from the start; that is editing feel, not a business rule, so it is not lowered into `:core:model`.
 *
 * The real domain constraints -- intro/outro must not overlap and must leave main content -- still live in `SkipTimeline`.
 */
internal object SkipRangeResolver {

    /** Gives a readable default span to an uncalibrated intro/outro so the other end does not stick at 0 or the end of the video. */
    const val FALLBACK_SPAN_MS: Long = 90_000L

        /**
     * @param handle whether the start or end handle is being dragged.
     * @param existing the currently effective range of this segment; null means not calibrated yet.
     * @return candidate start/end values (unclamped), always ordered `start to end`.
     */
    fun resolveCandidateBounds(
        kind: SkipSegmentKind,
        handle: RangeEndpoint,
        targetMs: Long,
        existing: SkipRange?,
        durationMs: Long,
    ): Pair<Long, Long> = if (existing != null) {
        resolveWithExisting(kind, handle, targetMs, existing, durationMs)
    } else {
        resolveFirstCalibration(kind, handle, targetMs, durationMs)
    }

    private fun resolveWithExisting(
        kind: SkipSegmentKind,
        handle: RangeEndpoint,
        targetMs: Long,
        existing: SkipRange,
        durationMs: Long,
    ): Pair<Long, Long> = when (handle) {
        RangeEndpoint.START -> {
            val withinRange = targetMs <= existing.endMs - SkipTimeline.MIN_BAR_RANGE_MS &&
                existing.endMs - targetMs <= SkipTimeline.MAX_SEGMENT_MS
            when {
                withinRange -> targetMs to existing.endMs
                kind == SkipSegmentKind.OUTRO -> {
                    targetMs to minOf(durationMs, targetMs + SkipTimeline.MAX_SEGMENT_MS)
                }
                else -> {
                    val span = existing.lengthMs.coerceIn(SkipTimeline.MIN_BAR_RANGE_MS, FALLBACK_SPAN_MS)
                    targetMs to minOf(durationMs, targetMs + span)
                }
            }
        }

        RangeEndpoint.END -> {
            val withinRange = targetMs >= existing.startMs + SkipTimeline.MIN_BAR_RANGE_MS &&
                targetMs - existing.startMs <= SkipTimeline.MAX_SEGMENT_MS
            when {
                withinRange -> existing.startMs to targetMs
                kind == SkipSegmentKind.INTRO && targetMs <= SkipTimeline.MAX_SEGMENT_MS -> {
                    0L to targetMs
                }
                else -> {
                    val span = existing.lengthMs.coerceIn(SkipTimeline.MIN_BAR_RANGE_MS, FALLBACK_SPAN_MS)
                    maxOf(0L, targetMs - span) to targetMs
                }
            }
        }
    }

    private fun resolveFirstCalibration(
        kind: SkipSegmentKind,
        handle: RangeEndpoint,
        targetMs: Long,
        durationMs: Long,
    ): Pair<Long, Long> = when (kind) {
        SkipSegmentKind.INTRO -> when (handle) {
            RangeEndpoint.START -> targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
            RangeEndpoint.END -> {
                if (targetMs <= SkipTimeline.MAX_SEGMENT_MS) {
                    0L to targetMs
                } else {
                    maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
                }
            }
        }

        SkipSegmentKind.OUTRO -> when (handle) {
            RangeEndpoint.START -> {
                if (durationMs - targetMs <= SkipTimeline.MAX_SEGMENT_MS) {
                    targetMs to durationMs
                } else {
                    targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
                }
            }
            RangeEndpoint.END -> maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
        }
    }
}
