package dev.gyro.feature.browser

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

private const val DEFAULT_SEARCH_PREFIX = "https://www.bing.com/search?q="
private const val BYTES_PER_KB = 1024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1024.0
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
private const val MILLIS_PER_SECOND = 1000L

private val IPV4_PATTERN = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""")
private val SCHEME_PATTERN = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
private val LOCALHOST_PATTERN = Regex("""^localhost(:\d+)?(/.*)?$""", RegexOption.IGNORE_CASE)

internal fun isBlankUrl(url: String): Boolean =
    url.trim().equals("about:blank", ignoreCase = true)

internal fun isHttpUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
}

internal fun isHttpsUrl(url: String): Boolean =
    url.trim().startsWith("https://", ignoreCase = true)

internal fun formatDisplayDomain(url: String): String {
    val clean = url.trim()
    if (clean.isEmpty()) return ""
    val hostPort = extractHostPort(clean)
    if (hostPort.isEmpty()) return clean
    return hostPort.removePrefix("www.")
}

internal fun normalizeBrowserInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (isHttpUrl(trimmed)) return trimmed

    val hasWhitespace = trimmed.any { it.isWhitespace() }
    val hasExplicitScheme = SCHEME_PATTERN.containsMatchIn(trimmed)
    return when {
        !hasWhitespace && (LOCALHOST_PATTERN.matches(trimmed) || IPV4_PATTERN.matches(trimmed)) ->
            "http://$trimmed"
        hasWhitespace -> buildSearchUrl(trimmed)
        hasExplicitScheme -> buildSearchUrl(trimmed)
        looksLikeDomain(trimmed) -> "https://$trimmed"
        else -> buildSearchUrl(trimmed)
    }
}

private fun looksLikeDomain(candidate: String): Boolean {
    val hostPart = candidate.substringBefore('/').substringBefore('?').substringBefore('#')
    val withoutPort = hostPart.substringBefore(':')
    return withoutPort.contains('.') &&
        !withoutPort.startsWith('.') &&
        !withoutPort.endsWith('.')
}

private fun buildSearchUrl(query: String): String =
    DEFAULT_SEARCH_PREFIX + URLEncoder.encode(query, "UTF-8")

internal fun extractHost(url: String): String =
    try {
        URI(url).host?.lowercase(Locale.ROOT).orEmpty()
    } catch (_: Exception) {
        ""
    }

internal fun extractHostPort(url: String): String =
    try {
        val uri = URI(url)
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) "" else if (uri.port > 0) "$host:${uri.port}" else host
    } catch (_: Exception) {
        ""
    }

internal fun normalizePageKey(url: String): String {
    val clean = url.trim().substringBefore('#')
    if (clean.isEmpty()) return ""
    return runCatching {
        val uri = URI(clean)
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (scheme.isEmpty() || host.isEmpty()) return@runCatching clean
        val port = uri.port
        val isDefaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        val portPart = if (port > 0 && !isDefaultPort) ":$port" else ""
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        "$scheme://$host$portPart$path$query"
    }.getOrDefault(clean)
}

internal fun formatSniffedSize(bytes: Long): String? = when {
    bytes <= 0L -> null
    bytes >= BYTES_PER_GB.toLong() -> String.format(Locale.US, "%.1f GB", bytes / BYTES_PER_GB)
    bytes >= BYTES_PER_MB.toLong() -> String.format(Locale.US, "%.1f MB", bytes / BYTES_PER_MB)
    bytes >= BYTES_PER_KB.toLong() -> String.format(Locale.US, "%.0f KB", bytes / BYTES_PER_KB)
    else -> "$bytes B"
}

internal fun formatSniffedDuration(durationMs: Long): String? {
    if (durationMs <= 0L) return null
    val totalSeconds = durationMs / MILLIS_PER_SECOND
    val hours = totalSeconds / SECONDS_PER_HOUR
    val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
