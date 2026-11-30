package dev.gyro.core.model

/** 生效区间的来源，用于让 UI 说明「这一段是谁定的」。 */
enum class SkipOrigin { FILE, SERIES, GLOBAL, CHAPTER }

/** 一段生效的区间及其来源。 */
data class PlannedSkip(
    val range: SkipRange,
    val origin: SkipOrigin,
)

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

    private const val MIN_CHAPTER_MS: Long = 5_000L

    /** 距离区间末端这么近时不再提示跳过，避免刚跳完又立刻弹一次。 */
    private const val END_GUARD_MS: Long = 1_000L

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

    private fun candidates(
        profile: SkipProfile?,
        chapters: List<ChapterInfo>,
        durationMs: Long,
        globalSeconds: Int,
        fromEnd: Boolean,
    ): List<PlannedSkip> = buildList {
        val configured = if (fromEnd) profile?.outro else profile?.intro
        val level = profile?.level
        if (configured != null && level != null) {
            add(PlannedSkip(configured, level.toOrigin()))
        }
        chapterRange(chapters, durationMs, isIntro = !fromEnd)?.let {
            add(PlannedSkip(it, SkipOrigin.CHAPTER))
        }
        globalRange(globalSeconds, fromEnd, durationMs)?.let {
            add(PlannedSkip(it, SkipOrigin.GLOBAL))
        }
    }

    private fun SkipScopeLevel.toOrigin(): SkipOrigin = when (this) {
        SkipScopeLevel.FILE -> SkipOrigin.FILE
        SkipScopeLevel.SERIES -> SkipOrigin.SERIES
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
