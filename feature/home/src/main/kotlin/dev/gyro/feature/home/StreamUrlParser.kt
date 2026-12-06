package dev.gyro.feature.home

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

/**
 * 网络流智能解析与格式识别工具：支持纯 URL、混合文本提取、cURL 命令拆分、无协议地址补全及标题推导。
 */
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

    fun isValidStreamUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val colonIdx = trimmed.indexOf("://")
        if (colonIdx <= 0) return false
        val scheme = trimmed.substring(0, colonIdx).lowercase()
        val rest = trimmed.substring(colonIdx + 3)
        return scheme in SUPPORTED_SCHEMES && rest.isNotEmpty()
    }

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
        return pathWithoutQuery.endsWith(".m3u") || pathWithoutQuery.endsWith(".m3u8")
    }

    fun formatHeaders(headers: Map<String, String>): String =
        headers.entries.joinToString("\n") { (k, v) -> "$k: $v" }

    fun detectFormatBadge(url: String): StreamBadgeInfo? {
        val resolved = parseSmartInput(url)?.url ?: return null
        val scheme = resolved.substringBefore("://").lowercase()
        val pathWithoutQuery = resolved
            .substringBefore('?')
            .substringBefore('#')
            .lowercase()

        return when {
            pathWithoutQuery.endsWith(".m3u8") || pathWithoutQuery.endsWith(".m3u") ->
                StreamBadgeInfo("HLS · m3u8", isLiveLikely = true)
            pathWithoutQuery.endsWith(".mpd") ->
                StreamBadgeInfo("DASH · mpd", isLiveLikely = true)
            scheme == "rtsp" ->
                StreamBadgeInfo("RTSP", isLiveLikely = true)
            scheme == "rtmp" || scheme == "rtmps" ->
                StreamBadgeInfo("RTMP", isLiveLikely = true)
            scheme == "srt" ->
                StreamBadgeInfo("SRT", isLiveLikely = true)
            scheme == "udp" || scheme == "rtp" ->
                StreamBadgeInfo("UDP / RTP", isLiveLikely = true)
            pathWithoutQuery.endsWith(".flv") ->
                StreamBadgeInfo("FLV", isLiveLikely = true)
            pathWithoutQuery.endsWith(".mp4") ->
                StreamBadgeInfo("MP4")
            pathWithoutQuery.endsWith(".m4v") ->
                StreamBadgeInfo("M4V")
            pathWithoutQuery.endsWith(".mkv") ->
                StreamBadgeInfo("MKV")
            pathWithoutQuery.endsWith(".webm") ->
                StreamBadgeInfo("WEBM")
            pathWithoutQuery.endsWith(".ts") ->
                StreamBadgeInfo("TS")
            pathWithoutQuery.endsWith(".mov") ->
                StreamBadgeInfo("MOV")
            scheme == "http" || scheme == "https" ->
                StreamBadgeInfo("HTTP")
            else ->
                StreamBadgeInfo(scheme.uppercase(), isLiveLikely = true)
        }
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
        if (trimmed.isEmpty() ||
            trimmed.contains("://") ||
            trimmed.contains('?') ||
            PERCENT_ENCODED_REGEX.containsMatchIn(trimmed) ||
            MediaUrlTitleExtractor.isGenericOrOpaqueSegment(trimmed)
        ) {
            return inferTitleFromUrl(uriString)
        }
        return trimmed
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
            when {
                token == "-H" || token == "--header" -> {
                    val headerLine = tokens.getOrNull(i + 1)
                    if (headerLine != null) {
                        val colon = headerLine.indexOf(':')
                        if (colon > 0) {
                            val key = headerLine.substring(0, colon).trim()
                            val value = headerLine.substring(colon + 1).trim()
                            if (key.isNotEmpty() && value.isNotEmpty()) {
                                headers[key] = value
                            }
                        }
                        i += 2
                        continue
                    }
                }
                token.startsWith("--header=") -> {
                    val headerLine = token.removePrefix("--header=")
                    val colon = headerLine.indexOf(':')
                    if (colon > 0) {
                        val key = headerLine.substring(0, colon).trim()
                        val value = headerLine.substring(colon + 1).trim()
                        if (key.isNotEmpty() && value.isNotEmpty()) {
                            headers[key] = value
                        }
                    }
                }
                token == "-A" || token == "--user-agent" -> {
                    tokens.getOrNull(i + 1)?.takeIf { it.isNotBlank() }?.let {
                        headers["User-Agent"] = it
                    }
                    i += 2
                    continue
                }
                token == "-e" || token == "--referer" -> {
                    tokens.getOrNull(i + 1)?.takeIf { it.isNotBlank() }?.let {
                        headers["Referer"] = it
                    }
                    i += 2
                    continue
                }
                token == "-b" || token == "--cookie" -> {
                    tokens.getOrNull(i + 1)?.takeIf { it.isNotBlank() }?.let {
                        headers["Cookie"] = it
                    }
                    i += 2
                    continue
                }
                token == "--url" -> {
                    val candidate = tokens.getOrNull(i + 1)
                    if (candidate != null && isValidStreamUrl(candidate) && foundUrl == null) {
                        foundUrl = candidate.trim()
                    }
                    i += 2
                    continue
                }
                token == "-X" || token == "--request" || token == "--data" ||
                    token == "-d" || token == "--data-raw" -> {
                    i += 2
                    continue
                }
                foundUrl == null -> {
                    val cleaned = trimTrailingNoise(token)
                    if (isValidStreamUrl(cleaned)) {
                        foundUrl = cleaned
                    }
                }
            }
            i++
        }

        return foundUrl?.let {
            ParsedStreamInput(url = it, headers = headers, fromCurl = true)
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
