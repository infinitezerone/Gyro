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

object SkipIntroOutroResolver {

    private const val MIN_CHAPTER_MS = 5_000L
    private const val MAX_CHAPTER_MS = MAX_SKIP_SECONDS * 1_000L
    private const val MIN_MAIN_CONTENT_MS = 30_000L
    private const val CHAPTER_END_GUARD_MS = 1_000L
    private const val OUTRO_END_GUARD_MS = 1_500L

    private val INTRO_ASCII_REGEX = Regex("""(?<![a-z0-9])(op|opening|intro|title\s+sequence|opening\s+theme)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
    private val INTRO_CJK_TOKENS = listOf("片头曲", "片头", "开场", "op曲", "オープニング")

    private val OUTRO_ASCII_REGEX = Regex("""(?<![a-z0-9])(ed|ending|outro|credits|end\s+credits|ending\s+theme)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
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

    fun resolveActiveSkipSegment(
        timePosMs: Long,
        durationMs: Long,
        chapters: List<ChapterInfo>,
        skipIntroSeconds: Int,
        skipOutroSeconds: Int,
    ): SkipSegment? {
        if (durationMs <= 0L || timePosMs < 0L) return null

        fun chapterRange(index: Int): Pair<Long, Long>? {
            val startMs = chapters[index].timeMs
            val endMs = chapters.getOrNull(index + 1)?.timeMs ?: durationMs
            if (endMs <= startMs) return null
            val length = endMs - startMs
            if (length !in MIN_CHAPTER_MS..MAX_CHAPTER_MS || length > durationMs / 2L) return null
            return startMs to endMs
        }

        // Priority 1: Intro chapter
        for (i in chapters.indices) {
            if (!isIntroChapterTitle(chapters[i].title)) continue
            val (startMs, endMs) = chapterRange(i) ?: continue
            if (timePosMs in startMs until (endMs - CHAPTER_END_GUARD_MS)) {
                return SkipSegment(
                    kind = SkipSegmentKind.INTRO,
                    startMs = startMs,
                    endMs = endMs,
                    fromChapter = true,
                )
            }
        }

        // Priority 2: Manual intro duration
        val clampedIntroSec = skipIntroSeconds.coerceIn(0, MAX_SKIP_SECONDS)
        if (clampedIntroSec > 0) {
            val introEndMs = clampedIntroSec * 1_000L
            if (durationMs > introEndMs + MIN_MAIN_CONTENT_MS &&
                timePosMs in 0L until (introEndMs - CHAPTER_END_GUARD_MS)
            ) {
                return SkipSegment(
                    kind = SkipSegmentKind.INTRO,
                    startMs = 0L,
                    endMs = introEndMs,
                    fromChapter = false,
                )
            }
        }

        // Priority 3: Outro chapter
        for (i in chapters.indices) {
            if (!isOutroChapterTitle(chapters[i].title)) continue
            val (startMs, endMs) = chapterRange(i) ?: continue
            if (timePosMs in startMs until (endMs - CHAPTER_END_GUARD_MS)) {
                return SkipSegment(
                    kind = SkipSegmentKind.OUTRO,
                    startMs = startMs,
                    endMs = endMs,
                    fromChapter = true,
                )
            }
        }

        // Priority 4: Manual outro duration
        val clampedOutroSec = skipOutroSeconds.coerceIn(0, MAX_SKIP_SECONDS)
        if (clampedOutroSec > 0) {
            val outroMs = clampedOutroSec * 1_000L
            val introMs = clampedIntroSec * 1_000L
            if (durationMs > introMs + outroMs + MIN_MAIN_CONTENT_MS) {
                val outroStartMs = durationMs - outroMs
                if (timePosMs in outroStartMs until (durationMs - OUTRO_END_GUARD_MS)) {
                    return SkipSegment(
                        kind = SkipSegmentKind.OUTRO,
                        startMs = outroStartMs,
                        endMs = durationMs,
                        fromChapter = false,
                    )
                }
            }
        }

        return null
    }
}
