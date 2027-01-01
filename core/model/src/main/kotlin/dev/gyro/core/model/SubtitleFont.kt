package dev.gyro.core.model

import java.util.Locale

const val SUBTITLE_FONTS_DIR_NAME = "sub_fonts"

val SUPPORTED_SUBTITLE_FONT_EXTENSIONS: Set<String> = setOf("ttf", "otf", "ttc", "otc")

/** Max fonts per folder import; excess is truncated and reported in the confirmation dialog. */
const val MAX_SUBTITLE_FONT_IMPORT_FILES: Int = 200

data class SubtitleFont(
    val fileName: String,
    val sizeBytes: Long,
    /** Absolute path of the font file for rendering list previews; null when unavailable. */
    val absolutePath: String? = null,
    /** Family name from the name table, which libass matches for `sub-font`; null when parsing fails. */
    val familyName: String? = null,
)

data class SubtitleFontImportResult(
    val importedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
)

/**
 * Scan result before importing a folder.
 *
 * @property fontCount importable font count (already truncated to the limit).
 * @property otherCount ignored non-font file count.
 * @property truncated whether the folder's font count exceeds [MAX_SUBTITLE_FONT_IMPORT_FILES].
 */
data class SubtitleFontFolderScan(
    val fontCount: Int = 0,
    val otherCount: Int = 0,
    val truncated: Boolean = false,
) {
    val isEmpty: Boolean get() = fontCount == 0
}

fun sanitizeSubtitleFontFileName(rawName: String?): String? {
    val leaf = rawName
        ?.substringAfterLast('/')
        ?.substringAfterLast('\\')
        ?.trim()
        ?: return null
    if (leaf.isEmpty() || leaf == "." || leaf == "..") return null
    if (leaf.any { it.code in 0x00..0x1F || it.code == 0x7F }) return null
    val dotIndex = leaf.lastIndexOf('.')
    if (dotIndex <= 0 || dotIndex >= leaf.lastIndex) return null
    val stem = leaf.substring(0, dotIndex).trim()
    val ext = leaf.substring(dotIndex + 1).lowercase()
    if (stem.isEmpty() || ext !in SUPPORTED_SUBTITLE_FONT_EXTENSIONS) return null
    return leaf
}

fun isSupportedSubtitleFontFileName(rawName: String?): Boolean =
    sanitizeSubtitleFontFileName(rawName) != null

/** Font name for list titles: extension removed, original casing kept. */
fun subtitleFontDisplayName(fileName: String): String =
    fileName.substringBeforeLast('.', fileName)

/** Format tag for list metadata (TTF / OTF / TTC / OTC); empty string when there is no extension. */
fun subtitleFontFormat(fileName: String): String =
    fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)

private val VALID_SFNT_MAGICS: Set<Int> = setOf(
    0x00010000, // TrueType (.ttf)
    0x4F54544F, // OTTO (.otf)
    0x74746366, // ttcf (.ttc/.otc)
    0x74727565, // true (Apple TrueType)
    0x74797031, // typ1 (PostScript SFNT)
)

fun hasValidFontHeader(header: ByteArray, length: Int): Boolean {
    if (length < 4 || header.size < 4) return false
    val magic = ((header[0].toInt() and 0xFF) shl 24) or
        ((header[1].toInt() and 0xFF) shl 16) or
        ((header[2].toInt() and 0xFF) shl 8) or
        (header[3].toInt() and 0xFF)
    return magic in VALID_SFNT_MAGICS
}
