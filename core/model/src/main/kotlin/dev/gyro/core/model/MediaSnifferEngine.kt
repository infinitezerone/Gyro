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
        val dir = parentDirectory(normalizedUrl)
        if (kind == SniffedMediaKind.HLS_SEGMENT) {
            return ingestSegment(normalizedUrl)
        }
        if (shouldFoldSiblingVideo(resource, kind, dir, normalizedUrl)) {
            return ingestSegment(normalizedUrl)
        }
        val key = canonicalKey(normalizedUrl)
        val existing = itemsByKey[key]
        val title = resolveTitle(resource)
        val mergedHeaders = mergeHeaders(existing?.headers.orEmpty(), resource.headers)
        val cleanPoster = resource.posterUrl?.trim()?.takeIf { it.isNotBlank() }
        if (existing != null) {
            val updated = existing.copy(
                title = existing.title.ifBlank { title },
                mimeType = resource.mimeType?.cleanMime() ?: existing.mimeType,
                contentLengthBytes = maxKnown(existing.contentLengthBytes, resource.contentLengthBytes),
                durationMs = maxKnown(existing.durationMs, resource.durationMs),
                resolutionLabel = resource.resolutionLabel?.takeIf { it.isNotBlank() } ?: existing.resolutionLabel,
                headers = mergedHeaders,
                posterUrl = existing.posterUrl?.takeIf { it.isNotBlank() } ?: cleanPoster,
            )
            if (updated == existing) return false
            itemsByKey[key] = updated
            return true
        }
        val foldedSegments = if (kind == SniffedMediaKind.HLS_PLAYLIST || kind == SniffedMediaKind.DASH_MANIFEST) {
            consumePendingSegments(dir) + consumeDirectVideosInDir(dir)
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
            posterUrl = cleanPoster,
        )
        return true
    }

    fun snapshot(): List<SniffedMediaItem> =
        itemsByKey.values.sortedWith(
            compareByDescending<SniffedMediaItem> { durationTier(it.durationMs) }
                .thenBy { it.kind.sortPriority() }
                .thenByDescending { resolutionPixels(it.resolutionLabel) }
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

    private fun shouldFoldSiblingVideo(
        resource: RawNetworkResource,
        kind: SniffedMediaKind,
        dir: String?,
        normalizedUrl: String,
    ): Boolean =
        kind == SniffedMediaKind.DIRECT_VIDEO &&
            resource.source != SniffedSource.DOM_VIDEO &&
            isSegmentSized(resource.contentLengthBytes) &&
            extractExtension(normalizedUrl) in FMP4_VIDEO_EXTENSIONS &&
            hasNonRootManifestInDirectory(dir)

    private fun hasNonRootManifestInDirectory(dir: String?): Boolean {
        if (dir == null || !isSubpathDirectory(dir)) return false
        return itemsByKey.values.any { item ->
            (item.kind == SniffedMediaKind.HLS_PLAYLIST || item.kind == SniffedMediaKind.DASH_MANIFEST) &&
                parentDirectory(item.url)?.let { manifestDir ->
                    isSubpathDirectory(manifestDir) && (dir == manifestDir || dir.startsWith(manifestDir))
                } == true
        }
    }

    private fun consumeDirectVideosInDir(manifestDir: String?): Int {
        if (manifestDir == null || !isSubpathDirectory(manifestDir)) return 0
        var folded = 0
        val iterator = itemsByKey.entries.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next().value
            if (item.kind == SniffedMediaKind.DIRECT_VIDEO &&
                isSegmentSized(item.contentLengthBytes) &&
                extractExtension(item.url) in FMP4_VIDEO_EXTENSIONS &&
                parentDirectory(item.url) == manifestDir
            ) {
                folded += 1
                iterator.remove()
            }
        }
        return folded
    }

    private fun isSubpathDirectory(dir: String): Boolean =
        dir.substringAfter("://", "").count { it == '/' } >= 2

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
        private const val MAX_FMP4_SEGMENT_BYTES: Long = 10L * 1024L * 1024L
        private const val MAX_BANNER_AD_BYTES: Long = 2L * 1024L * 1024L
        private const val MAX_SEEN_SEGMENT_URLS = 2_000
        private val BANNER_AD_DIM_REGEX = Regex("""(^|[_.-])(300x250|728x90|320x50|160x600|300x600)([_.-]|$)""")
        private val HLS_HOST_TOKEN_REGEX = Regex("""(^|[.-])hls(\d*|[.-]|$)""")
        private val HLS_PATH_SEGMENT_REGEX = Regex("""/(b-)?hls(-[^/]*)?/|/cmaf/|/fmp4/|/segments?/|/chunks?/""")
        private val FMP4_INIT_REGEX = Regex("""^init([_-].*)?\.(mp4|m4v)$""")
        private val FMP4_SEG_REGEX = Regex("""(^|[_-])(seg|segment|chunk|frag|part)[_-]?\d+.*\.(mp4|m4v)$""")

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
        private val SEGMENT_EXTENSIONS = setOf(".ts", ".m4s", ".m4f", ".cmfv", ".cmfa", ".fmp4")
        private val FMP4_VIDEO_EXTENSIONS = setOf(".mp4", ".m4v")
        private val VIDEO_EXTENSIONS = setOf(".mp4", ".mkv", ".webm", ".flv", ".mov", ".m4v", ".avi")
        private val AD_HOSTS = setOf(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "saawsedge.com",
            "doppiocdn.com",
            "doppiocdn.org",
            "doppiocdn.net",
            "exoclick.com",
            "exosrv.com",
            "realsrv.com",
            "magsrv.com",
            "trafficjunky.net",
            "trafficjunky.com",
            "juicyads.com",
            "tsyndicate.com",
            "adtng.com",
            "popads.net",
            "popcash.net",
            "propellerads.com",
            "adsterra.com",
            "clickadu.com",
            "hilltopads.net",
            "adnxs.com",
            "criteo.com",
            "outbrain.com",
            "taboola.com",
            "mgid.com",
            "a-ads.com",
            "googletagmanager.com",
            "google-analytics.com",
            "imasdk.googleapis.com",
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

            val mime = resource.mimeType?.cleanMime()
            val isExplicitManifestMime = mime in PLAYLIST_MIMES || mime in DASH_MIMES
            val ext = extractExtension(url)
            if (!isExplicitManifestMime && ext in NOISE_EXTENSIONS) return null
            val dispExt = resource.suggestedFileName?.let(::extractFileNameExtension).orEmpty()

            if (mime != null && isNoiseMime(mime)) {
                // CDNs frequently serve valid .m3u8/.m3u/.mpd manifests as text/plain.
                val fallbackKind = if (mime == "text/plain") {
                    classifyByExtension(ext) ?: classifyByExtension(dispExt)
                } else {
                    null
                }
                return fallbackKind?.takeIf {
                    it == SniffedMediaKind.HLS_PLAYLIST || it == SniffedMediaKind.DASH_MANIFEST
                }
            }

            val kind = classifyByMime(mime)
                ?: classifyByExtension(ext)
                ?: classifyByExtension(dispExt)
                ?: return null
            if (kind == SniffedMediaKind.DIRECT_VIDEO) {
                if (resource.source != SniffedSource.DOM_VIDEO &&
                    isLikelyFmp4Segment(url, resource.contentLengthBytes)
                ) {
                    return SniffedMediaKind.HLS_SEGMENT
                }
                if (isBannerAdVideo(url, resource.contentLengthBytes)) {
                    return null
                }
                if (isTooSmallVideo(resource.contentLengthBytes, minDirectVideoBytes)) {
                    return null
                }
            }
            return kind
        }

        private fun isSegmentSized(contentLengthBytes: Long): Boolean =
            contentLengthBytes < 0L || contentLengthBytes < MAX_FMP4_SEGMENT_BYTES

        private fun isLikelyFmp4Segment(url: String, contentLengthBytes: Long): Boolean {
            if (!isSegmentSized(contentLengthBytes)) return false
            val (host, path) = runCatching {
                val uri = URI(url)
                uri.host?.lowercase(Locale.ROOT).orEmpty() to uri.rawPath.orEmpty().lowercase(Locale.ROOT)
            }.getOrElse {
                val withoutScheme = url.substringAfter("://", "").lowercase(Locale.ROOT)
                val h = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
                val p = "/" + withoutScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
                h to p
            }
            if (HLS_HOST_TOKEN_REGEX.containsMatchIn(host) || HLS_PATH_SEGMENT_REGEX.containsMatchIn(path)) {
                return true
            }
            val leaf = path.substringAfterLast('/', "")
            return FMP4_INIT_REGEX.matches(leaf) || FMP4_SEG_REGEX.matches(leaf)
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

        fun isKnownAdHost(urlOrHost: String): Boolean {
            val host = extractLowerHost(urlOrHost)
            if (host.isEmpty()) return false
            return AD_HOSTS.any { host == it || host.endsWith(".$it") } ||
                AD_HOST_PREFIXES.any { host.startsWith(it) }
        }

        fun matchesBlockedHost(url: String, blockedHosts: Set<String>): Boolean {
            if (blockedHosts.isEmpty()) return false
            val host = extractLowerHost(url)
            if (host.isEmpty()) return false
            return blockedHosts.any { blocked ->
                val clean = blocked.trim().lowercase(Locale.ROOT)
                clean.isNotEmpty() && (host == clean || host.endsWith(".$clean"))
            }
        }

        private fun extractLowerHost(urlOrHost: String): String {
            val trimmed = urlOrHost.trim()
            if (trimmed.isEmpty()) return ""
            if (!trimmed.contains("://")) {
                return trimmed.substringBefore('/').substringBefore('?').substringBefore(':').lowercase(Locale.ROOT)
            }
            return runCatching {
                URI(trimmed).host?.lowercase(Locale.ROOT).orEmpty()
            }.getOrElse {
                trimmed.substringAfter("://", "")
                    .substringBefore('/')
                    .substringBefore('?')
                    .substringBefore('#')
                    .substringBefore(':')
                    .lowercase(Locale.ROOT)
            }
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

        private fun isBannerAdVideo(url: String, contentLengthBytes: Long): Boolean {
            if (contentLengthBytes >= MAX_BANNER_AD_BYTES) return false
            val leaf = url.substringBefore('?').substringBefore('#').substringAfterLast('/', "").lowercase(Locale.ROOT)
            return leaf.isNotEmpty() && BANNER_AD_DIM_REGEX.containsMatchIn(leaf)
        }

        private fun extractExtension(url: String): String {
            val path = url.substringBefore('?').substringBefore('#')
            val leaf = path.substringAfterLast('/', "")
            val dot = leaf.lastIndexOf('.')
            return if (dot >= 0) leaf.substring(dot).lowercase(Locale.ROOT) else ""
        }

        private fun extractFileNameExtension(fileName: String): String {
            val leaf = cleanSuggestedFileName(fileName) ?: return ""
            val dot = leaf.lastIndexOf('.')
            return if (dot >= 0) leaf.substring(dot).lowercase(Locale.ROOT) else ""
        }

        private fun cleanSuggestedFileName(raw: String?): String? {
            val cleaned = raw
                ?.trim()
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.trim()
                .orEmpty()
            return cleaned.takeIf { it.isNotEmpty() }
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
                ?: cleanSuggestedFileName(resource.suggestedFileName)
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

        private fun durationTier(durationMs: Long): Int = when {
            durationMs >= LONG_VIDEO_DURATION_MS -> 3
            durationMs >= MEDIUM_VIDEO_DURATION_MS -> 2
            durationMs < 0L -> 1
            else -> 0
        }

        private fun resolutionPixels(label: String?): Int {
            val clean = label?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (clean.isEmpty()) return 0
            val dims = clean.split('x')
            if (dims.size == 2) {
                val w = dims[0].toIntOrNull() ?: 0
                val h = dims[1].toIntOrNull() ?: 0
                if (w > 0 && h > 0) return w * h
            }
            val pVal = clean.removeSuffix("p").toIntOrNull()
            return if (pVal != null && pVal > 0) pVal * pVal else 0
        }

        private const val LONG_VIDEO_DURATION_MS: Long = 60_000L
        private const val MEDIUM_VIDEO_DURATION_MS: Long = 15_000L
    }
}
