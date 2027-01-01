package dev.gyro.core.model

/** Source of an effective range. */
enum class SkipOrigin { CALIBRATED, GLOBAL }

/** One effective range and its source. */
data class PlannedSkip(
    val range: SkipRange,
    val origin: SkipOrigin,
)

/** Visible time window `[startMs, endMs]` of the dual-handle slider for one segment in the sheet. */
data class SkipBarWindow(
    val startMs: Long,
    val endMs: Long,
) {
    val spanMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

/**
 * A fully resolved plan: at most one range each for intro and outro.
 *
 * Both segments resolve independently and either may be null; null means neither calibration nor a global default seconds value exists.
 */
data class SkipPlan(
    val intro: PlannedSkip? = null,
    val outro: PlannedSkip? = null,
) {
    val hasAny: Boolean
        get() = intro != null || outro != null
}

/** Skippable range the current position falls in. */
data class ActiveSkip(
    val kind: SkipSegmentKind,
    val range: SkipRange,
    val origin: SkipOrigin,
)

/** Skippable range about to be entered (for the countdown hint before auto-skip). */
data class UpcomingSkip(
    val kind: SkipSegmentKind,
    val range: SkipRange,
    val origin: SkipOrigin,
    val remainingMs: Long,
)

/**
 * Skip-intro/outro timeline resolution, pure and side-effect free, fully self-contained in `:core:model`.
 *
 * Completely decoupled from video chapters: each segment resolves as 'folder calibration > global default seconds',
 * then validates the max duration and the main-content margin.
 */
object SkipTimeline {

    /** Hard cap for one segment, preventing a mis-calibrated whole film. */
    const val MAX_SEGMENT_MS: Long = MAX_SKIP_SECONDS * 1_000L

    /** At least this much main content must remain after skipping, otherwise it counts as mis-calibrated. */
    const val MIN_MAIN_CONTENT_MS: Long = 30_000L

    /** Videos shorter than 1 minute, or live/unknown-duration streams, do not show skip-intro/outro entries. */
    const val MIN_CALIBRATABLE_DURATION_MS: Long = 60_000L

    /** Films up to 8 minutes show the whole range; longer videos narrow the sheet to the first/last 6 minutes, covering cold opens and outro previews. */
    const val CALIBRATION_WINDOW_THRESHOLD_MS: Long = 480_000L
    const val CALIBRATION_WINDOW_MAX_MS: Long = 360_000L
    const val MIN_BAR_RANGE_MS: Long = 3_000L
    private const val WINDOW_EXPAND_PADDING_MS: Long = 30_000L

    /** Do not prompt a skip this close to the range end, avoiding a prompt right after a skip. */
    private const val END_GUARD_MS: Long = 1_000L

    /** Lead window for the pre-skip countdown hint (3 second countdown). */
    const val UPCOMING_LEAD_MS: Long = 3_000L

    fun supportsCalibration(durationMs: Long): Boolean = durationMs >= MIN_CALIBRATABLE_DURATION_MS

        /**
     * Computes the time window for the intro or outro dual-handle slider in the sheet:
     * - videos up to 8 minutes cover `[0, durationMs]`;
     * - longer videos focus on the first 6 minutes for intro / last 6 minutes for outro, widening to include an existing setting that falls outside.
     */
    fun segmentWindow(
        kind: SkipSegmentKind,
        durationMs: Long,
        currentRange: SkipRange? = null,
    ): SkipBarWindow {
        if (durationMs <= 0L) return SkipBarWindow(0L, 0L)
        if (durationMs <= CALIBRATION_WINDOW_THRESHOLD_MS) {
            return SkipBarWindow(0L, durationMs)
        }
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val rangeEdge = currentRange?.endMs?.let { it + WINDOW_EXPAND_PADDING_MS } ?: 0L
                val endMs = maxOf(CALIBRATION_WINDOW_MAX_MS, rangeEdge).coerceIn(0L, durationMs)
                SkipBarWindow(0L, endMs)
            }
            SkipSegmentKind.OUTRO -> {
                val baseStart = (durationMs - CALIBRATION_WINDOW_MAX_MS).coerceAtLeast(0L)
                val rangeEdge = currentRange?.startMs?.let { (it - WINDOW_EXPAND_PADDING_MS).coerceAtLeast(0L) }
                    ?: durationMs
                val startMs = minOf(baseStart, rangeEdge).coerceIn(0L, durationMs)
                SkipBarWindow(startMs, durationMs)
            }
        }
    }

        /**
     * Clamps the range after dragging the dual-handle slider in the sheet:
     * - max [MAX_SEGMENT_MS] per segment;
     * - at least [MIN_MAIN_CONTENT_MS] between intro and outro, and from the main content edge;
     * - returns `null` when both handles close below [MIN_BAR_RANGE_MS] (disabling skip for that segment).
     */
    fun clampRangeForBar(
        kind: SkipSegmentKind,
        candidateStartMs: Long,
        candidateEndMs: Long,
        adjustStart: Boolean,
        durationMs: Long,
        siblingRange: SkipRange? = null,
    ): SkipRange? {
        if (durationMs <= MIN_MAIN_CONTENT_MS) return null
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val maxEndLimit = minOf(
                    durationMs - MIN_MAIN_CONTENT_MS,
                    (siblingRange?.startMs ?: durationMs) - MIN_MAIN_CONTENT_MS,
                ).coerceAtLeast(0L)
                if (maxEndLimit < MIN_BAR_RANGE_MS) return null
                val (start, end) = if (adjustStart) {
                    val clampedEnd = candidateEndMs.coerceIn(0L, maxEndLimit)
                    val minAllowedStart = maxOf(0L, clampedEnd - MAX_SEGMENT_MS)
                    val clampedStart = candidateStartMs.coerceIn(minAllowedStart, clampedEnd)
                    clampedStart to clampedEnd
                } else {
                    val clampedStart = candidateStartMs.coerceIn(0L, maxEndLimit)
                    val maxAllowedEnd = minOf(maxEndLimit, clampedStart + MAX_SEGMENT_MS)
                    val clampedEnd = candidateEndMs.coerceIn(clampedStart, maxAllowedEnd)
                    clampedStart to clampedEnd
                }
                if (end - start < MIN_BAR_RANGE_MS) null else SkipRange(start, end)
            }
            SkipSegmentKind.OUTRO -> {
                val minStartLimit = ((siblingRange?.endMs ?: 0L) + MIN_MAIN_CONTENT_MS)
                    .coerceAtLeast(MIN_MAIN_CONTENT_MS)
                    .coerceAtMost(durationMs)
                if (durationMs - minStartLimit < MIN_BAR_RANGE_MS) return null
                val (start, end) = if (adjustStart) {
                    val clampedEnd = candidateEndMs.coerceIn(minStartLimit, durationMs)
                    val minAllowedStart = maxOf(minStartLimit, clampedEnd - MAX_SEGMENT_MS)
                    val clampedStart = candidateStartMs.coerceIn(minAllowedStart, clampedEnd)
                    clampedStart to clampedEnd
                } else {
                    val clampedStart = candidateStartMs.coerceIn(minStartLimit, durationMs)
                    val maxAllowedEnd = minOf(durationMs, clampedStart + MAX_SEGMENT_MS)
                    val clampedEnd = candidateEndMs.coerceIn(clampedStart, maxAllowedEnd)
                    clampedStart to clampedEnd
                }
                if (end - start < MIN_BAR_RANGE_MS) null else SkipRange(start, end)
            }
        }
    }

    fun plan(
        durationMs: Long,
        profile: SkipProfile? = null,
        globalIntroSeconds: Int = 0,
        globalOutroSeconds: Int = 0,
    ): SkipPlan {
        if (durationMs <= 0L) return SkipPlan()

        val intro = candidates(
            profile = profile,
            durationMs = durationMs,
            globalSeconds = globalIntroSeconds,
            fromEnd = false,
        ).firstOrNull { isUsableIntro(it.range, durationMs) }

        val outro = candidates(
            profile = profile,
            durationMs = durationMs,
            globalSeconds = globalOutroSeconds,
            fromEnd = true,
        ).firstOrNull { candidate ->
            isUsableOutro(candidate.range, durationMs) && leavesMainContent(intro?.range, candidate.range)
        }

        return SkipPlan(intro = intro, outro = outro)
    }

    fun activeAt(plan: SkipPlan, positionMs: Long): ActiveSkip? {
        plan.intro?.let { planned ->
            if (planned.range.activeAt(positionMs)) {
                return ActiveSkip(SkipSegmentKind.INTRO, planned.range, planned.origin)
            }
        }
        plan.outro?.let { planned ->
            if (planned.range.activeAt(positionMs)) {
                return ActiveSkip(SkipSegmentKind.OUTRO, planned.range, planned.origin)
            }
        }
        return null
    }

        /**
     * When the current position lies in the `[startMs - leadMs, startMs)` window before an effective skip range,
     * returns the upcoming range and remaining milliseconds; an opening intro with `startMs == 0` never returns a countdown.
     */
    fun upcomingBefore(
        plan: SkipPlan,
        positionMs: Long,
        leadMs: Long = UPCOMING_LEAD_MS,
    ): UpcomingSkip? {
        if (leadMs <= 0L || positionMs < 0L) return null
        plan.intro?.let { planned ->
            val remaining = planned.range.startMs - positionMs
            if (planned.range.isValid && remaining in 1L..leadMs) {
                return UpcomingSkip(SkipSegmentKind.INTRO, planned.range, planned.origin, remaining)
            }
        }
        plan.outro?.let { planned ->
            val remaining = planned.range.startMs - positionMs
            if (planned.range.isValid && remaining in 1L..leadMs) {
                return UpcomingSkip(SkipSegmentKind.OUTRO, planned.range, planned.origin, remaining)
            }
        }
        return null
    }

    private fun candidates(
        profile: SkipProfile?,
        durationMs: Long,
        globalSeconds: Int,
        fromEnd: Boolean,
    ): List<PlannedSkip> = buildList {
        val configured = if (fromEnd) profile?.outro else profile?.intro
        if (configured != null) {
            add(PlannedSkip(configured, SkipOrigin.CALIBRATED))
        }
        globalRange(globalSeconds, fromEnd, durationMs)?.let {
            add(PlannedSkip(it, SkipOrigin.GLOBAL))
        }
    }

    private fun isUsableIntro(range: SkipRange, durationMs: Long): Boolean =
        range.isValid &&
            range.lengthMs <= MAX_SEGMENT_MS &&
            range.endMs + MIN_MAIN_CONTENT_MS <= durationMs

    private fun isUsableOutro(range: SkipRange, durationMs: Long): Boolean =
        range.isValid &&
            range.lengthMs <= MAX_SEGMENT_MS &&
            range.endMs <= durationMs &&
            durationMs - range.startMs >= MIN_MAIN_CONTENT_MS

    /** Main content must remain between the two segments; overlapping or too-close ranges are rejected. */
    private fun leavesMainContent(intro: SkipRange?, outro: SkipRange): Boolean {
        val introEnd = intro?.endMs ?: 0L
        return outro.startMs - introEnd >= MIN_MAIN_CONTENT_MS
    }

    private fun globalRange(seconds: Int, fromEnd: Boolean, durationMs: Long): SkipRange? {
        val lengthMs = seconds.coerceIn(0, MAX_SKIP_SECONDS) * 1_000L
        if (lengthMs <= 0L) return null
        return if (fromEnd) {
            SkipRange(durationMs - lengthMs, durationMs)
        } else {
            SkipRange(0L, lengthMs)
        }
    }

    private fun SkipRange.activeAt(positionMs: Long): Boolean {
        if (!isValid || positionMs < startMs) return false
        val limit = (endMs - END_GUARD_MS).coerceAtLeast(startMs + 1L)
        return positionMs < limit
    }
}
