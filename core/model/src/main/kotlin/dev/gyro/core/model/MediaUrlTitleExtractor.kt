package dev.gyro.core.model

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Extracts a filename from URL query or content-disposition parameters when the path lacks one. */
object MediaUrlTitleExtractor {

    private val DISPOSITION_PARAM_KEYS = setOf(
        "response-content-disposition",
        "content-disposition",
        "rscd",
    )

    private val FILENAME_PARAM_PRIORITY = listOf(
        "filename",
        "attname",
        "fn",
        "file",
        "name",
        "title",
    )

    private val FILENAME_STAR_REGEX = Regex(
        """filename\*\s*=\s*[^']*'[^']*'([^;\r\n]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val FILENAME_QUOTED_REGEX = Regex(
        """filename\s*=\s*"([^"]+)"""",
        RegexOption.IGNORE_CASE,
    )

    private val FILENAME_UNQUOTED_REGEX = Regex(
        """filename\s*=\s*([^;\r\n]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val GENERIC_PATH_SEGMENTS = setOf(
        "download", "dl", "file", "files", "video", "videos",
        "stream", "play", "watch", "media", "get", "raw", "d", "p", "v",
        "live", "hls", "dash", "vod", "api", "cdn",
        "index.m3u8", "playlist.m3u8", "master.m3u8", "stream.m3u8", "chunklist.m3u8",
        "manifest.mpd", "index.mpd",
    )

    private val OPAQUE_ID_REGEX = Regex(
        "^(?:\\d+|[0-9a-fA-F]{24,}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$",
    )

    fun extractFromUrl(url: String): String? {
        val rawQuery = extractRawQuery(url)?.takeIf { it.isNotBlank() } ?: return null
        val params = parseQueryParams(rawQuery)

        DISPOSITION_PARAM_KEYS.firstNotNullOfOrNull { key ->
            params[key]?.let(::extractFromContentDisposition)
        }?.let { return it }

        return FILENAME_PARAM_PRIORITY.firstNotNullOfOrNull { key ->
            params[key]?.let(::sanitizeFilename)
        }
    }

    private fun extractRawQuery(url: String): String? {
        val queryStart = url.indexOf('?')
        if (queryStart < 0 || queryStart == url.lastIndex) return null
        val fragmentStart = url.indexOf('#', startIndex = queryStart + 1)
        return if (fragmentStart >= 0) {
            url.substring(queryStart + 1, fragmentStart)
        } else {
            url.substring(queryStart + 1)
        }
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        val params = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawValue = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = decodeQueryComponent(rawKey).trim().lowercase()
            if (key.isEmpty() || rawValue.isEmpty()) continue
            params.putIfAbsent(key, decodeQueryComponent(rawValue))
        }
        return params
    }

    fun isGenericOrOpaqueSegment(segment: String): Boolean {
        val trimmed = segment.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.lowercase() in GENERIC_PATH_SEGMENTS) return true
        return '.' !in trimmed && OPAQUE_ID_REGEX.matches(trimmed)
    }

    fun extractMeaningfulPathTitle(url: String): String? {
        val noFragment = url.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')
        val afterScheme = noQuery.indexOf("://").let { idx ->
            if (idx >= 0) {
                val pathStart = noQuery.indexOf('/', startIndex = idx + 3)
                if (pathStart >= 0) noQuery.substring(pathStart) else ""
            } else {
                noQuery
            }
        }
        val segments = afterScheme.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        val leaf = sanitizeFilename(decodePercent(segments.last()))
        if (leaf != null && !isGenericOrOpaqueSegment(leaf)) return leaf
        if (segments.size >= 2) {
            val parent = sanitizeFilename(decodePercent(segments[segments.size - 2]))
            if (parent != null && !isGenericOrOpaqueSegment(parent)) return parent
        }
        return null
    }

    fun extractPathLeaf(url: String): String? {
        val noFragment = url.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')
        val afterScheme = noQuery.indexOf("://").let { idx ->
            if (idx >= 0) {
                val pathStart = noQuery.indexOf('/', startIndex = idx + 3)
                if (pathStart >= 0) noQuery.substring(pathStart) else ""
            } else {
                noQuery
            }
        }
        val rawLeaf = afterScheme.split('/').lastOrNull { it.isNotBlank() } ?: return null
        return sanitizeFilename(decodePercent(rawLeaf))
    }

    private fun extractFromContentDisposition(disposition: String): String? {
        FILENAME_STAR_REGEX.find(disposition)?.groupValues?.getOrNull(1)?.let { encoded ->
            sanitizeFilename(decodePercent(encoded))?.let { return it }
        }
        FILENAME_QUOTED_REGEX.find(disposition)?.groupValues?.getOrNull(1)?.let { quoted ->
            sanitizeFilename(quoted)?.let { return it }
        }
        FILENAME_UNQUOTED_REGEX.find(disposition)?.groupValues?.getOrNull(1)?.let { unquoted ->
            sanitizeFilename(unquoted)?.let { return it }
        }
        return null
    }

    private fun sanitizeFilename(raw: String): String? {
        val trimmed = raw.trim().trim('"', '\'')
        if (trimmed.isEmpty()) return null
        val leaf = trimmed.substringAfterLast('/').substringAfterLast('\\').trim()
        return leaf.takeIf { it.isNotEmpty() }
    }

    private fun decodeQueryComponent(input: String): String =
        try {
            URLDecoder.decode(input, StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            decodePercent(input)
        }

    fun decodePercent(input: String): String {
        if ('%' !in input) return input
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val byteVal = input.substring(i + 1, i + 3).toIntOrNull(16)
                if (byteVal != null) {
                    out.write(byteVal)
                    i += 3
                    continue
                }
            }
            out.write(ch.toString().toByteArray(StandardCharsets.UTF_8))
            i++
        }
        return String(out.toByteArray(), StandardCharsets.UTF_8)
    }
}
