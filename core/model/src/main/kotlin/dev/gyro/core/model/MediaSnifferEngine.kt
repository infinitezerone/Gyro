package dev.gyro.core.model

import java.net.URI
import java.util.Locale

/**
 * Pure-JVM media sniffer classifier and deduplicating aggregator for browser-captured requests.
 *
 * Aggregates HLS/DASH segments (`.ts`, `.m4s`) into their parent manifest instead of spamming the
 * result list, filters common noise (images, fonts, scripts, ads, audio-only tracks, tiny clips),
 * and merges metadata and anti-hotlink headers (`Cookie`, `Referer`, `User-Agent`).
 */
class MediaSnifferAccumulator(
    private val minDirectVideoBytes: Long = DEFAULT_MIN_DIRECT_VIDEO_BYTES,
) {
    private val itemsByKey = LinkedHashMap<String, SniffedMediaItem>()
    private val pendingSegmentsByDir = LinkedHashMap<String, Int>()
    private val seenSegmentUrls = LinkedHashSet<String>()

    fun ingest(resource: RawNetworkResource): Boolean {
        val kind = classify(resource, minDirectVideoBytes) ?: return false
        val normalizedUrl = resource.url.trim()
        if (kind == SniffedMediaKind.HLS_SEGMENT) {
            return ingestSegment(normalizedUrl)
        }
        val key = canonicalKey(normalizedUrl)
        val existing = itemsByKey[key]
        val title = resolveTitle(resource)
        val mergedHeaders = mergeHeaders(existing?.headers.orEmpty(), resource.headers)
        if (existing != null) {
            val updated = existing.copy(
                title = existing.title.ifBlank { title },
                mimeType = resource.mimeType?.cleanMime() ?: existing.mimeType,
                contentLengthBytes = maxKnown(existing.contentLengthBytes, resource.contentLengthBytes),
                durationMs = maxKnown(existing.durationMs, resource.durationMs),
                resolutionLabel = resource.resolutionLabel?.takeIf { it.isNotBlank() } ?: existing.resolutionLabel,
                headers = mergedHeaders,
            )
            if (updated == existing) return false
            itemsByKey[key] = updated
            return true
        }
        val foldedSegments = if (kind == SniffedMediaKind.HLS_PLAYLIST) {
            consumePendingSegments(parentDirectory(normalizedUrl))
        } else {
            0
        }
        itemsByKey[key] = SniffedMediaItem(
            url = normalizedUrl,
            title = title,
            kind = kind,
            mimeType = resource.mimeType?.cleanMime(),
            contentLengthBytes = resource.contentLengthBytes,
            durationMs = resource.durationMs,
            resolutionLabel = resource.resolutionLabel?.takeIf { it.isNotBlank() },
            sourcePageUrl = resource.pageUrl.trim(),
            headers = mergedHeaders,
            segmentCount = foldedSegments,
            detectedAtMs = resource.detectedAtMs,
        )
        return true
    }

    fun snapshot(): List<SniffedMediaItem> =
        itemsByKey.values.sortedWith(
            compareBy<SniffedMediaItem> { it.kind.sortPriority() }
                .thenByDescending { it.contentLengthBytes }
                .thenByDescending { it.detectedAtMs },
        )

    fun clear() {
        itemsByKey.clear()
        pendingSegmentsByDir.clear()
        seenSegmentUrls.clear()
    }

    private fun ingestSegment(url: String): Boolean {
        val segKey = canonicalKey(url)
        if (segKey.isEmpty() || segKey in seenSegmentUrls) return false
        if (seenSegmentUrls.size >= MAX_SEEN_SEGMENT_URLS) {
            val oldest = seenSegmentUrls.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
        seenSegmentUrls.add(segKey)
        val segDir = parentDirectory(url) ?: return false
        val matchingKey = itemsByKey.entries
            .mapNotNull { (key, item) ->
                if (item.kind != SniffedMediaKind.HLS_PLAYLIST) return@mapNotNull null
                val dir = parentDirectory(item.url) ?: return@mapNotNull null
                if (segDir == dir || segDir.startsWith(dir)) key to dir.length else null
            }
            .maxByOrNull { it.second }
            ?.first
        if (matchingKey != null) {
            val current = itemsByKey[matchingKey] ?: return false
            itemsByKey[matchingKey] = current.copy(segmentCount = current.segmentCount + 1)
            return true
        }
        pendingSegmentsByDir[segDir] = (pendingSegmentsByDir[segDir] ?: 0) + 1
        return false
    }

    private fun consumePendingSegments(playlistDir: String?): Int {
        if (playlistDir == null) return 0
        var total = 0
        val iterator = pendingSegmentsByDir.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (isPendingDirForPlaylist(entry.key, playlistDir)) {
                total += entry.value
                iterator.remove()
            }
        }
        return total
    }

    private fun isPendingDirForPlaylist(pendingDir: String, playlistDir: String): Boolean {
        if (pendingDir == playlistDir) return true
        if (!pendingDir.startsWith(playlistDir)) return false
        val hasLongerPlaylist = itemsByKey.values.any { item ->
            if (item.kind != SniffedMediaKind.HLS_PLAYLIST) return@any false
            val dir = parentDirectory(item.url) ?: return@any false
            dir.length > playlistDir.length && (pendingDir == dir || pendingDir.startsWith(dir))
        }
        if (hasLongerPlaylist) return false
        val relative = pendingDir.removePrefix(playlistDir).trimEnd('/')
        return relative.isNotEmpty() && !relative.contains('/')
    }

    companion object {
        const val DEFAULT_MIN_DIRECT_VIDEO_BYTES: Long = 100L * 1024L
        private const val MAX_SEEN_SEGMENT_URLS = 2_000

        private val ALLOWED_SCHEMES = setOf("http", "https")
        private val PLAYLIST_MIMES = setOf(
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl",
            "audio/mpegurl",
            "audio/x-mpegurl",
            "application/mpegurl",
        )
        private val DASH_MIMES = setOf("application/dash+xml")
        private val SEGMENT_MIMES = setOf("video/mp2t", "video/iso.segment")
        private val NOISE_MIME_PREFIXES = listOf("image/", "font/", "text/")
        private val NOISE_EXACT_MIMES = setOf(
            "application/javascript",
            "application/json",
            "application/xml",
            "application/wasm",
        )
        private val NOISE_EXTENSIONS = setOf(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".ico", ".bmp",
            ".css", ".js", ".mjs", ".woff", ".woff2", ".ttf", ".otf",
            ".vtt", ".srt", ".ass", ".ssa", ".json", ".xml", ".html", ".htm",
        )
        private val PLAYLIST_EXTENSIONS = setOf(".m3u8", ".m3u")
        private val DASH_EXTENSIONS = setOf(".mpd")
        private val SEGMENT_EXTENSIONS = setOf(".ts", ".m4s")
        private val VIDEO_EXTENSIONS = setOf(".mp4", ".mkv", ".webm", ".flv", ".mov", ".m4v", ".avi")
        private val AD_HOSTS = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
        )
        private val AD_HOST_PREFIXES = listOf("adservice.google.")
        private val AD_PATH_SEGMENTS = setOf("pagead", "ads", "analytics")

        fun classify(
            resource: RawNetworkResource,
            minDirectVideoBytes: Long = DEFAULT_MIN_DIRECT_VIDEO_BYTES,
        ): SniffedMediaKind? {
            val url = resource.url.trim()
            val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase(Locale.ROOT)
            if (scheme !in ALLOWED_SCHEMES || isAdUrl(url)) return null

            val ext = extractExtension(url)
            if (ext in NOISE_EXTENSIONS) return null

            val mime = resource.mimeType?.cleanMime()
            if (mime != null && isNoiseMime(mime)) {
                // CDNs frequently serve valid .m3u8/.m3u/.mpd manifests as text/plain.
                val fallbackKind = if (mime == "text/plain") classifyByExtension(ext) else null
                return fallbackKind?.takeIf {
                    it == SniffedMediaKind.HLS_PLAYLIST || it == SniffedMediaKind.DASH_MANIFEST
                }
            }

            val kind = classifyByMime(mime) ?: classifyByExtension(ext) ?: return null
            if (kind == SniffedMediaKind.DIRECT_VIDEO && isTooSmallVideo(resource.contentLengthBytes, minDirectVideoBytes)) {
                return null
            }
            return kind
        }

        private fun classifyByMime(mime: String?): SniffedMediaKind? = when {
            mime == null -> null
            mime in PLAYLIST_MIMES -> SniffedMediaKind.HLS_PLAYLIST
            mime in DASH_MIMES -> SniffedMediaKind.DASH_MANIFEST
            mime in SEGMENT_MIMES -> SniffedMediaKind.HLS_SEGMENT
            mime.startsWith("video/") -> SniffedMediaKind.DIRECT_VIDEO
            else -> null
        }

        private fun classifyByExtension(ext: String): SniffedMediaKind? = when (ext) {
            in PLAYLIST_EXTENSIONS -> SniffedMediaKind.HLS_PLAYLIST
            in DASH_EXTENSIONS -> SniffedMediaKind.DASH_MANIFEST
            in SEGMENT_EXTENSIONS -> SniffedMediaKind.HLS_SEGMENT
            in VIDEO_EXTENSIONS -> SniffedMediaKind.DIRECT_VIDEO
            else -> null
        }

        private fun isNoiseMime(mime: String): Boolean {
            if (mime in PLAYLIST_MIMES || mime in DASH_MIMES || mime in SEGMENT_MIMES) return false
            if (mime in NOISE_EXACT_MIMES) return true
            if (NOISE_MIME_PREFIXES.any { mime.startsWith(it) }) return true
            return mime.startsWith("audio/")
        }

        private fun isAdUrl(url: String): Boolean {
            val (host, path) = runCatching {
                val uri = URI(url)
                uri.host?.lowercase(Locale.ROOT).orEmpty() to uri.rawPath.orEmpty().lowercase(Locale.ROOT)
            }.getOrElse {
                val withoutScheme = url.substringAfter("://", "").lowercase(Locale.ROOT)
                val h = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
                val p = "/" + withoutScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
                h to p
            }
            if (AD_HOSTS.any { host == it || host.endsWith(".$it") }) return true
            if (AD_HOST_PREFIXES.any { host.startsWith(it) }) return true
            if (host == "analytics" || host.startsWith("analytics.") || host.contains(".analytics.")) return true
            return path.split('/').any { it in AD_PATH_SEGMENTS }
        }

        private fun isTooSmallVideo(contentLengthBytes: Long, minBytes: Long): Boolean =
            contentLengthBytes in 0L until minBytes

        private fun extractExtension(url: String): String {
            val path = url.substringBefore('?').substringBefore('#')
            val leaf = path.substringAfterLast('/', "")
            val dot = leaf.lastIndexOf('.')
            return if (dot >= 0) leaf.substring(dot).lowercase(Locale.ROOT) else ""
        }

        private fun parentDirectory(url: String): String? {
            val clean = url.substringBefore('?').substringBefore('#')
            val slash = clean.lastIndexOf('/')
            val schemeEnd = clean.indexOf("://")
            if (schemeEnd < 0 || slash <= schemeEnd + 2) return null
            return clean.substring(0, slash + 1)
        }

        fun canonicalKey(url: String): String {
            val trimmed = url.trim().substringBefore('#')
            if (trimmed.isEmpty()) return ""
            return runCatching {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
                if (scheme.isEmpty() || host.isEmpty()) return@runCatching trimmed
                val port = uri.port
                val isDefaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
                val portPart = if (port > 0 && !isDefaultPort) ":$port" else ""
                val rawPath = uri.rawPath.orEmpty()
                val query = uri.rawQuery?.let { "?$it" }.orEmpty()
                "$scheme://$host$portPart$rawPath$query"
            }.getOrDefault(trimmed)
        }

        private fun resolveTitle(resource: RawNetworkResource): String =
            resource.pageTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: StreamUrlParser.inferTitleFromUrl(resource.url)

        private fun mergeHeaders(
            existing: Map<String, String>,
            incoming: Map<String, String>,
        ): Map<String, String> {
            if (incoming.isEmpty()) return existing
            val merged = LinkedHashMap<String, String>()
            val keysByLower = HashMap<String, String>()

            fun putHeader(rawKey: String, rawValue: String) {
                val cleanKey = rawKey.trim()
                val cleanValue = rawValue.trim()
                if (cleanKey.isEmpty() || cleanValue.isEmpty()) return
                val lower = cleanKey.lowercase(Locale.ROOT)
                keysByLower[lower]?.let { previousKey ->
                    if (previousKey != cleanKey) merged.remove(previousKey)
                }
                keysByLower[lower] = cleanKey
                merged[cleanKey] = cleanValue
            }

            existing.forEach { (key, value) -> putHeader(key, value) }
            incoming.forEach { (key, value) -> putHeader(key, value) }
            return merged
        }

        private fun maxKnown(a: Long, b: Long): Long = when {
            b > 0L && a > 0L -> maxOf(a, b)
            b > 0L -> b
            else -> a
        }

        private fun String.cleanMime(): String? =
            substringBefore(';').trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }

        private fun SniffedMediaKind.sortPriority(): Int = when (this) {
            SniffedMediaKind.HLS_PLAYLIST -> 0
            SniffedMediaKind.DASH_MANIFEST -> 1
            SniffedMediaKind.DIRECT_VIDEO -> 2
            SniffedMediaKind.HLS_SEGMENT -> 3
        }
    }
}
