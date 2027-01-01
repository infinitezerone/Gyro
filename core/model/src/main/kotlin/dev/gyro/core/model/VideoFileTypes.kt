package dev.gyro.core.model

import java.util.Locale

/** Single authoritative list of playable video file extensions (shared by local file name parsing and remote browsing). */
object VideoFileTypes {

    private val EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "wmv", "3gp", "m3u8",
    )

    fun isPlayableVideo(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in EXTENSIONS
    }

    /** Strips a known video extension; returns the name unchanged when there is no extension or it is unknown. */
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
