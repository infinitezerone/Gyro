package dev.gyro.core.model

/** Single authoritative list of companion subtitle file types and naming match rules (shared by local scanning and remote fetching). */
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
     * Whether [candidateName] is a companion subtitle for the video base name [videoBaseName]:
     * an exact base-name match, or it prefixes the base name directly followed by a separator such as `.` / `_` / `-` / space / `[` / `(`.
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

    /** Video file name -> base name for matching (no extension, lowercase). */
    fun videoBaseName(fileName: String): String =
        fileName.substringBeforeLast('.').lowercase()

        /**
     * Auto-attach priority for same-name subtitles:
     * 1. Chinese-flagged first; 2. exact name match first; 3. effect subtitles (ASS/SSA) first; 4. alphabetical order.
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
