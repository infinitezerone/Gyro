package dev.gyro.feature.browser

import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val MAX_CONCURRENT_PROBES = 3

/**
 * Coordinates sniffed-media downloads, HLS variant probing/selection, batch enqueueing, and
 * background metadata enrichment with bounded concurrency so [BrowserViewModel] stays thin.
 */
internal class BrowserMediaDownloadCoordinator(
    private val scope: CoroutineScope,
    private val snifferState: BrowserSnifferState,
    private val downloadRepository: DownloadRepository,
    private val streamUrlProber: StreamUrlProber,
    private val onSnifferUpdated: (tabId: String, update: SnifferUpdate) -> Unit,
    private val onPickerStateChanged: (BrowserHlsPickerState?) -> Unit,
    private val onEvent: suspend (BrowserUiEvent) -> Unit,
) {
    private val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES)
    private var hlsPickerProbeJob: Job? = null
    private var currentPicker: BrowserHlsPickerState? = null
    private var isBatchDownloading = false

    fun downloadItem(activeTabId: String?, item: SniffedMediaItem) {
        when (item.kind) {
            SniffedMediaKind.HLS_PLAYLIST -> startHlsDownload(activeTabId, item)
            SniffedMediaKind.DIRECT_VIDEO -> launchDirectDownload(item)
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> scope.launch { onEvent(BrowserUiEvent.DownloadFailed()) }
        }
    }

    fun downloadItems(activeTabId: String?, items: List<SniffedMediaItem>) {
        if (items.isEmpty() || isBatchDownloading) return
        isBatchDownloading = true
        val expectedToken = activeTabId?.let(snifferState::captureTabToken)
        scope.launch {
            try {
                val results = coroutineScope {
                    items.map { item ->
                        async { enqueueBatchItem(activeTabId, item, expectedToken) }
                    }.awaitAll()
                }
                val queued = results.count { it }
                onEvent(BrowserUiEvent.BatchDownloadResult(queued = queued, skipped = results.size - queued))
            } finally {
                isBatchDownloading = false
            }
        }
    }

    fun selectHlsVariant(resolved: HlsResolvedVariant) {
        val ready = currentPicker as? BrowserHlsPickerState.Ready ?: return
        setPicker(null)
        val item = ready.item
        scope.launch {
            val event = try {
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = resolved.variant.url,
                    displayName = item.title,
                    estimatedBytes = resolved.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                BrowserUiEvent.DownloadQueued
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                BrowserUiEvent.DownloadFailed(e.message)
            }
            onEvent(event)
        }
    }

    fun dismissHlsPicker() {
        hlsPickerProbeJob?.cancel()
        hlsPickerProbeJob = null
        if (currentPicker != null) {
            setPicker(null)
        }
    }

    fun launchMetadataProbe(tabId: String, item: SniffedMediaItem) {
        val expectedToken = snifferState.captureTabToken(tabId)
        val job = scope.launch {
            try {
                probeSemaphore.withPermit {
                    probeItemMetadata(tabId, item, expectedToken)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                snifferState.recordProbeFailure(tabId, item.url, item.headers, expectedToken)
            }
        }
        snifferState.registerProbeJob(tabId, job)
    }

    private suspend fun probeItemMetadata(
        tabId: String,
        item: SniffedMediaItem,
        expectedToken: TabSnifferData?,
    ) {
        when (item.kind) {
            SniffedMediaKind.HLS_PLAYLIST -> {
                val probe = downloadRepository.probeHlsUrl(item.url, item.headers)
                val update = snifferState.recordHlsProbeResult(
                    tabId = tabId,
                    requestUrl = item.url,
                    probe = probe,
                    probedHeaders = item.headers,
                    expectedToken = expectedToken,
                )
                if (update != null) onSnifferUpdated(tabId, update)
            }
            SniffedMediaKind.DIRECT_VIDEO -> {
                val meta = streamUrlProber.probeMetadata(item.url, item.headers)
                if (meta == null) {
                    snifferState.recordProbeFailure(tabId, item.url, item.headers, expectedToken)
                    return
                }
                val update = snifferState.recordDirectMetadata(
                    tabId = tabId,
                    url = item.url,
                    contentType = meta.contentType,
                    contentLengthBytes = meta.contentLengthBytes,
                    expectedToken = expectedToken,
                )
                if (update != null) onSnifferUpdated(tabId, update)
            }
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> Unit
        }
    }

    private fun launchDirectDownload(item: SniffedMediaItem) {
        scope.launch {
            val event = try {
                enqueueDirectItem(item)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                BrowserUiEvent.DownloadFailed(e.message)
            }
            onEvent(event)
        }
    }

    private fun startHlsDownload(tabId: String?, item: SniffedMediaItem) {
        val cached = tabId?.let { snifferState.readCachedHlsProbe(it, item.url) }
        hlsPickerProbeJob?.cancel()
        if (cached != null) {
            hlsPickerProbeJob = scope.launch {
                handleHlsProbeResultForDownload(item, cached)
            }
            return
        }
        val expectedToken = tabId?.let(snifferState::captureTabToken)
        setPicker(BrowserHlsPickerState.Probing(item))
        hlsPickerProbeJob = scope.launch {
            try {
                val probe = downloadRepository.probeHlsUrl(item.url, item.headers)
                if (tabId != null) {
                    val update = snifferState.recordHlsProbeResult(
                        tabId = tabId,
                        requestUrl = item.url,
                        probe = probe,
                        probedHeaders = item.headers,
                        expectedToken = expectedToken,
                    )
                    if (update != null) onSnifferUpdated(tabId, update)
                }
                handleHlsProbeResultForDownload(item, probe)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                setPicker(null)
                onEvent(BrowserUiEvent.DownloadFailed(e.message))
            }
        }
    }

    private suspend fun handleHlsProbeResultForDownload(
        item: SniffedMediaItem,
        probe: HlsProbeResult,
    ) {
        when (probe) {
            is HlsProbeResult.ReadySingle -> {
                setPicker(null)
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = probe.targetUrl,
                    displayName = item.title,
                    estimatedBytes = probe.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                onEvent(BrowserUiEvent.DownloadQueued)
            }
            is HlsProbeResult.ReadyMaster -> handleMasterProbeForDownload(item, probe)
            HlsProbeResult.LiveNotSupported -> {
                setPicker(null)
                onEvent(BrowserUiEvent.DownloadLiveNotSupported)
            }
            is HlsProbeResult.UnsupportedEncryption -> {
                setPicker(null)
                onEvent(BrowserUiEvent.DownloadEncryptionUnsupported(probe.method))
            }
            is HlsProbeResult.Failed -> {
                setPicker(null)
                onEvent(BrowserUiEvent.DownloadFailed(probe.reason))
            }
        }
    }

    private suspend fun handleMasterProbeForDownload(
        item: SniffedMediaItem,
        probe: HlsProbeResult.ReadyMaster,
    ) {
        when {
            probe.variants.isEmpty() -> {
                setPicker(null)
                onEvent(BrowserUiEvent.DownloadFailed())
            }
            probe.variants.size == 1 -> {
                val only = probe.variants.first()
                setPicker(null)
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = only.variant.url,
                    displayName = item.title,
                    estimatedBytes = only.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                onEvent(BrowserUiEvent.DownloadQueued)
            }
            else -> setPicker(BrowserHlsPickerState.Ready(item, probe.variants))
        }
    }

    private suspend fun enqueueBatchItem(
        tabId: String?,
        item: SniffedMediaItem,
        expectedToken: TabSnifferData?,
    ): Boolean = try {
        when (item.kind) {
            SniffedMediaKind.DIRECT_VIDEO -> {
                enqueueDirectItem(item)
                true
            }
            SniffedMediaKind.HLS_PLAYLIST -> enqueueBatchHlsItem(tabId, item, expectedToken)
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> false
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        false
    }

    private suspend fun enqueueBatchHlsItem(
        tabId: String?,
        item: SniffedMediaItem,
        expectedToken: TabSnifferData?,
    ): Boolean {
        val cached = tabId?.let { snifferState.readCachedHlsProbe(it, item.url) }
        val probe = cached ?: probeSemaphore.withPermit {
            downloadRepository.probeHlsUrl(item.url, item.headers).also { result ->
                if (tabId != null) {
                    val update = snifferState.recordHlsProbeResult(
                        tabId = tabId,
                        requestUrl = item.url,
                        probe = result,
                        probedHeaders = item.headers,
                        expectedToken = expectedToken,
                    )
                    if (update != null) onSnifferUpdated(tabId, update)
                }
            }
        }
        return when (probe) {
            is HlsProbeResult.ReadySingle -> {
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = probe.targetUrl,
                    displayName = item.title,
                    estimatedBytes = probe.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                true
            }
            is HlsProbeResult.ReadyMaster -> {
                val best = probe.variants.firstOrNull() ?: return false
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = best.variant.url,
                    displayName = item.title,
                    estimatedBytes = best.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                true
            }
            HlsProbeResult.LiveNotSupported,
            is HlsProbeResult.UnsupportedEncryption,
            is HlsProbeResult.Failed,
            -> false
        }
    }

    private suspend fun enqueueDirectItem(item: SniffedMediaItem): BrowserUiEvent {
        downloadRepository.enqueueUrl(
            url = item.url,
            displayName = item.title,
            totalBytes = item.contentLengthBytes,
            headers = item.headers,
        )
        return BrowserUiEvent.DownloadQueued
    }

    private fun setPicker(next: BrowserHlsPickerState?) {
        currentPicker = next
        onPickerStateChanged(next)
    }
}
