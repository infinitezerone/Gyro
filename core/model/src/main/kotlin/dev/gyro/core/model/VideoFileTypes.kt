package dev.gyro.core.model

import java.util.Locale

/**
 * 可播放视频文件扩展名的单一权威清单（本地文件名解析与远程浏览共用）。
 */
object VideoFileTypes {

    private val EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "wmv", "3gp", "m3u8",
    )

    fun isPlayableVideo(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in EXTENSIONS
    }

    /** 去掉已知视频扩展名；无扩展名或未知扩展名原样返回。 */
    fun stripExtension(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return if (ext in EXTENSIONS) {
            fileName.substringBeforeLast('.', missingDelimiterValue = fileName)
        } else {
            fileName
        }
    }

    /** Returns the MIME type for known video container extensions, or `null` if unknown. */
    fun videoMimeTypeForFileNameOrNull(fileName: String): String? =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "ts", "m2ts", "mts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            "3gp" -> "video/3gpp"
            "wmv" -> "video/x-ms-wmv"
            else -> null
        }
}
