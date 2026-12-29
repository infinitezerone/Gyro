package dev.gyro.core.model

/**
 * Lightweight descriptor of an embedded text subtitle stream probed from a media container.
 */
data class EmbeddedSubtitleTrack(
    val ordinal: Int,
    val codec: String,
    val language: String? = null,
    val title: String? = null,
) {
    val isStyledAss: Boolean
        get() = codec.equals("ass", ignoreCase = true) || codec.equals("ssa", ignoreCase = true)
}

private val VIDEO_EXTENSION_REGEX = Regex(
    """\.(mp4|mkv|avi|mov|wmv|flv|webm|m4v|ts|m2ts|rmvb|rm|mpg|mpeg|3gp|vob|ogm|divx)$""",
    RegexOption.IGNORE_CASE,
)

/**
 * Builds a sanitized default filename `<media>.<lang|title>.<ext>` for SAF subtitle export.
 */
fun buildEmbeddedSubtitleExportFilename(
    mediaTitle: String,
    trackLang: String?,
    trackTitle: String?,
    extension: String,
): String {
    val sanitizedBase = mediaTitle.trim()
        .replace(VIDEO_EXTENSION_REGEX, "")
        .replace(Regex("""[\\/:*?"<>|]+"""), "_")
        .trim()
        .ifBlank { "subtitle" }
        .take(64)
    val rawSuffix = trackLang?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
        ?: trackTitle?.trim()?.takeIf { it.isNotBlank() }?.take(24)
    val sanitizedSuffix = rawSuffix
        ?.replace(Regex("""[\\/:*?"<>|]+"""), "_")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val cleanExt = extension.trimStart('.').ifBlank { "srt" }
    return if (sanitizedSuffix != null) {
        "$sanitizedBase.$sanitizedSuffix.$cleanExt"
    } else {
        "$sanitizedBase.$cleanExt"
    }
}
