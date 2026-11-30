package dev.gyro.core.model

const val MAX_SKIP_SECONDS = 300

enum class SkipSegmentKind {
    INTRO,
    OUTRO,
}

data class SkipSegment(
    val kind: SkipSegmentKind,
    val startMs: Long,
    val endMs: Long,
    val fromChapter: Boolean,
)

/**
 * 章节标题识别 + 旧入口的兼容层。
 *
 * 时间轴的优先级与边界判定已收敛到 [SkipTimeline]；这里只保留章节标题匹配规则，
 * 以及一个把旧签名映射到新解析器的适配方法，供尚未接线标定的调用方过渡使用。
 */
object SkipIntroOutroResolver {

    private val INTRO_ASCII_REGEX = Regex(
        """(?<![a-z0-9])(op|opening|intro|title\s+sequence|opening\s+theme)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val INTRO_CJK_TOKENS = listOf("片头曲", "片头", "开场", "op曲", "オープニング")

    private val OUTRO_ASCII_REGEX = Regex(
        """(?<![a-z0-9])(ed|ending|outro|credits|end\s+credits|ending\s+theme)(?![a-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val OUTRO_CJK_TOKENS = listOf("片尾曲", "片尾", "演职员表", "鸣谢", "ed曲", "エンディング")

    fun isIntroChapterTitle(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return false
        if (INTRO_ASCII_REGEX.containsMatchIn(trimmed)) return true
        val lower = trimmed.lowercase()
        return INTRO_CJK_TOKENS.any { lower.contains(it) }
    }

    fun isOutroChapterTitle(title: String): Boolean {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return false
        if (OUTRO_ASCII_REGEX.containsMatchIn(trimmed)) return true
        val lower = trimmed.lowercase()
        return OUTRO_CJK_TOKENS.any { lower.contains(it) }
    }

    /**
     * 过渡适配：只带全局秒数、没有作用域标定时走这条。语义已改为「每段单一来源」，
     * 因此有章节的片子不会再被全局秒数误吞冷开场。
     */
    fun resolveActiveSkipSegment(
        timePosMs: Long,
        durationMs: Long,
        chapters: List<ChapterInfo>,
        skipIntroSeconds: Int,
        skipOutroSeconds: Int,
    ): SkipSegment? {
        val plan = SkipTimeline.plan(
            durationMs = durationMs,
            profile = null,
            chapters = chapters,
            globalIntroSeconds = skipIntroSeconds,
            globalOutroSeconds = skipOutroSeconds,
        )
        val active = SkipTimeline.activeAt(plan, timePosMs) ?: return null
        return SkipSegment(
            kind = active.kind,
            startMs = active.range.startMs,
            endMs = active.range.endMs,
            fromChapter = active.origin == SkipOrigin.CHAPTER,
        )
    }
}
