package dev.gyro.core.model

import java.net.URI
import java.util.Locale

data class NormalizedHttpUrl(
    val url: String,
    val host: String,
)

/**
 * Shared HTTP(S) URL normalization and host extraction helpers used across repositories and
 * browser sniffer/tab state so page identity keys stay consistent without duplication.
 */
object HttpUrlNormalizer {

    private const val HTTP_DEFAULT_PORT = 80
    private const val HTTPS_DEFAULT_PORT = 443

    fun isHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    /**
     * Normalizes an HTTP(S) URL for strict storage keys (history, bookmarks): lowercases scheme and
     * host, strips default ports (`:80` / `:443`), strips `#fragment`, preserves `rawUserInfo`,
     * replaces empty `rawPath` with `"/"`, and preserves `rawQuery`. Returns `null` if [rawUrl] is
     * not a valid HTTP(S) URL with a non-blank host.
     */
    fun normalizeHttpUrlOrNull(rawUrl: String): NormalizedHttpUrl? {
        val clean = rawUrl.trim().substringBefore('#')
        if (clean.isEmpty()) return null
        val parsed = runCatching { URI(clean) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = parsed.host?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT) ?: return null
        val port = parsed.port
        val isDefaultPort = (scheme == "http" && port == HTTP_DEFAULT_PORT) ||
            (scheme == "https" && port == HTTPS_DEFAULT_PORT)
        val portPart = if (port > 0 && !isDefaultPort) ":$port" else ""
        val userInfoPart = parsed.rawUserInfo?.let { "$it@" }.orEmpty()
        val pathPart = parsed.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val queryPart = parsed.rawQuery?.let { "?$it" }.orEmpty()
        return NormalizedHttpUrl(
            url = "$scheme://$userInfoPart$host$portPart$pathPart$queryPart",
            host = host,
        )
    }

    /**
     * Normalizes [url] for page-key matching (browser title backfill, bookmark comparison), falling
     * back safely to the trimmed fragment-stripped string if [url] cannot be parsed as HTTP(S).
     */
    fun normalizePageUrl(url: String): String {
        val clean = url.trim().substringBefore('#')
        if (clean.isEmpty()) return ""
        return normalizeHttpUrlOrNull(clean)?.url ?: clean
    }

    fun extractHost(url: String): String =
        runCatching {
            URI(url.trim()).host?.lowercase(Locale.ROOT).orEmpty()
        }.getOrDefault("")

    fun extractHostPort(url: String): String =
        runCatching {
            val uri = URI(url.trim())
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isEmpty()) "" else if (uri.port > 0) "$host:${uri.port}" else host
        }.getOrDefault("")
}
