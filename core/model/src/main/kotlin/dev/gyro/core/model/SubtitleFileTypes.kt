package dev.gyro.core.model

/**
 * 配套字幕文件的单一权威清单与命名匹配规则（本地扫描与远程抓取共用）。
 */
object SubtitleFileTypes {

    private val EXTENSIONS = setOf("srt", "ass", "ssa", "vtt")

    fun isSubtitleFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in EXTENSIONS
    }

    /**
     * [candidateName] 是否为视频基名 [videoBaseName] 的配套字幕：
     * 基名完全一致，或以其为前缀跟 `.`（语言标签）或 `_`（多版本标签）。
     */
    fun isMatchingSubtitle(candidateName: String, videoBaseName: String): Boolean {
        val dotIdx = candidateName.lastIndexOf('.')
        if (dotIdx <= 0) return false
        if (!isSubtitleFile(candidateName)) return false
        val candBase = candidateName.substring(0, dotIdx).lowercase()
        return candBase == videoBaseName ||
            candBase.startsWith("$videoBaseName.") ||
            candBase.startsWith("${videoBaseName}_")
    }

    /** 视频文件名 → 匹配用基名（去扩展名、小写）。 */
    fun videoBaseName(fileName: String): String =
        fileName.substringBeforeLast('.').lowercase()
}
