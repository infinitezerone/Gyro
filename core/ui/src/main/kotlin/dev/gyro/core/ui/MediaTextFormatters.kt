package dev.gyro.core.ui

import java.util.Locale

private val KNOWN_VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "wmv", "3gp", "m3u8",
)

/** Strips known video extensions from file names and builds uppercase format badges, keeping titles clean. */
fun parseLocalTitleAndFormat(displayName: String): Pair<String, String?> {
    val dotIndex = displayName.lastIndexOf('.')
    if (dotIndex <= 0 || dotIndex >= displayName.lastIndex) {
        return displayName to null
    }
    val ext = displayName.substring(dotIndex + 1).lowercase(Locale.US)
    return if (ext in KNOWN_VIDEO_EXTENSIONS) {
        displayName.substring(0, dotIndex) to ext.uppercase(Locale.US)
    } else {
        displayName to null
    }
}

/** Parses the protocol/container format badge for a network stream URI (e.g. HLS, DASH, RTSP, HTTPS). */
fun parseStreamProtocolBadge(uriString: String): String {
    val pathPart = uriString.substringBefore('?').substringBefore('#').lowercase(Locale.US)
    return when {
        pathPart.endsWith(".m3u8") || uriString.contains(".m3u8", ignoreCase = true) -> "HLS"
        pathPart.endsWith(".mpd") || uriString.contains(".mpd", ignoreCase = true) -> "DASH"
        uriString.startsWith("rtsp://", ignoreCase = true) -> "RTSP"
        uriString.startsWith("rtmp://", ignoreCase = true) -> "RTMP"
        uriString.startsWith("https://", ignoreCase = true) -> "HTTPS"
        uriString.startsWith("http://", ignoreCase = true) -> "HTTP"
        else -> "STREAM"
    }
}

/** Removes the scheme prefix and trailing slash to build a compact readable network stream subtitle. */
fun formatStreamSubtitle(uriString: String): String =
    uriString
        .substringAfter("://", missingDelimiterValue = uriString)
        .trimEnd('/')

/**
 * Builds distinct title and subtitle for network stream list rows.
 *
 * - With a custom title: title shows it, subtitle shows `protocol · compact link`;
 * - Without a title: title shows the compact link, subtitle shows `protocol · duration/live`, avoiding repeating the URL in both lines.
 */
fun buildNetworkStreamRowText(
    title: String,
    uriString: String,
    protocol: String,
    durationLabel: String,
): Pair<String, String> {
    val cleanUrl = formatStreamSubtitle(uriString).ifBlank { uriString }
    return if (title.isNotBlank()) {
        title.trim() to "$protocol · $cleanUrl"
    } else {
        cleanUrl to "$protocol · $durationLabel"
    }
}
