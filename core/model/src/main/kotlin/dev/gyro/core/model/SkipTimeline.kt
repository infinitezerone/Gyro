package dev.gyro.core.model

/** 生效区间的来源。 */
enum class SkipOrigin { CALIBRATED, GLOBAL }

/** 一段生效的区间及其来源。 */
data class PlannedSkip(
    val range: SkipRange,
    val origin: SkipOrigin,
)

/**
 * 一次解析出的完整计划：片头与片尾各自最多一个区间。
 *
 * 两段独立解析，任一可为空；为空表示既没有标定，也没有全局默认秒数。
 */
data class SkipPlan(
    val intro: PlannedSkip? = null,
    val outro: PlannedSkip? = null,
) {
    val hasAny: Boolean
        get() = intro != null || outro != null
}

/** 当前位置命中的可跳区间。 */
data class ActiveSkip(
    val kind: SkipSegmentKind,
    val range: SkipRange,
    val origin: SkipOrigin,
)

/** 即将进入的可跳区间（用于自动跳过前的倒计时预告）。 */
data class UpcomingSkip(
    val kind: SkipSegmentKind,
    val range: SkipRange,
    val origin: SkipOrigin,
    val remainingMs: Long,
)

/**
 * 跳过片头/片尾的时间轴解析，纯函数、无副作用，全部逻辑都在 `:core:model` 内闭环。
 *
 * 与视频章节完全解耦：每段按「按文件夹保存的片头/片尾设定 > 全局默认秒数」解析，
 * 再校验时长上限与正片留白。
 */
object SkipTimeline {

    /** 单段区间的硬上限，防止误标整片。 */
    const val MAX_SEGMENT_MS: Long = MAX_SKIP_SECONDS * 1_000L

    /** 跳过之后至少还要留下这么长的正片，否则视为误标。 */
    const val MIN_MAIN_CONTENT_MS: Long = 30_000L

    /** 低于 1 分钟的短视频或直播/未知时长流不显示跳过片头/片尾入口。 */
    const val MIN_CALIBRATABLE_DURATION_MS: Long = 60_000L

    private const val MIN_RANGE_GAP_MS: Long = 1_000L

    /** 距离区间末端这么近时不再提示跳过，避免刚跳完又立刻弹一次。 */
    private const val END_GUARD_MS: Long = 1_000L

    /** 自动跳过前提前预告的引导窗口（3 秒倒计时）。 */
    const val UPCOMING_LEAD_MS: Long = 3_000L

    fun supportsCalibration(durationMs: Long): Boolean = durationMs >= MIN_CALIBRATABLE_DURATION_MS

    /**
     * 单进度条双端滑块（左端设片头长度 `0..introEndMs`，右端设片尾起点 `outroStartMs..durationMs`）
     * 的端点约束：分别上限 [MAX_SEGMENT_MS]，且两端之间至少保留 [MIN_MAIN_CONTENT_MS] 正片。
     */
    fun clampIntroEndForSingleBar(
        candidateEndMs: Long,
        currentOutroStartMs: Long,
        durationMs: Long,
    ): Long {
        if (durationMs <= MIN_MAIN_CONTENT_MS) return 0L
        val maxEnd = minOf(
            MAX_SEGMENT_MS,
            currentOutroStartMs - MIN_MAIN_CONTENT_MS,
            durationMs - MIN_MAIN_CONTENT_MS,
        ).coerceAtLeast(0L)
        val clamped = candidateEndMs.coerceIn(0L, maxEnd)
        return if (clamped < MIN_RANGE_GAP_MS) 0L else clamped
    }

    fun clampOutroStartForSingleBar(
        candidateStartMs: Long,
        currentIntroEndMs: Long,
        durationMs: Long,
    ): Long {
        if (durationMs <= MIN_MAIN_CONTENT_MS) return durationMs.coerceAtLeast(0L)
        val minStart = maxOf(
            durationMs - MAX_SEGMENT_MS,
            currentIntroEndMs + MIN_MAIN_CONTENT_MS,
            MIN_MAIN_CONTENT_MS,
        ).coerceAtMost(durationMs)
        val clamped = candidateStartMs.coerceIn(minStart, durationMs)
        return if (durationMs - clamped < MIN_RANGE_GAP_MS) durationMs else clamped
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
     * 若当前位置正好位于某段有效跳过区间之前的 `[startMs - leadMs, startMs)` 窗口内，
     * 返回即将进入的区间及剩余毫秒数；`startMs == 0` 的开播片头不会返回倒计时。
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

    /** 两段之间必须留出正片；重叠或挨得太近都拒绝。 */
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
