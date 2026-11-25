package dev.gyro.core.model

import java.net.URI

data class M3uEntry(
    val title: String,
    val url: String,
    val groupTitle: String? = null,
    val httpHeaders: Map<String, String> = emptyMap(),
)

data class ParsedM3u(
    val entries: List<M3uEntry>,
    val isHlsMediaPlaylist: Boolean = false,
)

/** Parser for `.m3u` / `.m3u8` playlists and HLS media playlist detection. */
object M3uPlaylistParser {

    private val SUPPORTED_SCHEMES = setOf(
        "http", "https", "rtsp", "rtmp", "mms", "ftp", "file", "content"
    )

    private val TVG_NAME_REGEX = Regex("""tvg-name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val GROUP_TITLE_REGEX = Regex("""group-title\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)

    fun parse(content: String, baseUrl: String? = null): ParsedM3u {
        val normalized = content.removePrefix("\uFEFF")
        val lines = normalized.lineSequence().map { it.trim() }.toList()

        val isHls = lines.any { line ->
            line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) ||
                line.startsWith("#EXT-X-MEDIA-SEQUENCE", ignoreCase = true) ||
                line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) ||
                line.startsWith("#EXT-X-PLAYLIST-TYPE", ignoreCase = true)
        }
        if (isHls) {
            return ParsedM3u(entries = emptyList(), isHlsMediaPlaylist = true)
        }

        val resolvedBaseUri = baseUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { URI(raw) }.getOrNull()
        }

        val entries = mutableListOf<M3uEntry>()
        var pendingTitle: String? = null
        var pendingGroup: String? = null
        val pendingHeaders = linkedMapOf<String, String>()

        for (line in lines) {
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    val info = parseExtInf(line)
                    pendingTitle = info.first
                    if (info.second != null) pendingGroup = info.second
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> {
                    pendingGroup = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substringAfter(':').trim()
                    val eq = opt.indexOf('=')
                    if (eq > 0) {
                        val key = opt.substring(0, eq).trim().lowercase()
                        val value = opt.substring(eq + 1).trim()
                        if (value.isNotEmpty()) {
                            when (key) {
                                "http-user-agent" -> pendingHeaders["User-Agent"] = value
                                "http-referrer", "http-referer" -> pendingHeaders["Referer"] = value
                            }
                        }
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    val resolvedUrl = resolveUrl(line, resolvedBaseUri)
                    if (resolvedUrl != null) {
                        val title = pendingTitle?.takeIf { it.isNotBlank() }
                            ?: MediaUrlTitleExtractor.extractFromUrl(resolvedUrl)
                            ?: resolvedUrl.substringAfterLast('/').substringBefore('?')
                                .takeIf { it.isNotBlank() }
                            ?: "Stream ${entries.size + 1}"
                        entries += M3uEntry(
                            title = title,
                            url = resolvedUrl,
                            groupTitle = pendingGroup,
                            httpHeaders = pendingHeaders.toMap(),
                        )
                    }
                    pendingTitle = null
                    pendingGroup = null
                    pendingHeaders.clear()
                }
            }
        }

        return ParsedM3u(entries = entries, isHlsMediaPlaylist = false)
    }

    private fun parseExtInf(line: String): Pair<String?, String?> {
        val commaIndex = findMetadataCommaIndex(line)
        val metadataPart = if (commaIndex >= 0) line.substring(0, commaIndex) else line
        val titlePart = if (commaIndex >= 0 && commaIndex < line.lastIndex) {
            line.substring(commaIndex + 1).trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val tvgName = TVG_NAME_REGEX.find(metadataPart)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        val groupTitle = GROUP_TITLE_REGEX.find(metadataPart)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        return (titlePart ?: tvgName) to groupTitle
    }

    private fun findMetadataCommaIndex(line: String): Int {
        var inQuotes = false
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    private fun resolveUrl(rawLine: String, baseUri: URI?): String? {
        val scheme = rawLine.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme.isNotEmpty() && "://" in rawLine) {
            return if (scheme in SUPPORTED_SCHEMES) rawLine else null
        }
        if (baseUri != null) {
            val resolved = runCatching { baseUri.resolve(rawLine).toString() }.getOrNull() ?: return null
            val resolvedScheme = resolved.substringBefore("://", "").lowercase()
            return if (resolvedScheme in SUPPORTED_SCHEMES) resolved else null
        }
        return if (rawLine.startsWith("/")) "file://$rawLine" else null
    }
}
