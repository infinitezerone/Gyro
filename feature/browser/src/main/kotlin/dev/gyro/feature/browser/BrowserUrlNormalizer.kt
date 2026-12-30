package dev.gyro.feature.browser

import dev.gyro.core.model.HttpUrlNormalizer
import java.net.URLEncoder
import java.util.Locale

enum class BrowserSearchEngine(
    val key: String,
    val searchPrefix: String,
) {
    BING("bing", "https://www.bing.com/search?q="),
    GOOGLE("google", "https://www.google.com/search?q="),
    BAIDU("baidu", "https://www.baidu.com/s?wd="),
    DUCKDUCKGO("duckduckgo", "https://duckduckgo.com/?q="),
    YANDEX("yandex", "https://yandex.com/search/?text="),
    ;

    companion object {
        fun fromKey(key: String): BrowserSearchEngine =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: GOOGLE
    }
}

private const val BYTES_PER_KB = 1024.0
private const val BYTES_PER_MB = BYTES_PER_KB * 1024.0
private const val BYTES_PER_GB = BYTES_PER_MB * 1024.0
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
private const val MILLIS_PER_SECOND = 1000L

private val IPV4_PATTERN = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""")
private val SCHEME_PATTERN = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
private val LOCALHOST_PATTERN = Regex("""^localhost(:\d+)?(/.*)?$""", RegexOption.IGNORE_CASE)
private val DOMAIN_LABEL_PATTERN = Regex("""^[a-zA-Z0-9-]+$""")
private val DOMAIN_TLD_PATTERN = Regex("""^[a-zA-Z]{2,}$""")

internal fun isBlankUrl(url: String): Boolean {
    val normalized = url.trim().lowercase(Locale.ROOT)
    return normalized.isEmpty() ||
        normalized == "about:blank" ||
        normalized.startsWith("about:blank#") ||
        normalized.startsWith("about:blank?") ||
        normalized == "about:srcdoc"
}

internal fun isHttpUrl(url: String): Boolean =
    HttpUrlNormalizer.isHttpUrl(url)

internal fun isHttpsUrl(url: String): Boolean =
    url.trim().startsWith("https://", ignoreCase = true)

internal fun formatDisplayDomain(url: String): String {
    val clean = url.trim()
    if (clean.isEmpty()) return ""
    val hostPort = extractHostPort(clean)
    if (hostPort.isEmpty()) return clean
    return hostPort.removePrefix("www.")
}

internal fun normalizeBrowserInput(
    raw: String,
    searchEngine: BrowserSearchEngine = BrowserSearchEngine.GOOGLE,
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (isHttpUrl(trimmed)) return trimmed

    val hasWhitespace = trimmed.any { it.isWhitespace() }
    val hasExplicitScheme = SCHEME_PATTERN.containsMatchIn(trimmed)
    return when {
        !hasWhitespace && (LOCALHOST_PATTERN.matches(trimmed) || IPV4_PATTERN.matches(trimmed)) ->
            "http://$trimmed"
        hasWhitespace -> buildSearchUrl(trimmed, searchEngine)
        hasExplicitScheme -> buildSearchUrl(trimmed, searchEngine)
        looksLikeDomain(trimmed) -> "https://$trimmed"
        else -> buildSearchUrl(trimmed, searchEngine)
    }
}

internal fun extractClipboardUrl(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    if (isHttpUrl(trimmed)) return trimmed
    if (LOCALHOST_PATTERN.matches(trimmed) || IPV4_PATTERN.matches(trimmed)) return trimmed
    if (SCHEME_PATTERN.containsMatchIn(trimmed)) return null
    if (trimmed.substringBefore('/').contains('@')) return null
    return trimmed.takeIf(::looksLikeClipboardDomain)
}

private fun looksLikeClipboardDomain(candidate: String): Boolean {
    val hostPort = candidate.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = hostPort.substringBefore(':')
    val labels = host.split('.')
    if (labels.size < 2 || labels.any { it.isEmpty() || !DOMAIN_LABEL_PATTERN.matches(it) }) return false
    return DOMAIN_TLD_PATTERN.matches(labels.last())
}

private fun looksLikeDomain(candidate: String): Boolean {
    val hostPart = candidate.substringBefore('/').substringBefore('?').substringBefore('#')
    val withoutPort = hostPart.substringBefore(':')
    return withoutPort.contains('.') &&
        !withoutPort.startsWith('.') &&
        !withoutPort.endsWith('.')
}

private fun buildSearchUrl(query: String, searchEngine: BrowserSearchEngine): String =
    searchEngine.searchPrefix + URLEncoder.encode(query, "UTF-8")

internal fun extractHost(url: String): String =
    HttpUrlNormalizer.extractHost(url)

internal fun extractHostPort(url: String): String =
    HttpUrlNormalizer.extractHostPort(url)

internal fun normalizePageKey(url: String): String =
    HttpUrlNormalizer.normalizePageUrl(url)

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

private const val RES_4K = 2160
private const val RES_2K = 1440
private const val RES_1080P = 1080
private const val RES_720P = 720
private const val RES_480P = 480
private const val RES_360P = 360

internal fun formatResolutionLabel(raw: String?): String? {
    val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
    if (clean.isEmpty()) return null
    val shortEdge = if ('x' in clean) {
        val parts = clean.split('x')
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        if (w <= 0 || h <= 0) return null
        minOf(w, h)
    } else {
        clean.removeSuffix("p").toIntOrNull()?.takeIf { it > 0 } ?: return null
    }
    return when {
        shortEdge >= RES_4K -> "4K"
        shortEdge >= RES_2K -> "2K"
        shortEdge >= RES_1080P -> "1080p"
        shortEdge >= RES_720P -> "720p"
        shortEdge >= RES_480P -> "480p"
        shortEdge >= RES_360P -> "360p"
        else -> "${shortEdge}p"
    }
}
