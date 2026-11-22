package dev.gyro.feature.home.component

import java.util.Locale

private val KNOWN_VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "webm", "mov", "avi", "flv", "ts", "m4v", "wmv", "3gp", "m3u8",
)

/**
 * 从文件名剥离已知视频扩展名并生成大写格式徽章，使标题保持清爽。
 */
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

/**
 * 解析网络流 URI 对应的协议/封装格式徽章（如 HLS、DASH、RTSP、HTTPS）。
 */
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

/**
 * 去除协议前缀与尾部斜杠，生成紧凑可读的网络流副标题。
 */
fun formatStreamSubtitle(uriString: String): String =
    uriString
        .substringAfter("://", missingDelimiterValue = uriString)
        .trimEnd('/')

/**
 * 为网络流列表行构建不重复的主标题与副标题。
 *
 * - 有自定义标题时：主标题显示名称，副标题显示 `协议 · 精简链接`；
 * - 无标题时：主标题显示精简链接，副标题显示 `协议 · 时长/直播`，避免 URL 在主副标题重复出现。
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
