package dev.gyro.core.model

import dev.gyro.core.model.MediaUrlTitleExtractor
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedStreamInput(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val fromCurl: Boolean = false,
    val schemeInferred: Boolean = false,
)

data class StreamBadgeInfo(
    val label: String,
    val isLiveLikely: Boolean = false,
)

enum class StreamUrlKind {
    DIRECT_STREAM,
    NON_MEDIA_FILE,
    WEB_PAGE,
    UNKNOWN_HTTP,
}

/** Smart network stream parsing and format detection: plain URLs, extraction from mixed text, cURL command splitting, schemeless address completion and title derivation. */
object StreamUrlParser {

    val SUPPORTED_SCHEMES = setOf(
        "http", "https", "rtsp", "rtmp", "rtmps",
        "mms", "mmsh", "ftp", "srt", "udp", "rtp",
    )

    private val SCHEME_ALTERNATION = SUPPORTED_SCHEMES.joinToString("|")
    private val URL_EXTRACT_REGEX = Regex(
        """(?i)\b(?:$SCHEME_ALTERNATION)://[^\s<>"'`]+""",
    )
    private val TRAILING_NOISE_CHARS = setOf(
        '.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\'', '`',
        '。', '，', '；', '：', '！', '？', '）', '】', '》', '」', '”', '’',
    )
    private val IPV4_OR_LOCALHOST_REGEX = Regex(
        """^(?:localhost|(?:\d{1,3}\.){3}\d{1,3})(?::\d{1,5})?(?:/.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val DOMAIN_WITHOUT_SCHEME_REGEX = Regex(
        """^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+(?::\d{1,5})?(?:/.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val CURL_COMMAND_REGEX = Regex("""(^|\s)curl(\s|$)""", RegexOption.IGNORE_CASE)
    private val GENERIC_STREAM_FILENAMES = setOf(
        "index.m3u8", "playlist.m3u8", "master.m3u8", "stream.m3u8", "chunklist.m3u8",
        "manifest.mpd", "index.mpd",
    )
    private val PERCENT_ENCODED_REGEX = Regex("%[0-9A-Fa-f]{2}")
    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        ".m3u8", ".m3u", ".pls", ".mpd", ".mp4", ".m4v", ".mkv", ".webm", ".ts", ".mov",
        ".flv", ".avi", ".wmv", ".rmvb", ".3gp", ".ogg", ".ogv",
        ".mp3", ".aac", ".flac", ".wav", ".opus", ".m4a",
    )
    private val NON_MEDIA_EXTENSIONS = setOf(
        ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".bmp", ".ico",
        ".pdf", ".zip", ".rar", ".7z", ".tar", ".gz", ".apk", ".exe", ".dmg",
        ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
        ".css", ".js", ".json", ".xml", ".txt", ".md",
    )
    private val WEB_PAGE_EXTENSIONS = setOf(".html", ".htm", ".php", ".asp", ".aspx", ".jsp")
    private val KNOWN_WEB_VIDEO_HOSTS = setOf(
        "x.com", "twitter.com", "youtube.com", "youtu.be", "bilibili.com", "b23.tv",
        "twitch.tv", "vimeo.com", "dailymotion.com", "tiktok.com", "douyin.com",
        "weibo.com", "xiaohongshu.com", "instagram.com",
    )

    fun isValidStreamUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val colonIdx = trimmed.indexOf("://")
        if (colonIdx <= 0) return false
        val scheme = trimmed.substring(0, colonIdx).lowercase()
        val rest = trimmed.substring(colonIdx + 3)
        if (scheme !in SUPPORTED_SCHEMES || rest.isEmpty()) return false
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty()) return false
        if (hostPort.startsWith('[')) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket <= 1) return false
            val portPart = hostPort.substring(closeBracket + 1)
            if (portPart.isNotEmpty()) {
                if (!portPart.startsWith(':')) return false
                val port = portPart.substring(1).toIntOrNull() ?: return false
                if (port !in 1..65535) return false
            }
            return true
        }
        val colonPortIdx = hostPort.indexOf(':')
        if (colonPortIdx == 0) return false
        if (colonPortIdx > 0) {
            val port = hostPort.substring(colonPortIdx + 1).toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }
        return true
    }

    fun classifyStreamUrl(url: String): StreamUrlKind {
        val resolved = parseSmartInput(url)?.url ?: url.trim()
        val scheme = resolved.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") {
            return StreamUrlKind.DIRECT_STREAM
        }
        val afterScheme = resolved.substringAfter("://", "")
        val pathWithoutQuery = afterScheme
            .substringAfter('/', missingDelimiterValue = "")
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()
        val fileExtension = pathWithoutQuery.substringAfterLast('/', pathWithoutQuery)
            .let { seg -> if ('.' in seg) ".${seg.substringAfterLast('.')}" else "" }

        return when {
            fileExtension in DIRECT_MEDIA_EXTENSIONS -> StreamUrlKind.DIRECT_STREAM
            fileExtension in NON_MEDIA_EXTENSIONS -> StreamUrlKind.NON_MEDIA_FILE
            fileExtension in WEB_PAGE_EXTENSIONS -> StreamUrlKind.WEB_PAGE
            pathWithoutQuery.isEmpty() || pathWithoutQuery == "/" -> StreamUrlKind.WEB_PAGE
            isKnownWebVideoHost(extractHost(resolved)) -> StreamUrlKind.WEB_PAGE
            else -> StreamUrlKind.UNKNOWN_HTTP
        }
    }

    private fun extractHost(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        return if (hostPort.startsWith('[')) {
            hostPort.substringAfter('[').substringBefore(']').lowercase()
        } else {
            hostPort.substringBefore(':').lowercase()
        }
    }

    private fun isKnownWebVideoHost(host: String): Boolean =
        KNOWN_WEB_VIDEO_HOSTS.any { domain -> host == domain || host.endsWith(".$domain") }

    fun parseSmartInput(raw: String): ParsedStreamInput? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        if (CURL_COMMAND_REGEX.containsMatchIn(trimmed)) {
            parseCurlCommand(trimmed)?.let { return it }
        }

        extractFirstUrl(trimmed)?.let { extracted ->
            return ParsedStreamInput(url = extracted)
        }

        if (!trimmed.any { it.isWhitespace() } && "://" !in trimmed) {
            when {
                IPV4_OR_LOCALHOST_REGEX.matches(trimmed) -> {
                    val candidate = "http://$trimmed"
                    if (isValidStreamUrl(candidate)) {
                        return ParsedStreamInput(url = candidate, schemeInferred = true)
                    }
                }
                DOMAIN_WITHOUT_SCHEME_REGEX.matches(trimmed) -> {
                    val candidate = "https://$trimmed"
                    if (isValidStreamUrl(candidate)) {
                        return ParsedStreamInput(url = candidate, schemeInferred = true)
                    }
                }
            }
        }

        return null
    }

    fun isLikelyPlaylistUrl(url: String): Boolean {
        val resolved = parseSmartInput(url)?.url ?: return false
        val scheme = resolved.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return false
        val pathWithoutQuery = resolved
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()
        return pathWithoutQuery.endsWith(".m3u") ||
            pathWithoutQuery.endsWith(".m3u8") ||
            pathWithoutQuery.endsWith(".pls")
    }

    /**
     * Whether a URL points to an HTTP(S) HLS playlist (`.m3u8`), ignoring query/fragment parts.
     */
    fun isHlsPlaylistUrl(url: String): Boolean {
        val resolved = parseSmartInput(url)?.url ?: return false
        val scheme = resolved.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return false
        val pathWithoutQuery = resolved
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()
        return pathWithoutQuery.endsWith(".m3u8")
    }

    /**
     * Whether a M3U playlist entry can be queued as a direct HTTP file download. HLS/DASH
     * manifests are excluded: they are playlists of segments, not a single ranged file.
     */
    fun isDirectFileDownloadUrl(url: String): Boolean {
        val scheme = url.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (isLikelyPlaylistUrl(url)) return false
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return !path.endsWith(".mpd")
    }

    /**
     * Whether an HTTP(S) URL is eligible for offline download via direct range download or HLS VOD.
     */
    fun isDownloadableHttpUrl(url: String): Boolean =
        isDirectFileDownloadUrl(url) || isHlsPlaylistUrl(url)

    fun formatHeaders(headers: Map<String, String>): String =
        headers.entries.joinToString("\n") { (k, v) -> "$k: $v" }

    private val EXTENSION_BADGES: List<Pair<String, StreamBadgeInfo>> = listOf(
        ".m3u8" to StreamBadgeInfo("HLS · m3u8", isLiveLikely = true),
        ".m3u" to StreamBadgeInfo("HLS · m3u8", isLiveLikely = true),
        ".mpd" to StreamBadgeInfo("DASH · mpd", isLiveLikely = true),
        ".flv" to StreamBadgeInfo("FLV", isLiveLikely = true),
        ".mp4" to StreamBadgeInfo("MP4"),
        ".m4v" to StreamBadgeInfo("M4V"),
        ".mkv" to StreamBadgeInfo("MKV"),
        ".webm" to StreamBadgeInfo("WEBM"),
        ".ts" to StreamBadgeInfo("TS"),
        ".mov" to StreamBadgeInfo("MOV"),
    )

    private val SCHEME_BADGES: Map<String, StreamBadgeInfo> = mapOf(
        "rtsp" to StreamBadgeInfo("RTSP", isLiveLikely = true),
        "rtmp" to StreamBadgeInfo("RTMP", isLiveLikely = true),
        "rtmps" to StreamBadgeInfo("RTMP", isLiveLikely = true),
        "srt" to StreamBadgeInfo("SRT", isLiveLikely = true),
        "udp" to StreamBadgeInfo("UDP / RTP", isLiveLikely = true),
        "rtp" to StreamBadgeInfo("UDP / RTP", isLiveLikely = true),
        "http" to StreamBadgeInfo("HTTP"),
        "https" to StreamBadgeInfo("HTTP"),
    )

    private val CURL_HEADER_FLAGS: Map<String, String> = mapOf(
        "-A" to "User-Agent",
        "--user-agent" to "User-Agent",
        "-e" to "Referer",
        "--referer" to "Referer",
        "-b" to "Cookie",
        "--cookie" to "Cookie",
    )

    private val CURL_SKIP_ARG_FLAGS: Set<String> = setOf(
        "-X", "--request", "--data", "-d", "--data-raw",
    )

    fun detectFormatBadge(url: String): StreamBadgeInfo? {
        val resolved = parseSmartInput(url)?.url ?: return null
        val scheme = resolved.substringBefore("://").lowercase()
        val pathWithoutQuery = resolved.substringBefore('?').substringBefore('#').lowercase()

        if (pathWithoutQuery.endsWith(".m3u8") || pathWithoutQuery.endsWith(".m3u") || pathWithoutQuery.endsWith(".mpd")) {
            return EXTENSION_BADGES.first { (ext, _) -> pathWithoutQuery.endsWith(ext) }.second
        }
        return SCHEME_BADGES[scheme]?.takeIf { scheme != "http" && scheme != "https" }
            ?: EXTENSION_BADGES.firstOrNull { (ext, _) -> pathWithoutQuery.endsWith(ext) }?.second
            ?: SCHEME_BADGES[scheme]
            ?: StreamBadgeInfo(scheme.uppercase(), isLiveLikely = true)
    }

    fun inferTitleFromUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        val hasDirectScheme = SUPPORTED_SCHEMES.any { trimmed.startsWith("$it://", ignoreCase = true) }
        val resolved = if (hasDirectScheme) trimmed else (parseSmartInput(trimmed)?.url ?: trimmed)
        MediaUrlTitleExtractor.extractFromUrl(resolved)
            ?.takeIf { !MediaUrlTitleExtractor.isGenericOrOpaqueSegment(it) }
            ?.let { return it }
        MediaUrlTitleExtractor.extractMeaningfulPathTitle(resolved)
            ?.let { return it }
        val afterScheme = resolved.substringAfter("://", "")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.ifBlank { resolved }
    }

    fun cleanStoredStreamTitle(storedTitle: String, uriString: String): String {
        val trimmed = storedTitle.trim()
        val isRawOrGeneric = MediaUrlTitleExtractor.isGenericOrOpaqueSegment(trimmed) ||
            trimmed.contains("://") ||
            trimmed.contains('?') ||
            PERCENT_ENCODED_REGEX.containsMatchIn(trimmed)
        return if (isRawOrGeneric) inferTitleFromUrl(uriString) else trimmed
    }

    private fun extractFirstUrl(text: String): String? {
        for (match in URL_EXTRACT_REGEX.findAll(text)) {
            val cleaned = trimTrailingNoise(match.value)
            if (isValidStreamUrl(cleaned)) return cleaned
        }
        return null
    }

    private fun trimTrailingNoise(candidate: String): String {
        var end = candidate.length
        while (end > 0 && candidate[end - 1] in TRAILING_NOISE_CHARS) {
            end--
        }
        return candidate.substring(0, end)
    }

    private fun parseCurlCommand(raw: String): ParsedStreamInput? {
        val normalized = raw
            .replace(Regex("""\\\r?\n"""), " ")
            .replace('\r', ' ')
            .replace('\n', ' ')
        val tokens = tokenizeShellArgs(normalized)
        if (tokens.isEmpty()) return null

        val headers = linkedMapOf<String, String>()
        var foundUrl: String? = null
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            val mappedHeader = CURL_HEADER_FLAGS[token]
            when {
                (token == "-H" || token == "--header") && i + 1 < tokens.size -> {
                    parseHeaderLine(tokens[i + 1], headers)
                    i += 2
                }
                token.startsWith("--header=") -> {
                    parseHeaderLine(token.removePrefix("--header="), headers)
                    i += 1
                }
                mappedHeader != null -> {
                    tokens.getOrNull(i + 1)?.takeIf { it.isNotBlank() }?.let { headers[mappedHeader] = it }
                    i += 2
                }
                token == "--url" -> {
                    tokens.getOrNull(i + 1)?.takeIf { foundUrl == null && isValidStreamUrl(it) }?.let {
                        foundUrl = it.trim()
                    }
                    i += 2
                }
                token in CURL_SKIP_ARG_FLAGS -> i += 2
                else -> {
                    if (foundUrl == null) {
                        val cleaned = trimTrailingNoise(token)
                        if (isValidStreamUrl(cleaned)) foundUrl = cleaned
                    }
                    i += 1
                }
            }
        }

        return foundUrl?.let { ParsedStreamInput(url = it, headers = headers, fromCurl = true) }
    }

    private fun parseHeaderLine(headerLine: String, headers: MutableMap<String, String>) {
        val colon = headerLine.indexOf(':')
        if (colon <= 0) return
        val key = headerLine.substring(0, colon).trim()
        val value = headerLine.substring(colon + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty()) {
            headers[key] = value
        }
    }

    private fun tokenizeShellArgs(command: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0

        while (i < command.length) {
            val ch = command[i]
            when {
                inSingle -> {
                    if (ch == '\'') {
                        inSingle = false
                    } else {
                        current.append(ch)
                    }
                }
                inDouble -> {
                    if (ch == '\\' && i + 1 < command.length) {
                        val next = command[i + 1]
                        if (next == '"' || next == '\\' || next == '$') {
                            current.append(next)
                            i++
                        } else {
                            current.append(ch)
                        }
                    } else if (ch == '"') {
                        inDouble = false
                    } else {
                        current.append(ch)
                    }
                }
                ch == '\'' -> inSingle = true
                ch == '"' -> inDouble = true
                ch == '\\' && i + 1 < command.length -> {
                    current.append(command[i + 1])
                    i++
                }
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        result += current.toString()
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            result += current.toString()
        }
        return result
    }
}
