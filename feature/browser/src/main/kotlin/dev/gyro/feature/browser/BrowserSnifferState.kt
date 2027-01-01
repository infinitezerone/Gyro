package dev.gyro.feature.browser

import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.StreamUrlParser
import java.util.Locale
import kotlinx.coroutines.Job

internal data class SniffedEnrichment(
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val mimeType: String? = null,
)

internal enum class ProbeAttemptState {
    IN_FLIGHT,
    IN_FLIGHT_RETRY,
    SUCCEEDED,
    FAILED_NO_AUTH,
    FAILED_FINAL,
}

internal data class SnifferUpdate(
    val snapshot: List<SniffedMediaItem>,
    val variantCounts: Map<String, Int>,
)

/** Headers refreshed live from WebView or set by the download client; never persisted across navigations. */
private val EPHEMERAL_HEADER_NAMES = setOf(
    "cookie",
    "referer",
    "user-agent",
    "accept",
    "range",
    "host",
    "connection",
    "content-length",
)

private fun extractIrreplaceableHeaders(headers: Map<String, String>): Map<String, String> {
    if (headers.isEmpty()) return emptyMap()
    val extras = LinkedHashMap<String, String>()
    for ((rawKey, rawValue) in headers) {
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) continue
        if (key.lowercase(Locale.ROOT) !in EPHEMERAL_HEADER_NAMES) {
            extras[key] = value
        }
    }
    return extras
}

internal class TabSnifferData {
    val accumulator = MediaSnifferAccumulator()
    val pageTitles = LinkedHashMap<String, String>()
    val pagePosters = LinkedHashMap<String, String>()
    val probeStates = LinkedHashMap<String, ProbeAttemptState>()
    val probeJobs = mutableListOf<Job>()
    val enrichedMeta = LinkedHashMap<String, SniffedEnrichment>()
    val cachedHlsProbes = LinkedHashMap<String, HlsProbeResult>()
    val hlsVariantCounts = LinkedHashMap<String, Int>()
    val suppressedChildrenByParent = LinkedHashMap<String, Set<String>>()
    val suppressedChildren = LinkedHashSet<String>()
    /** Lightweight LRU memory of non-standard request headers (e.g. Authorization, X-Token) per URL. */
    val capturedExtraHeadersByUrl = LinkedHashMap<String, Map<String, String>>()
    var hasBlobVideo: Boolean = false

    fun resetSniffer(clearTitles: Boolean) {
        cancelProbes()
        accumulator.clear()
        if (clearTitles) {
            pageTitles.clear()
            pagePosters.clear()
        }
        probeStates.clear()
        enrichedMeta.clear()
        cachedHlsProbes.clear()
        hlsVariantCounts.clear()
        suppressedChildrenByParent.clear()
        suppressedChildren.clear()
        hasBlobVideo = false
    }

    fun cancelProbes() {
        val toCancel = probeJobs.toList()
        probeJobs.clear()
        toCancel.forEach { it.cancel() }
    }

    fun rememberExtraHeaders(canonicalKey: String, headers: Map<String, String>, maxEntries: Int) {
        val extras = extractIrreplaceableHeaders(headers)
        if (extras.isEmpty()) return
        capturedExtraHeadersByUrl.remove(canonicalKey)
        capturedExtraHeadersByUrl[canonicalKey] = extras
        while (capturedExtraHeadersByUrl.size > maxEntries) {
            val oldest = capturedExtraHeadersByUrl.keys.firstOrNull() ?: break
            capturedExtraHeadersByUrl.remove(oldest)
        }
    }

    fun mergeRememberedExtraHeaders(canonicalKey: String, resource: RawNetworkResource): RawNetworkResource {
        val saved = capturedExtraHeadersByUrl[canonicalKey] ?: return resource
        val merged = mergeRequestHeadersCaseInsensitive(existing = saved, overrides = resource.headers)
        return resource.copy(headers = merged)
    }
}

internal fun hasAuthOrRefererHeaders(headers: Map<String, String>): Boolean =
    headers.entries.any { (key, value) ->
        value.isNotBlank() && (
            key.equals("Cookie", ignoreCase = true) ||
                key.equals("Referer", ignoreCase = true)
            )
    }

/**
 * Thread-safe per-tab sniffer state container handling HLS child-variant suppression, metadata
 * enrichment overrides, proactive probe retry eligibility, and lightweight header memory for
 * re-scanned media URLs after BFCache back/forward navigation.
 */
internal class BrowserSnifferState {

    private val lock = Any()
    private val tabs = LinkedHashMap<String, TabSnifferData>()

    fun ensureTab(tabId: String) {
        synchronized(lock) {
            tabs.getOrPut(tabId) { TabSnifferData() }
        }
    }

    fun removeTab(tabId: String) {
        synchronized(lock) {
            tabs.remove(tabId)?.cancelProbes()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            tabs.values.forEach { it.cancelProbes() }
            tabs.clear()
        }
    }

    fun resetTab(tabId: String, clearTitles: Boolean) {
        synchronized(lock) {
            tabs[tabId]?.resetSniffer(clearTitles)
        }
    }

    fun markBlobVideoDetected(tabId: String): Boolean = synchronized(lock) {
        val data = tabs[tabId] ?: return@synchronized false
        if (data.hasBlobVideo) return@synchronized false
        data.hasBlobVideo = true
        true
    }

    fun hasBlobVideo(tabId: String): Boolean = synchronized(lock) {
        tabs[tabId]?.hasBlobVideo == true
    }

    fun readSnapshot(tabId: String): SnifferUpdate = synchronized(lock) {
        val data = tabs[tabId] ?: return@synchronized SnifferUpdate(emptyList(), emptyMap())
        buildUpdateLocked(data)
    }

    fun readCachedHlsProbe(tabId: String, url: String): HlsProbeResult? = synchronized(lock) {
        val key = MediaSnifferAccumulator.canonicalKey(url)
        tabs[tabId]?.cachedHlsProbes?.get(key)
    }

    fun ingestCandidate(
        tabId: String,
        resource: RawNetworkResource,
    ): Pair<SnifferUpdate, SniffedMediaItem?>? = synchronized(lock) {
        val data = tabs[tabId] ?: return@synchronized null
        val resourceKey = MediaSnifferAccumulator.canonicalKey(resource.url)
        val enrichedResource = if (resourceKey.isNotEmpty()) {
            data.rememberExtraHeaders(resourceKey, resource.headers, MAX_CAPTURED_HEADER_ENTRIES)
            data.mergeRememberedExtraHeaders(resourceKey, resource)
        } else {
            resource
        }
        if (!data.accumulator.ingest(enrichedResource)) return@synchronized null
        val update = buildUpdateLocked(data)
        val probeTarget = update.snapshot.firstOrNull { item ->
            MediaSnifferAccumulator.canonicalKey(item.url) == resourceKey &&
                shouldProactivelyProbeLocked(data, resourceKey, item)
        }
        if (probeTarget != null) {
            val previous = data.probeStates[resourceKey]
            data.probeStates[resourceKey] = if (previous == ProbeAttemptState.FAILED_NO_AUTH) {
                ProbeAttemptState.IN_FLIGHT_RETRY
            } else {
                ProbeAttemptState.IN_FLIGHT
            }
        }
        update to probeTarget
    }

    fun registerProbeJob(tabId: String, job: Job) {
        val expectedToken = synchronized(lock) {
            val data = tabs[tabId] ?: return
            data.probeJobs.add(job)
            data
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                val current = tabs[tabId]
                if (current === expectedToken) {
                    current.probeJobs.remove(job)
                }
            }
        }
    }

    fun captureTabToken(tabId: String): TabSnifferData? = synchronized(lock) {
        tabs[tabId]
    }

    fun recordHlsProbeResult(
        tabId: String,
        requestUrl: String,
        probe: HlsProbeResult,
        probedHeaders: Map<String, String>,
        expectedToken: TabSnifferData? = null,
    ): SnifferUpdate? = synchronized(lock) {
        val data = tabs[tabId] ?: return@synchronized null
        if (expectedToken != null && data !== expectedToken) return@synchronized null
        val requestKey = MediaSnifferAccumulator.canonicalKey(requestUrl)
        when (probe) {
            is HlsProbeResult.ReadySingle -> recordReadySingleLocked(data, requestKey, probe)
            is HlsProbeResult.ReadyMaster -> recordReadyMasterLocked(data, requestKey, probe)
            HlsProbeResult.LiveNotSupported,
            is HlsProbeResult.UnsupportedEncryption,
            -> {
                data.probeStates[requestKey] = ProbeAttemptState.FAILED_FINAL
                return@synchronized null
            }
            is HlsProbeResult.Failed -> {
                recordProbeFailureLocked(data, requestKey, probedHeaders)
                return@synchronized null
            }
        }
        buildUpdateLocked(data)
    }

    private fun recordReadySingleLocked(
        data: TabSnifferData,
        requestKey: String,
        probe: HlsProbeResult.ReadySingle,
    ) {
        data.cachedHlsProbes[requestKey] = probe
        data.probeStates[requestKey] = ProbeAttemptState.SUCCEEDED
        val playlistKey = MediaSnifferAccumulator.canonicalKey(probe.playlistUrl)
        val targetKey = MediaSnifferAccumulator.canonicalKey(probe.targetUrl)
        if (targetKey.isNotEmpty() && targetKey != playlistKey && targetKey != requestKey) {
            recordSuppressedChildrenLocked(data, playlistKey, setOf(targetKey))
        }
        data.enrichedMeta[requestKey] = SniffedEnrichment(
            contentLengthBytes = probe.estimatedBytes ?: -1L,
            durationMs = durationSecToMs(probe.durationSec),
        )
    }

    private fun recordReadyMasterLocked(
        data: TabSnifferData,
        requestKey: String,
        probe: HlsProbeResult.ReadyMaster,
    ) {
        data.cachedHlsProbes[requestKey] = probe
        data.probeStates[requestKey] = ProbeAttemptState.SUCCEEDED
        val playlistKey = MediaSnifferAccumulator.canonicalKey(probe.playlistUrl)
        val childKeys = probe.variants
            .mapTo(LinkedHashSet()) { MediaSnifferAccumulator.canonicalKey(it.variant.url) }
            .apply {
                remove("")
                remove(playlistKey)
                remove(requestKey)
            }
        if (childKeys.isNotEmpty()) {
            recordSuppressedChildrenLocked(data, playlistKey, childKeys)
        }
        if (probe.variants.size > 1) {
            data.hlsVariantCounts[requestKey] = probe.variants.size
        }
        val best = probe.variants.firstOrNull()
        data.enrichedMeta[requestKey] = SniffedEnrichment(
            contentLengthBytes = best?.estimatedBytes ?: -1L,
            durationMs = durationSecToMs(best?.durationSec ?: 0.0),
            resolutionLabel = resolveVariantResolution(best),
        )
    }

    private fun durationSecToMs(durationSec: Double): Long =
        if (durationSec > 0.0) (durationSec * MILLIS_PER_SECOND).toLong() else -1L

    private fun resolveVariantResolution(best: HlsResolvedVariant?): String? {
        val v = best?.variant ?: return null
        val w = v.width
        val h = v.height
        return if (w != null && h != null && w > 0 && h > 0) "${w}x$h" else v.resolutionLabel
    }

    fun recordDirectMetadata(
        tabId: String,
        url: String,
        contentType: String?,
        contentLengthBytes: Long,
        expectedToken: TabSnifferData? = null,
    ): SnifferUpdate? = synchronized(lock) {
        val data = tabs[tabId] ?: return@synchronized null
        if (expectedToken != null && data !== expectedToken) return@synchronized null
        val key = MediaSnifferAccumulator.canonicalKey(url)
        data.probeStates[key] = ProbeAttemptState.SUCCEEDED
        val existing = data.enrichedMeta[key]
        data.enrichedMeta[key] = SniffedEnrichment(
            contentLengthBytes = maxKnownBytes(existing?.contentLengthBytes ?: -1L, contentLengthBytes),
            durationMs = existing?.durationMs ?: -1L,
            resolutionLabel = existing?.resolutionLabel,
            mimeType = contentType ?: existing?.mimeType,
        )
        buildUpdateLocked(data)
    }

    fun recordProbeFailure(
        tabId: String,
        url: String,
        probedHeaders: Map<String, String>,
        expectedToken: TabSnifferData? = null,
    ) {
        synchronized(lock) {
            val data = tabs[tabId] ?: return
            if (expectedToken != null && data !== expectedToken) return
            val key = MediaSnifferAccumulator.canonicalKey(url)
            recordProbeFailureLocked(data, key, probedHeaders)
        }
    }

    fun recordRealPageTitle(tabId: String, pageUrl: String, rawTitle: String): List<SniffedMediaItem>? {
        val cleanUrl = pageUrl.trim()
        val pageKey = normalizePageKey(cleanUrl)
        val cleanTitle = rawTitle.trim()
        if (pageKey.isEmpty() || !isRealPageTitle(cleanUrl, cleanTitle)) return null
        return synchronized(lock) {
            val data = tabs[tabId] ?: return@synchronized null
            if (data.pageTitles[pageKey] == cleanTitle) return@synchronized null
            data.pageTitles[pageKey] = cleanTitle
            val items = data.accumulator.snapshot()
            if (items.isEmpty()) return@synchronized null
            applyDisplayOverridesLocked(data, items)
        }
    }

    fun recordPagePoster(tabId: String, pageUrl: String, rawPosterUrl: String): SnifferUpdate? {
        val pageKey = normalizePageKey(pageUrl.trim())
        val cleanPoster = rawPosterUrl.trim()
        if (pageKey.isEmpty() || !isHttpUrl(cleanPoster)) return null
        return synchronized(lock) {
            val data = tabs[tabId] ?: return@synchronized null
            if (data.pagePosters[pageKey] == cleanPoster) return@synchronized null
            data.pagePosters[pageKey] = cleanPoster
            if (data.accumulator.snapshot().isEmpty()) return@synchronized null
            buildUpdateLocked(data)
        }
    }

    private fun recordSuppressedChildrenLocked(
        data: TabSnifferData,
        parentKey: String,
        childKeys: Set<String>,
    ) {
        if (childKeys.isEmpty()) return
        val merged = LinkedHashSet<String>(data.suppressedChildrenByParent[parentKey].orEmpty())
        merged.addAll(childKeys)
        data.suppressedChildrenByParent[parentKey] = merged
        data.suppressedChildren.addAll(childKeys)
    }

    private fun recordProbeFailureLocked(
        data: TabSnifferData,
        key: String,
        probedHeaders: Map<String, String>,
    ) {
        val current = data.probeStates[key]
        if (current == ProbeAttemptState.SUCCEEDED) return
        data.probeStates[key] = if (
            current == ProbeAttemptState.IN_FLIGHT &&
            !hasAuthOrRefererHeaders(probedHeaders)
        ) {
            ProbeAttemptState.FAILED_NO_AUTH
        } else {
            ProbeAttemptState.FAILED_FINAL
        }
    }

    private fun shouldProactivelyProbeLocked(
        data: TabSnifferData,
        key: String,
        item: SniffedMediaItem,
    ): Boolean {
        val state = data.probeStates[key]
        val eligibleByState = when (state) {
            null -> true
            ProbeAttemptState.FAILED_NO_AUTH -> hasAuthOrRefererHeaders(item.headers)
            ProbeAttemptState.IN_FLIGHT,
            ProbeAttemptState.IN_FLIGHT_RETRY,
            ProbeAttemptState.SUCCEEDED,
            ProbeAttemptState.FAILED_FINAL,
            -> false
        }
        if (!eligibleByState) return false
        return when (item.kind) {
            SniffedMediaKind.HLS_PLAYLIST -> true
            SniffedMediaKind.DIRECT_VIDEO -> item.contentLengthBytes <= 0L || item.mimeType.isNullOrBlank()
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> false
        }
    }

    private fun buildUpdateLocked(data: TabSnifferData): SnifferUpdate {
        val items = applyDisplayOverridesLocked(data, data.accumulator.snapshot())
        val variantCounts = if (data.hlsVariantCounts.isEmpty()) {
            emptyMap()
        } else {
            LinkedHashMap<String, Int>().apply {
                for (item in items) {
                    val count = data.hlsVariantCounts[MediaSnifferAccumulator.canonicalKey(item.url)]
                    if (count != null && count > 1) {
                        put(item.url, count)
                    }
                }
            }
        }
        return SnifferUpdate(snapshot = items, variantCounts = variantCounts)
    }

    private fun applyDisplayOverridesLocked(
        data: TabSnifferData,
        items: List<SniffedMediaItem>,
    ): List<SniffedMediaItem> {
        if (items.isEmpty()) return items
        val visible = if (data.suppressedChildren.isEmpty()) {
            items
        } else {
            items.filterNot { item ->
                MediaSnifferAccumulator.canonicalKey(item.url) in data.suppressedChildren
            }
        }
        if (visible.isEmpty() ||
            (data.pageTitles.isEmpty() && data.pagePosters.isEmpty() && data.enrichedMeta.isEmpty())
        ) {
            return visible
        }
        return visible.map { item ->
            val pageKey = normalizePageKey(item.sourcePageUrl)
            val candidateTitle = data.pageTitles[pageKey]
            val resolvedTitle = if (candidateTitle != null && isFallbackTitle(item)) candidateTitle else item.title
            val resolvedPoster = item.posterUrl?.takeIf { it.isNotBlank() } ?: data.pagePosters[pageKey]
            val enrichment = data.enrichedMeta[MediaSnifferAccumulator.canonicalKey(item.url)]
            if (enrichment == null) {
                if (resolvedTitle != item.title || resolvedPoster != item.posterUrl) {
                    item.copy(title = resolvedTitle, posterUrl = resolvedPoster)
                } else {
                    item
                }
            } else {
                item.copy(
                    title = resolvedTitle,
                    mimeType = item.mimeType ?: enrichment.mimeType,
                    contentLengthBytes = maxKnownBytes(item.contentLengthBytes, enrichment.contentLengthBytes),
                    durationMs = if (item.durationMs > 0L) item.durationMs else enrichment.durationMs,
                    resolutionLabel = item.resolutionLabel?.takeIf { it.isNotBlank() } ?: enrichment.resolutionLabel,
                    posterUrl = resolvedPoster,
                )
            }
        }
    }

    private fun maxKnownBytes(current: Long, incoming: Long): Long = when {
        current > 0L -> current
        incoming > 0L -> incoming
        else -> -1L
    }

    private fun isRealPageTitle(pageUrl: String, title: String): Boolean {
        if (pageUrl.isEmpty() || title.isEmpty() || isHttpUrl(title) || isBlankUrl(title)) return false
        return !isHostLikeTitle(pageUrl, title)
    }

    private fun isFallbackTitle(item: SniffedMediaItem): Boolean {
        val title = item.title.trim()
        if (title.isEmpty()) return true
        return isHostLikeTitle(item.url, title) ||
            isHostLikeTitle(item.sourcePageUrl, title) ||
            title.equals(StreamUrlParser.inferTitleFromUrl(item.url), ignoreCase = true)
    }

    private fun isHostLikeTitle(url: String, title: String): Boolean {
        val cleanTitle = title.trim().trimEnd('/')
        val host = extractHost(url)
        val hostPort = extractHostPort(url)
        return (host.isNotEmpty() && cleanTitle.equals(host, ignoreCase = true)) ||
            (hostPort.isNotEmpty() && cleanTitle.equals(hostPort, ignoreCase = true))
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000.0
        const val MAX_CAPTURED_HEADER_ENTRIES = 128
    }
}
