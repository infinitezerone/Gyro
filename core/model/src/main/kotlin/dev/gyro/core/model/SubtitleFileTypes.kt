package dev.gyro.core.model

/**
 * 配套字幕文件的单一权威清单与命名匹配规则（本地扫描与远程抓取共用）。
 */
object SubtitleFileTypes {

    private val EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")
    private val STYLED_EXTENSIONS = setOf("ass", "ssa")
    private val MATCH_SEPARATORS = setOf('.', '_', '-', ' ', '[', '(')
    private val SUBTITLE_SUBDIRS = setOf("subs", "subtitles")
    private val CHINESE_ASCII_TAGS = setOf("zh", "chs", "cht", "sc", "tc", "cn", "hans", "hant")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    fun isSubtitleFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in EXTENSIONS
    }

    fun isSubtitleSubdirectory(dirName: String): Boolean =
        dirName.trim().lowercase() in SUBTITLE_SUBDIRS

    /**
     * [candidateName] 是否为视频基名 [videoBaseName] 的配套字幕：
     * 基名完全一致，或以其为前缀并紧跟 `.` / `_` / `-` / 空格 / `[` / `(` 等分隔符。
     */
    fun isMatchingSubtitle(candidateName: String, videoBaseName: String): Boolean {
        val dotIdx = candidateName.lastIndexOf('.')
        if (dotIdx <= 0) return false
        if (!isSubtitleFile(candidateName)) return false
        val candBase = candidateName.substring(0, dotIdx).lowercase()
        if (candBase == videoBaseName) return true
        return candBase.startsWith(videoBaseName) &&
            candBase.length > videoBaseName.length &&
            candBase[videoBaseName.length] in MATCH_SEPARATORS
    }

    /** 视频文件名 → 匹配用基名（去扩展名、小写）。 */
    fun videoBaseName(fileName: String): String =
        fileName.substringBeforeLast('.').lowercase()

    /**
     * 同名字幕自动挂载优先级：
     * 1. 带中文标记优先；2. 完全同名优先；3. 特效字幕（ASS/SSA）优先；4. 字母序。
     */
    fun companionPriorityComparator(videoBaseName: String): Comparator<String> {
        val normalizedBase = videoBaseName.lowercase()
        return Comparator { a, b ->
            val zhDiff = hasChineseTag(b).compareTo(hasChineseTag(a))
            if (zhDiff != 0) return@Comparator zhDiff

            val exactA = a.substringBeforeLast('.').lowercase() == normalizedBase
            val exactB = b.substringBeforeLast('.').lowercase() == normalizedBase
            val exactDiff = exactB.compareTo(exactA)
            if (exactDiff != 0) return@Comparator exactDiff

            val styledA = a.substringAfterLast('.', "").lowercase() in STYLED_EXTENSIONS
            val styledB = b.substringAfterLast('.', "").lowercase() in STYLED_EXTENSIONS
            val styledDiff = styledB.compareTo(styledA)
            if (styledDiff != 0) return@Comparator styledDiff

            String.CASE_INSENSITIVE_ORDER.compare(a, b)
        }
    }

    private fun hasChineseTag(fileName: String): Boolean {
        if (fileName.any { it == '简' || it == '繁' || it == '中' }) return true
        val stem = fileName.substringBeforeLast('.').lowercase()
        return NON_ALNUM_REGEX.split(stem).any { it in CHINESE_ASCII_TAGS }
    }
}
