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

/** Parser for `.m3u` / `.m3u8` / `.pls` playlists and HLS media playlist detection. */
object M3uPlaylistParser {

    private val SUPPORTED_SCHEMES = setOf(
        "http", "https", "rtsp", "rtmp", "mms", "ftp", "file", "content"
    )

    private val TVG_NAME_REGEX = Regex("""tvg-name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val GROUP_TITLE_REGEX = Regex("""group-title\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val PLS_FILE_REGEX = Regex("""^file(\d+)\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val PLS_TITLE_REGEX = Regex("""^title(\d+)\s*=\s*(.*)$""", RegexOption.IGNORE_CASE)

    fun parse(content: String, baseUrl: String? = null): ParsedM3u {
        val lines = content.removePrefix("\uFEFF").lineSequence().map { it.trim() }.toList()
        if (containsHlsTag(lines)) {
            return ParsedM3u(entries = emptyList(), isHlsMediaPlaylist = true)
        }

        val resolvedBaseUri = baseUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { URI(raw) }.getOrNull()
        }

        if (isPlsPlaylist(lines)) {
            return ParsedM3u(
                entries = parsePlsLines(lines, resolvedBaseUri),
                isHlsMediaPlaylist = false,
            )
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
                    parseExtVlcOpt(line, pendingHeaders)
                }
                line.startsWith("#") -> Unit
                else -> {
                    resolveUrl(line, resolvedBaseUri)?.let { resolvedUrl ->
                        entries += M3uEntry(
                            title = resolveEntryTitle(pendingTitle, resolvedUrl, entries.size),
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

    private fun isPlsPlaylist(lines: List<String>): Boolean {
        val firstContentLine = lines.firstOrNull { line ->
            line.isNotEmpty() && !line.startsWith(";") && !line.startsWith("#")
        }
        if (firstContentLine != null && firstContentLine.equals("[playlist]", ignoreCase = true)) {
            return true
        }
        val hasM3uDirective = lines.any { line ->
            line.startsWith("#EXTM3U", ignoreCase = true) ||
                line.startsWith("#EXTINF:", ignoreCase = true)
        }
        if (hasM3uDirective) return false
        return lines.any { line -> PLS_FILE_REGEX.matches(line) }
    }

    private fun parsePlsLines(lines: List<String>, baseUri: URI?): List<M3uEntry> {
        val files = linkedMapOf<Int, String>()
        val titles = linkedMapOf<Int, String>()
        for (line in lines) {
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            val fileMatch = PLS_FILE_REGEX.matchEntire(line)
            if (fileMatch != null) {
                val index = fileMatch.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
                val rawUrl = fileMatch.groupValues[2].trim()
                if (rawUrl.isNotEmpty()) files[index] = rawUrl
                continue
            }
            val titleMatch = PLS_TITLE_REGEX.matchEntire(line)
            if (titleMatch != null) {
                val index = titleMatch.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
                val rawTitle = titleMatch.groupValues[2].trim()
                if (rawTitle.isNotEmpty()) titles[index] = rawTitle
            }
        }
        if (files.isEmpty()) return emptyList()

        val entries = mutableListOf<M3uEntry>()
        for (index in files.keys.sorted()) {
            val rawUrl = files[index] ?: continue
            val resolvedUrl = resolveUrl(rawUrl, baseUri) ?: continue
            entries += M3uEntry(
                title = resolveEntryTitle(titles[index], resolvedUrl, entries.size),
                url = resolvedUrl,
            )
        }
        return entries
    }

    private fun containsHlsTag(lines: List<String>): Boolean = lines.any { line ->
        line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) ||
            line.startsWith("#EXT-X-MEDIA-SEQUENCE", ignoreCase = true) ||
            line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) ||
            line.startsWith("#EXT-X-PLAYLIST-TYPE", ignoreCase = true)
    }

    private fun parseExtVlcOpt(line: String, headers: MutableMap<String, String>) {
        val opt = line.substringAfter(':').trim()
        val eq = opt.indexOf('=')
        if (eq <= 0) return
        val key = opt.substring(0, eq).trim().lowercase()
        val value = opt.substring(eq + 1).trim()
        if (value.isEmpty()) return
        when (key) {
            "http-user-agent" -> headers["User-Agent"] = value
            "http-referrer", "http-referer" -> headers["Referer"] = value
        }
    }

    private fun resolveEntryTitle(
        pendingTitle: String?,
        resolvedUrl: String,
        entryCount: Int,
    ): String =
        pendingTitle?.takeIf { it.isNotBlank() }
            ?: MediaUrlTitleExtractor.extractFromUrl(resolvedUrl)
            ?: resolvedUrl.substringAfterLast('/').substringBefore('?').takeIf { it.isNotBlank() }
            ?: "Stream ${entryCount + 1}"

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
