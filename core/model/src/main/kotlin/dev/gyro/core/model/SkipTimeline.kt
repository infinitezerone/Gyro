package dev.gyro.core.model

/** 生效区间的来源，用于让 UI 说明「这一段是谁定的」。 */
enum class SkipOrigin { CALIBRATED, GLOBAL, CHAPTER }

/** 一段生效的区间及其来源。 */
data class PlannedSkip(
    val range: SkipRange,
    val origin: SkipOrigin,
)

/** 标定界面双端滑块的可视时间窗口 `[startMs, endMs]`。 */
data class SkipCalibrationWindow(
    val startMs: Long,
    val endMs: Long,
) {
    val spanMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

/**
 * 一次解析出的完整计划：片头与片尾各自最多一个区间。
 *
 * 两段独立解析，任一可为空；为空表示既没有标定，也没有可用的章节或全局默认。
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
 * 核心约定：**每段只取一个来源**，按「单集/剧集标定 > 章节识别 > 全局默认」解析后，再判断
 * 当前位置是否落在该区间内。旧实现是位置相关的多来源回退——没有命中章节时用全局秒数，
 * 于是「有 OP 章节但前面还有冷开场」的片子会被全局秒数误吞正片开头。单一来源没有这个问题。
 *
 * 章节识别因此降级为「建议」：一旦某个作用域有用户标定，它就不再静默生效。
 */
object SkipTimeline {

    /** 单段区间的硬上限，防止误标整片。 */
    const val MAX_SEGMENT_MS: Long = MAX_SKIP_SECONDS * 1_000L

    /** 跳过之后至少还要留下这么长的正片，否则视为误标。 */
    const val MIN_MAIN_CONTENT_MS: Long = 30_000L

    /** 低于 1 分钟的短视频或直播/未知时长流不显示跳过片头/片尾入口。 */
    const val MIN_CALIBRATABLE_DURATION_MS: Long = 60_000L

    /** 8 分钟以内的视频直接在整条时间轴上标定；更长视频自动放大到前/后 6 分钟窗口。 */
    const val CALIBRATION_WINDOW_THRESHOLD_MS: Long = 480_000L
    const val CALIBRATION_WINDOW_MAX_MS: Long = 360_000L
    private const val MIN_RANGE_GAP_MS: Long = 1_000L
    private const val DEFAULT_TAP_SEGMENT_MS: Long = 90_000L
    private const val WINDOW_EXPAND_PADDING_MS: Long = 30_000L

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

    /**
     * 按视频总时长自适应给出双端滑块的显示窗口：
     * - 8 分钟以内覆盖全片；
     * - 长视频默认聚焦片头前 6 分钟或片尾后 6 分钟，如有更远已标定区间则自动扩展包住。
     */
    fun calibrationWindow(
        kind: SkipSegmentKind,
        durationMs: Long,
        currentRange: SkipRange? = null,
    ): SkipCalibrationWindow {
        if (durationMs <= 0L) return SkipCalibrationWindow(0L, 0L)
        if (durationMs <= CALIBRATION_WINDOW_THRESHOLD_MS) {
            return SkipCalibrationWindow(0L, durationMs)
        }
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val rangeEdge = currentRange?.endMs?.let { it + WINDOW_EXPAND_PADDING_MS } ?: 0L
                val endMs = maxOf(CALIBRATION_WINDOW_MAX_MS, rangeEdge).coerceIn(0L, durationMs)
                SkipCalibrationWindow(0L, endMs)
            }
            SkipSegmentKind.OUTRO -> {
                val baseStart = (durationMs - CALIBRATION_WINDOW_MAX_MS).coerceAtLeast(0L)
                val rangeEdge = currentRange?.startMs?.let { (it - WINDOW_EXPAND_PADDING_MS).coerceAtLeast(0L) }
                    ?: durationMs
                val startMs = minOf(baseStart, rangeEdge).coerceIn(0L, durationMs)
                SkipCalibrationWindow(startMs, durationMs)
            }
        }
    }

    /**
     * 钳制拖拽或微调后的起止端点，保证满足 [MAX_SEGMENT_MS] 上限及片头/片尾之间
     * 至少留出 [MIN_MAIN_CONTENT_MS] 正片。
     */
    fun clampRangeForCalibration(
        kind: SkipSegmentKind,
        candidateStartMs: Long,
        candidateEndMs: Long,
        adjustStart: Boolean,
        durationMs: Long,
        siblingRange: SkipRange? = null,
    ): SkipRange {
        val safeDuration = durationMs.coerceAtLeast(MIN_RANGE_GAP_MS)
        val gap = minOf(MIN_RANGE_GAP_MS, safeDuration)
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val minStart = 0L
                val maxEndLimit = minOf(
                    safeDuration - MIN_MAIN_CONTENT_MS,
                    (siblingRange?.startMs ?: safeDuration) - MIN_MAIN_CONTENT_MS,
                ).coerceAtLeast(gap)
                if (adjustStart) {
                    val end = candidateEndMs.coerceIn(gap, maxEndLimit)
                    val minAllowedStart = maxOf(minStart, end - MAX_SEGMENT_MS)
                    val start = candidateStartMs.coerceIn(minAllowedStart, (end - gap).coerceAtLeast(minAllowedStart))
                    SkipRange(start, end)
                } else {
                    val start = candidateStartMs.coerceIn(minStart, (maxEndLimit - gap).coerceAtLeast(minStart))
                    val minAllowedEnd = start + gap
                    val maxAllowedEnd = minOf(maxEndLimit, start + MAX_SEGMENT_MS).coerceAtLeast(minAllowedEnd)
                    val end = candidateEndMs.coerceIn(minAllowedEnd, maxAllowedEnd)
                    SkipRange(start, end)
                }
            }
            SkipSegmentKind.OUTRO -> {
                val minStartLimit = ((siblingRange?.endMs ?: 0L) + MIN_MAIN_CONTENT_MS)
                    .coerceIn(0L, (safeDuration - gap).coerceAtLeast(0L))
                val maxStartForMainContent = (safeDuration - MIN_MAIN_CONTENT_MS).coerceAtLeast(minStartLimit)
                if (adjustStart) {
                    val end = candidateEndMs.coerceIn(minStartLimit + gap, safeDuration)
                    val minAllowedStart = maxOf(minStartLimit, end - MAX_SEGMENT_MS)
                    val maxAllowedStart = minOf(end - gap, maxStartForMainContent).coerceAtLeast(minAllowedStart)
                    val start = candidateStartMs.coerceIn(minAllowedStart, maxAllowedStart)
                    SkipRange(start, end)
                } else {
                    val start = candidateStartMs.coerceIn(minStartLimit, maxStartForMainContent)
                    val minAllowedEnd = start + gap
                    val maxAllowedEnd = minOf(safeDuration, start + MAX_SEGMENT_MS).coerceAtLeast(minAllowedEnd)
                    val end = candidateEndMs.coerceIn(minAllowedEnd, maxAllowedEnd)
                    SkipRange(start, end)
                }
            }
        }
    }

    /** 未设定区间时在轨道上点按生成的初始范围。 */
    fun defaultRangeFromTap(
        kind: SkipSegmentKind,
        tapMs: Long,
        durationMs: Long,
        siblingRange: SkipRange? = null,
    ): SkipRange {
        val clampedTap = tapMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
        return when (kind) {
            SkipSegmentKind.INTRO -> {
                val start = if (clampedTap <= DEFAULT_TAP_SEGMENT_MS * 2L) 0L else clampedTap - DEFAULT_TAP_SEGMENT_MS
                val end = if (clampedTap <= DEFAULT_TAP_SEGMENT_MS * 2L) {
                    clampedTap.coerceAtLeast(15_000L)
                } else {
                    clampedTap
                }
                clampRangeForCalibration(kind, start, end, adjustStart = false, durationMs = durationMs, siblingRange = siblingRange)
            }
            SkipSegmentKind.OUTRO -> {
                val start = clampedTap.coerceAtMost((durationMs - 15_000L).coerceAtLeast(0L))
                val end = durationMs
                clampRangeForCalibration(kind, start, end, adjustStart = true, durationMs = durationMs, siblingRange = siblingRange)
            }
        }
    }

    private const val MIN_CHAPTER_MS: Long = 5_000L

    /** 距离区间末端这么近时不再提示跳过，避免刚跳完又立刻弹一次。 */
    private const val END_GUARD_MS: Long = 1_000L

    /** 自动跳过前提前预告的引导窗口（3 秒倒计时）。 */
    const val UPCOMING_LEAD_MS: Long = 3_000L

    fun plan(
        durationMs: Long,
        profile: SkipProfile? = null,
        chapters: List<ChapterInfo> = emptyList(),
        globalIntroSeconds: Int = 0,
        globalOutroSeconds: Int = 0,
    ): SkipPlan {
        if (durationMs <= 0L) return SkipPlan()

        val intro = candidates(
            profile = profile,
            chapters = chapters,
            durationMs = durationMs,
            globalSeconds = globalIntroSeconds,
            fromEnd = false,
        ).firstOrNull { isUsableIntro(it.range, durationMs) }

        val outro = candidates(
            profile = profile,
            chapters = chapters,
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
        chapters: List<ChapterInfo>,
        durationMs: Long,
        globalSeconds: Int,
        fromEnd: Boolean,
    ): List<PlannedSkip> = buildList {
        val configured = if (fromEnd) profile?.outro else profile?.intro
        if (configured != null) {
            add(PlannedSkip(configured, SkipOrigin.CALIBRATED))
        }
        chapterRange(chapters, durationMs, isIntro = !fromEnd)?.let {
            add(PlannedSkip(it, SkipOrigin.CHAPTER))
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

    /**
     * 章节区间：从命中章节起到下一章（或片尾）。
     * 过短/过长/超过全片一半的章节一律忽略——那多半是章节切得稀碎或整片只有一个章节。
     */
    private fun chapterRange(
        chapters: List<ChapterInfo>,
        durationMs: Long,
        isIntro: Boolean,
    ): SkipRange? {
        for (index in chapters.indices) {
            val chapter = chapters[index]
            val matches = if (isIntro) {
                SkipIntroOutroResolver.isIntroChapterTitle(chapter.title)
            } else {
                SkipIntroOutroResolver.isOutroChapterTitle(chapter.title)
            }
            if (!matches) continue

            val startMs = chapter.timeMs
            val endMs = chapters.getOrNull(index + 1)?.timeMs ?: durationMs
            val length = endMs - startMs
            if (length < MIN_CHAPTER_MS || length > MAX_SEGMENT_MS || length > durationMs / 2L) continue
            return SkipRange(startMs, endMs)
        }
        return null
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
