package dev.gyro.core.model

import java.util.Locale

const val SUBTITLE_FONTS_DIR_NAME = "sub_fonts"

val SUPPORTED_SUBTITLE_FONT_EXTENSIONS: Set<String> = setOf("ttf", "otf", "ttc", "otc")

/** 单次文件夹导入的字体数量上限，超过即截断并在确认弹窗里提示。 */
const val MAX_SUBTITLE_FONT_IMPORT_FILES: Int = 200

data class SubtitleFont(
    val fileName: String,
    val sizeBytes: Long,
    /** 字体文件的绝对路径，供列表用该字体渲染预览；拿不到时为 null。 */
    val absolutePath: String? = null,
    /** name 表里的家族名，libass 按它匹配 `sub-font`；解析失败时为 null。 */
    val familyName: String? = null,
)

data class SubtitleFontImportResult(
    val importedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
)

/**
 * 文件夹导入前的扫描结果。
 *
 * @property fontCount 可导入的字体数量（已按上限截断）。
 * @property otherCount 被忽略的非字体文件数量。
 * @property truncated 文件夹内字体数量超过 [MAX_SUBTITLE_FONT_IMPORT_FILES]。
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

/** 列表标题用的字体名：去掉扩展名，保留原始大小写。 */
fun subtitleFontDisplayName(fileName: String): String =
    fileName.substringBeforeLast('.', fileName)

/** 列表元信息用的格式标签（TTF / OTF / TTC / OTC），无扩展名时返回空串。 */
fun subtitleFontFormat(fileName: String): String =
    fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)

fun hasValidFontHeader(header: ByteArray, length: Int): Boolean {
    if (length < 4 || header.size < 4) return false
    val b0 = header[0].toInt() and 0xFF
    val b1 = header[1].toInt() and 0xFF
    val b2 = header[2].toInt() and 0xFF
    val b3 = header[3].toInt() and 0xFF
    return when {
        b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00 -> true // TrueType (.ttf)
        b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F -> true // OTTO (.otf)
        b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66 -> true // ttcf (.ttc/.otc)
        b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65 -> true // true (Apple TrueType)
        b0 == 0x74 && b1 == 0x79 && b2 == 0x70 && b3 == 0x31 -> true // typ1 (PostScript SFNT)
        else -> false
    }
}
