package dev.gyro.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.StreamUrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

sealed interface BrowserHlsPickerState {
    val item: SniffedMediaItem

    data class Probing(override val item: SniffedMediaItem) : BrowserHlsPickerState

    data class Ready(
        override val item: SniffedMediaItem,
        val variants: List<HlsResolvedVariant>,
    ) : BrowserHlsPickerState
}

data class BrowserUiState(
    val tabs: List<BrowserTabSummary> = emptyList(),
    val activeTabId: String? = null,
    val addressBarText: String = "",
    val currentUrl: String = "",
    val currentTitle: String = "",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val isDesktopMode: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val sniffedItems: List<SniffedMediaItem> = emptyList(),
    val hlsVariantCounts: Map<String, Int> = emptyMap(),
    val hlsPicker: BrowserHlsPickerState? = null,
)

private data class SniffedEnrichment(
    val contentLengthBytes: Long = -1L,
    val durationMs: Long = -1L,
    val resolutionLabel: String? = null,
    val mimeType: String? = null,
)

sealed interface BrowserUiEvent {
    data object DownloadQueued : BrowserUiEvent
    data object DownloadLiveNotSupported : BrowserUiEvent
    data class DownloadEncryptionUnsupported(val method: String) : BrowserUiEvent
    data class DownloadFailed(val reason: String? = null) : BrowserUiEvent
}

private data class TabRuntimeState(
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val errorMessage: String? = null,
    val lastCommittedUrl: String = "",
    val lastCommittedTitle: String = "",
)

private const val MAX_RECENT_VISITS = 8
private const val MILLIS_PER_SECOND = 1000.0

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val browserHistoryRepository: BrowserHistoryRepository,
    private val downloadRepository: DownloadRepository,
    private val streamUrlProber: StreamUrlProber,
) : ViewModel() {

    private val snifferLock = Any()
    private val snifferAccumulators = LinkedHashMap<String, MediaSnifferAccumulator>()
    private val pageTitlesByTab = LinkedHashMap<String, MutableMap<String, String>>()
    private val probedUrlsByTab = LinkedHashMap<String, MutableSet<String>>()
    private val probeJobsByTab = LinkedHashMap<String, MutableList<Job>>()
    private val enrichedMetaByTab = LinkedHashMap<String, MutableMap<String, SniffedEnrichment>>()
    private val cachedHlsProbesByTab = LinkedHashMap<String, MutableMap<String, HlsProbeResult>>()
    private val hlsVariantCountsByTab = LinkedHashMap<String, MutableMap<String, Int>>()
    private val runtimeByTab = LinkedHashMap<String, TabRuntimeState>()
    private var hlsPickerProbeJob: Job? = null

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<BrowserUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowserUiEvent> = _events.asSharedFlow()

    val recentVisits: StateFlow<List<BrowserHistoryEntry>> =
        browserHistoryRepository.observeHistory()
            .map { entries -> entries.take(MAX_RECENT_VISITS) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    private var initialTabEnsured = false
    private var isAddressBarFocused = false

    fun setAddressBarFocused(focused: Boolean) {
        isAddressBarFocused = focused
    }

    fun ensureInitialTab(initialUrl: String?) {
        if (initialTabEnsured && _uiState.value.tabs.isNotEmpty()) return
        initialTabEnsured = true
        val normalized = initialUrl?.let(::normalizeBrowserInput).orEmpty()
        createTab(normalized.takeIf { it.isNotEmpty() })
    }

    fun createTab(initialUrl: String? = null): String? {
        val current = _uiState.value
        if (current.tabs.size >= BrowserTabManager.MAX_TABS) return null
        val tabId = UUID.randomUUID().toString()
        val startUrl = initialUrl?.let(::normalizeBrowserInput).orEmpty()
        val summary = BrowserTabSummary(
            id = tabId,
            url = startUrl,
            title = "",
            isDesktopMode = false,
            canGoBack = false,
            canGoForward = false,
            sniffedCount = 0,
        )
        synchronized(snifferLock) {
            snifferAccumulators[tabId] = MediaSnifferAccumulator()
        }
        runtimeByTab[tabId] = TabRuntimeState(isLoading = startUrl.isNotEmpty())
        _uiState.update { state ->
            state.copy(
                tabs = state.tabs + summary,
                activeTabId = tabId,
                addressBarText = startUrl,
                currentUrl = startUrl,
                currentTitle = "",
                isLoading = startUrl.isNotEmpty(),
                progress = 0,
                isDesktopMode = false,
                canGoBack = false,
                canGoForward = false,
                errorMessage = null,
                sniffedItems = emptyList(),
                hlsVariantCounts = emptyMap(),
                hlsPicker = null,
            )
        }
        return tabId
    }

    fun selectTab(tabId: String) {
        val snapshot = readSniffedSnapshot(tabId)
        val variantCounts = readVariantCounts(tabId)
        val runtime = runtimeByTab[tabId] ?: TabRuntimeState()
        _uiState.update { state ->
            val target = state.tabs.firstOrNull { it.id == tabId } ?: return@update state
            state.copy(
                activeTabId = tabId,
                addressBarText = target.url,
                currentUrl = target.url,
                currentTitle = target.title,
                isLoading = runtime.isLoading,
                progress = runtime.progress,
                isDesktopMode = target.isDesktopMode,
                canGoBack = target.canGoBack,
                canGoForward = target.canGoForward,
                errorMessage = runtime.errorMessage,
                sniffedItems = snapshot,
                hlsVariantCounts = variantCounts,
                hlsPicker = null,
            )
        }
    }

    fun closeTab(tabId: String) {
        synchronized(snifferLock) {
            cancelAndClearTabProbesLocked(tabId)
            snifferAccumulators.remove(tabId)
            pageTitlesByTab.remove(tabId)
            enrichedMetaByTab.remove(tabId)
            cachedHlsProbesByTab.remove(tabId)
            hlsVariantCountsByTab.remove(tabId)
        }
        runtimeByTab.remove(tabId)
        val nextActiveId = _uiState.value.let { state ->
            val remaining = state.tabs.filterNot { it.id == tabId }
            when {
                remaining.isEmpty() -> null
                state.activeTabId == tabId -> remaining.last().id
                else -> state.activeTabId
            }
        }
        if (nextActiveId == null) {
            dismissHlsPicker()
            _uiState.update {
                it.copy(
                    tabs = emptyList(),
                    activeTabId = null,
                    errorMessage = null,
                    sniffedItems = emptyList(),
                    hlsVariantCounts = emptyMap(),
                    hlsPicker = null,
                )
            }
            createTab(null)
            return
        }
        val snapshot = readSniffedSnapshot(nextActiveId)
        val variantCounts = readVariantCounts(nextActiveId)
        val runtime = runtimeByTab[nextActiveId] ?: TabRuntimeState()
        _uiState.update { state ->
            val remaining = state.tabs.filterNot { it.id == tabId }
            val active = remaining.firstOrNull { it.id == nextActiveId }
            state.copy(
                tabs = remaining,
                activeTabId = active?.id,
                addressBarText = active?.url.orEmpty(),
                currentUrl = active?.url.orEmpty(),
                currentTitle = active?.title.orEmpty(),
                isLoading = runtime.isLoading,
                progress = runtime.progress,
                isDesktopMode = active?.isDesktopMode == true,
                canGoBack = active?.canGoBack == true,
                canGoForward = active?.canGoForward == true,
                errorMessage = runtime.errorMessage,
                sniffedItems = snapshot,
                hlsVariantCounts = variantCounts,
                hlsPicker = if (state.activeTabId == tabId) null else state.hlsPicker,
            )
        }
    }

    fun closeAllTabs() {
        dismissHlsPicker()
        synchronized(snifferLock) {
            probeJobsByTab.keys.toList().forEach(::cancelAndClearTabProbesLocked)
            snifferAccumulators.clear()
            pageTitlesByTab.clear()
            probedUrlsByTab.clear()
            enrichedMetaByTab.clear()
            cachedHlsProbesByTab.clear()
            hlsVariantCountsByTab.clear()
        }
        runtimeByTab.clear()
        _uiState.update {
            BrowserUiState()
        }
        createTab(null)
    }

    fun clearSniffedItems(tabId: String) {
        dismissHlsPicker()
        synchronized(snifferLock) {
            resetTabSnifferLocked(tabId)
        }
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(sniffedCount = 0) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    sniffedItems = emptyList(),
                    hlsVariantCounts = emptyMap(),
                    hlsPicker = null,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun navigateHome(tabId: String) {
        dismissHlsPicker()
        synchronized(snifferLock) {
            resetTabSnifferLocked(tabId)
            pageTitlesByTab[tabId]?.clear()
        }
        runtimeByTab[tabId] = TabRuntimeState()
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) {
                    tab.copy(url = "", title = "", sniffedCount = 0)
                } else {
                    tab
                }
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    addressBarText = if (isAddressBarFocused) state.addressBarText else "",
                    currentUrl = "",
                    currentTitle = "",
                    isLoading = false,
                    progress = 0,
                    errorMessage = null,
                    sniffedItems = emptyList(),
                    hlsVariantCounts = emptyMap(),
                    hlsPicker = null,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun updateAddressBarText(text: String) {
        _uiState.update { it.copy(addressBarText = text) }
    }

    fun onUrlSubmitted(tabId: String, normalizedUrl: String) {
        if (normalizedUrl.isEmpty()) return
        dismissHlsPicker()
        synchronized(snifferLock) {
            resetTabSnifferLocked(tabId)
            pageTitlesByTab[tabId]?.clear()
        }
        updateRuntime(tabId) { it.copy(isLoading = true, progress = 0, errorMessage = null) }
        _uiState.update { state ->
            val updated = state.tabs.map {
                if (it.id == tabId) it.copy(url = normalizedUrl, sniffedCount = 0) else it
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updated,
                    addressBarText = if (isAddressBarFocused) state.addressBarText else normalizedUrl,
                    currentUrl = normalizedUrl,
                    isLoading = true,
                    progress = 0,
                    errorMessage = null,
                    sniffedItems = emptyList(),
                    hlsVariantCounts = emptyMap(),
                    hlsPicker = null,
                )
            } else {
                state.copy(tabs = updated)
            }
        }
    }

    fun toggleDesktopMode(tabId: String): Boolean {
        var nextValue = false
        updateTab(tabId) { tab ->
            nextValue = !tab.isDesktopMode
            tab.copy(isDesktopMode = nextValue)
        }
        _uiState.update { state ->
            if (state.activeTabId == tabId) state.copy(isDesktopMode = nextValue) else state
        }
        return nextValue
    }

    fun onPageStarted(tabId: String, url: String) {
        val currentRuntime = runtimeByTab[tabId]
        val changedPage = currentRuntime != null &&
            currentRuntime.lastCommittedUrl.isNotEmpty() &&
            normalizePageKey(currentRuntime.lastCommittedUrl) != normalizePageKey(url)
        if (changedPage) {
            synchronized(snifferLock) {
                resetTabSnifferLocked(tabId)
                pageTitlesByTab[tabId]?.clear()
            }
        }
        updateRuntime(tabId) { it.copy(isLoading = true, progress = 10, errorMessage = null) }
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id != tabId) return@map tab
                tab.copy(
                    url = url.ifBlank { tab.url },
                    sniffedCount = if (changedPage) 0 else tab.sniffedCount,
                )
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    addressBarText = if (isAddressBarFocused) {
                        state.addressBarText
                    } else {
                        url.ifBlank { state.addressBarText }
                    },
                    currentUrl = url.ifBlank { state.currentUrl },
                    isLoading = true,
                    progress = 10,
                    errorMessage = null,
                    sniffedItems = if (changedPage) emptyList() else state.sniffedItems,
                    hlsVariantCounts = if (changedPage) emptyMap() else state.hlsVariantCounts,
                    hlsPicker = if (changedPage) null else state.hlsPicker,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun onPageError(tabId: String, url: String, description: String) {
        val message = description.trim()
        updateRuntime(tabId) { it.copy(isLoading = false, progress = 100, errorMessage = message) }
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(url = url.ifBlank { tab.url }) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    currentUrl = url.ifBlank { state.currentUrl },
                    isLoading = false,
                    progress = 100,
                    errorMessage = message,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        updateRuntime(tabId) { it.copy(isLoading = false, progress = 100) }
        val backfilled = recordRealPageTitle(tabId, url, title)
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id != tabId) return@map tab
                tab.copy(
                    url = url.ifBlank { tab.url },
                    title = title.ifBlank { tab.title },
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                )
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    addressBarText = if (isAddressBarFocused) {
                        state.addressBarText
                    } else {
                        url.ifBlank { state.addressBarText }
                    },
                    currentUrl = url.ifBlank { state.currentUrl },
                    currentTitle = title.ifBlank { state.currentTitle },
                    isLoading = false,
                    progress = 100,
                    canGoBack = canGoBack,
                    canGoForward = canGoForward,
                    sniffedItems = backfilled ?: state.sniffedItems,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun onPageCommitted(tabId: String, url: String, title: String) {
        val cleanUrl = url.trim()
        if (!isHttpUrl(cleanUrl)) return
        val cleanTitle = title.trim()
        val backfilled = recordRealPageTitle(tabId, cleanUrl, cleanTitle)
        if (backfilled != null) {
            _uiState.update { state ->
                if (state.activeTabId == tabId) state.copy(sniffedItems = backfilled) else state
            }
        }
        val runtime = runtimeByTab[tabId] ?: TabRuntimeState()
        if (runtime.lastCommittedUrl == cleanUrl && runtime.lastCommittedTitle == cleanTitle) {
            return
        }
        runtimeByTab[tabId] = runtime.copy(
            lastCommittedUrl = cleanUrl,
            lastCommittedTitle = cleanTitle,
        )
        viewModelScope.launch {
            runCatching {
                browserHistoryRepository.recordVisit(cleanUrl, cleanTitle)
            }
        }
    }

    fun onProgressChanged(tabId: String, progress: Int) {
        val clamped = progress.coerceIn(0, 100)
        val loading = clamped < 100
        updateRuntime(tabId) { it.copy(progress = clamped, isLoading = loading) }
        _uiState.update { state ->
            if (state.activeTabId == tabId) {
                state.copy(progress = clamped, isLoading = loading)
            } else {
                state
            }
        }
    }

    fun onTitleChanged(tabId: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val pageUrl = _uiState.value.tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
        val backfilled = recordRealPageTitle(tabId, pageUrl, clean)
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(title = clean) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    currentTitle = clean,
                    sniffedItems = backfilled ?: state.sniffedItems,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    /**
     * Thread-safe ingestion entry point called from WebView's background `shouldInterceptRequest`
     * thread as well as WebMessageListener callbacks.
     */
    fun onRawMediaCandidate(tabId: String, resource: RawNetworkResource) {
        val probeTarget: SniffedMediaItem?
        val snapshot: List<SniffedMediaItem>
        synchronized(snifferLock) {
            val accumulator = snifferAccumulators[tabId] ?: return
            if (!accumulator.ingest(resource)) return
            snapshot = applyDisplayOverridesLocked(tabId, accumulator.snapshot())
            probeTarget = snapshot.firstOrNull { item ->
                item.url == resource.url.trim() && shouldProactivelyProbeLocked(tabId, item)
            }
            if (probeTarget != null) {
                probedUrlsByTab.getOrPut(tabId) { LinkedHashSet() }.add(probeTarget.url)
            }
        }
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(sniffedCount = snapshot.size) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(tabs = updatedTabs, sniffedItems = snapshot)
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
        if (probeTarget != null) {
            launchMetadataProbe(tabId, probeTarget)
        }
    }

    fun downloadSniffedItem(item: SniffedMediaItem) {
        val activeTabId = _uiState.value.activeTabId
        when (item.kind) {
            SniffedMediaKind.HLS_PLAYLIST -> startHlsDownload(activeTabId, item)
            SniffedMediaKind.DIRECT_VIDEO -> {
                viewModelScope.launch {
                    val event = try {
                        enqueueDirectItem(item)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        BrowserUiEvent.DownloadFailed(e.message)
                    }
                    _events.emit(event)
                }
            }
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> {
                viewModelScope.launch { _events.emit(BrowserUiEvent.DownloadFailed()) }
            }
        }
    }

    fun selectHlsVariant(resolved: HlsResolvedVariant) {
        val ready = _uiState.value.hlsPicker as? BrowserHlsPickerState.Ready ?: return
        _uiState.update { it.copy(hlsPicker = null) }
        val item = ready.item
        viewModelScope.launch {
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
            _events.emit(event)
        }
    }

    fun dismissHlsPicker() {
        hlsPickerProbeJob?.cancel()
        hlsPickerProbeJob = null
        _uiState.update { state ->
            if (state.hlsPicker != null) state.copy(hlsPicker = null) else state
        }
    }

    private fun startHlsDownload(tabId: String?, item: SniffedMediaItem) {
        val cached = if (tabId != null) {
            synchronized(snifferLock) { cachedHlsProbesByTab[tabId]?.get(item.url) }
        } else {
            null
        }
        if (cached != null) {
            viewModelScope.launch {
                handleHlsProbeResultForDownload(item, cached)
            }
            return
        }
        hlsPickerProbeJob?.cancel()
        _uiState.update { it.copy(hlsPicker = BrowserHlsPickerState.Probing(item)) }
        hlsPickerProbeJob = viewModelScope.launch {
            try {
                val probe = downloadRepository.probeHlsUrl(item.url, item.headers)
                if (tabId != null) {
                    applyHlsProbeResultToTab(tabId, item.url, probe)
                }
                handleHlsProbeResultForDownload(item, probe)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _uiState.update { it.copy(hlsPicker = null) }
                _events.emit(BrowserUiEvent.DownloadFailed(e.message))
            }
        }
    }

    private suspend fun handleHlsProbeResultForDownload(
        item: SniffedMediaItem,
        probe: HlsProbeResult,
    ) {
        when (probe) {
            is HlsProbeResult.ReadySingle -> {
                _uiState.update { it.copy(hlsPicker = null) }
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = probe.targetUrl,
                    displayName = item.title,
                    estimatedBytes = probe.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                _events.emit(BrowserUiEvent.DownloadQueued)
            }
            is HlsProbeResult.ReadyMaster -> {
                when {
                    probe.variants.isEmpty() -> {
                        _uiState.update { it.copy(hlsPicker = null) }
                        _events.emit(BrowserUiEvent.DownloadFailed())
                    }
                    probe.variants.size == 1 -> {
                        val only = probe.variants.first()
                        _uiState.update { it.copy(hlsPicker = null) }
                        downloadRepository.enqueueHlsUrl(
                            url = item.url,
                            variantUrl = only.variant.url,
                            displayName = item.title,
                            estimatedBytes = only.estimatedBytes ?: item.contentLengthBytes,
                            headers = item.headers,
                        )
                        _events.emit(BrowserUiEvent.DownloadQueued)
                    }
                    else -> {
                        _uiState.update {
                            it.copy(hlsPicker = BrowserHlsPickerState.Ready(item, probe.variants))
                        }
                    }
                }
            }
            HlsProbeResult.LiveNotSupported -> {
                _uiState.update { it.copy(hlsPicker = null) }
                _events.emit(BrowserUiEvent.DownloadLiveNotSupported)
            }
            is HlsProbeResult.UnsupportedEncryption -> {
                _uiState.update { it.copy(hlsPicker = null) }
                _events.emit(BrowserUiEvent.DownloadEncryptionUnsupported(probe.method))
            }
            is HlsProbeResult.Failed -> {
                _uiState.update { it.copy(hlsPicker = null) }
                _events.emit(BrowserUiEvent.DownloadFailed(probe.reason))
            }
        }
    }

    private fun shouldProactivelyProbeLocked(tabId: String, item: SniffedMediaItem): Boolean {
        val probed = probedUrlsByTab[tabId]
        if (probed != null && item.url in probed) return false
        return when (item.kind) {
            SniffedMediaKind.HLS_PLAYLIST -> true
            SniffedMediaKind.DIRECT_VIDEO -> item.contentLengthBytes <= 0L || item.mimeType.isNullOrBlank()
            SniffedMediaKind.DASH_MANIFEST,
            SniffedMediaKind.HLS_SEGMENT,
            -> false
        }
    }

    private fun launchMetadataProbe(tabId: String, item: SniffedMediaItem) {
        val job = viewModelScope.launch {
            try {
                when (item.kind) {
                    SniffedMediaKind.HLS_PLAYLIST -> {
                        val probe = downloadRepository.probeHlsUrl(item.url, item.headers)
                        applyHlsProbeResultToTab(tabId, item.url, probe)
                    }
                    SniffedMediaKind.DIRECT_VIDEO -> {
                        val meta = streamUrlProber.probeMetadata(item.url, item.headers) ?: return@launch
                        applyDirectMetadataToTab(tabId, item.url, meta.contentType, meta.contentLengthBytes)
                    }
                    SniffedMediaKind.DASH_MANIFEST,
                    SniffedMediaKind.HLS_SEGMENT,
                    -> Unit
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Proactive metadata enrichment is best-effort.
            }
        }
        synchronized(snifferLock) {
            probeJobsByTab.getOrPut(tabId) { mutableListOf() }.add(job)
        }
    }

    private fun applyHlsProbeResultToTab(tabId: String, url: String, probe: HlsProbeResult) {
        val snapshot: List<SniffedMediaItem>
        val variantCounts: Map<String, Int>
        synchronized(snifferLock) {
            if (!snifferAccumulators.containsKey(tabId)) return
            if (probe is HlsProbeResult.ReadySingle || probe is HlsProbeResult.ReadyMaster) {
                cachedHlsProbesByTab.getOrPut(tabId) { LinkedHashMap() }[url] = probe
            }
            val enrichment = when (probe) {
                is HlsProbeResult.ReadySingle -> SniffedEnrichment(
                    contentLengthBytes = probe.estimatedBytes ?: -1L,
                    durationMs = if (probe.durationSec > 0.0) (probe.durationSec * MILLIS_PER_SECOND).toLong() else -1L,
                )
                is HlsProbeResult.ReadyMaster -> {
                    val best = probe.variants.firstOrNull()
                    if (probe.variants.size > 1) {
                        hlsVariantCountsByTab.getOrPut(tabId) { LinkedHashMap() }[url] = probe.variants.size
                    }
                    SniffedEnrichment(
                        contentLengthBytes = best?.estimatedBytes ?: -1L,
                        durationMs = if ((best?.durationSec ?: 0.0) > 0.0) {
                            ((best?.durationSec ?: 0.0) * MILLIS_PER_SECOND).toLong()
                        } else {
                            -1L
                        },
                        resolutionLabel = best?.variant?.let { v ->
                            val w = v.width
                            val h = v.height
                            if (w != null && h != null && w > 0 && h > 0) {
                                "${w}x$h"
                            } else {
                                v.resolutionLabel
                            }
                        },
                    )
                }
                HlsProbeResult.LiveNotSupported,
                is HlsProbeResult.UnsupportedEncryption,
                is HlsProbeResult.Failed,
                -> return
            }
            enrichedMetaByTab.getOrPut(tabId) { LinkedHashMap() }[url] = enrichment
            snapshot = applyDisplayOverridesLocked(tabId, snifferAccumulators[tabId]?.snapshot().orEmpty())
            variantCounts = hlsVariantCountsByTab[tabId]?.toMap().orEmpty()
        }
        _uiState.update { state ->
            if (state.activeTabId == tabId) {
                state.copy(sniffedItems = snapshot, hlsVariantCounts = variantCounts)
            } else {
                state
            }
        }
    }

    private fun applyDirectMetadataToTab(
        tabId: String,
        url: String,
        contentType: String?,
        contentLengthBytes: Long,
    ) {
        val snapshot: List<SniffedMediaItem>
        synchronized(snifferLock) {
            if (!snifferAccumulators.containsKey(tabId)) return
            val map = enrichedMetaByTab.getOrPut(tabId) { LinkedHashMap() }
            val existing = map[url]
            map[url] = SniffedEnrichment(
                contentLengthBytes = maxKnownBytes(existing?.contentLengthBytes ?: -1L, contentLengthBytes),
                durationMs = existing?.durationMs ?: -1L,
                resolutionLabel = existing?.resolutionLabel,
                mimeType = contentType ?: existing?.mimeType,
            )
            snapshot = applyDisplayOverridesLocked(tabId, snifferAccumulators[tabId]?.snapshot().orEmpty())
        }
        _uiState.update { state ->
            if (state.activeTabId == tabId) state.copy(sniffedItems = snapshot) else state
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

    private fun resetTabSnifferLocked(tabId: String) {
        cancelAndClearTabProbesLocked(tabId)
        snifferAccumulators[tabId]?.clear()
        probedUrlsByTab.remove(tabId)
        enrichedMetaByTab.remove(tabId)
        cachedHlsProbesByTab.remove(tabId)
        hlsVariantCountsByTab.remove(tabId)
    }

    private fun cancelAndClearTabProbesLocked(tabId: String) {
        probeJobsByTab.remove(tabId)?.forEach { it.cancel() }
    }

    private fun readVariantCounts(tabId: String): Map<String, Int> =
        synchronized(snifferLock) {
            hlsVariantCountsByTab[tabId]?.toMap().orEmpty()
        }

    private fun readSniffedSnapshot(tabId: String): List<SniffedMediaItem> =
        synchronized(snifferLock) {
            val items = snifferAccumulators[tabId]?.snapshot().orEmpty()
            applyDisplayOverridesLocked(tabId, items)
        }

    private fun recordRealPageTitle(tabId: String, pageUrl: String, rawTitle: String): List<SniffedMediaItem>? {
        val cleanUrl = pageUrl.trim()
        val pageKey = normalizePageKey(cleanUrl)
        val cleanTitle = rawTitle.trim()
        if (pageKey.isEmpty() || !isRealPageTitle(cleanUrl, cleanTitle)) return null
        return synchronized(snifferLock) {
            val titles = pageTitlesByTab.getOrPut(tabId) { LinkedHashMap() }
            if (titles[pageKey] == cleanTitle) return null
            titles[pageKey] = cleanTitle
            val items = snifferAccumulators[tabId]?.snapshot().orEmpty()
            if (items.isEmpty()) return null
            applyDisplayOverridesLocked(tabId, items)
        }
    }

    private fun applyDisplayOverridesLocked(
        tabId: String,
        items: List<SniffedMediaItem>,
    ): List<SniffedMediaItem> {
        if (items.isEmpty()) return items
        val titles = pageTitlesByTab[tabId]
        val enrichments = enrichedMetaByTab[tabId]
        if (titles.isNullOrEmpty() && enrichments.isNullOrEmpty()) return items
        return items.map { item ->
            val candidateTitle = titles?.get(normalizePageKey(item.sourcePageUrl))
            val resolvedTitle = if (candidateTitle != null && isFallbackTitle(item)) candidateTitle else item.title
            val enrichment = enrichments?.get(item.url)
            if (enrichment == null) {
                if (resolvedTitle != item.title) item.copy(title = resolvedTitle) else item
            } else {
                item.copy(
                    title = resolvedTitle,
                    mimeType = item.mimeType ?: enrichment.mimeType,
                    contentLengthBytes = maxKnownBytes(item.contentLengthBytes, enrichment.contentLengthBytes),
                    durationMs = if (item.durationMs > 0L) item.durationMs else enrichment.durationMs,
                    resolutionLabel = item.resolutionLabel?.takeIf { it.isNotBlank() } ?: enrichment.resolutionLabel,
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
        if (pageUrl.isEmpty() || title.isEmpty() || isHttpUrl(title)) return false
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

    private fun updateRuntime(tabId: String, transform: (TabRuntimeState) -> TabRuntimeState) {
        val current = runtimeByTab[tabId] ?: TabRuntimeState()
        runtimeByTab[tabId] = transform(current)
    }

    private fun updateTab(tabId: String, transform: (BrowserTabSummary) -> BrowserTabSummary) {
        _uiState.update { state ->
            val updated = state.tabs.map { if (it.id == tabId) transform(it) else it }
            val active = updated.firstOrNull { it.id == state.activeTabId }
            state.copy(
                tabs = updated,
                addressBarText = if (state.activeTabId == tabId && !isAddressBarFocused) {
                    active?.url.orEmpty()
                } else {
                    state.addressBarText
                },
                currentUrl = if (state.activeTabId == tabId) {
                    active?.url.orEmpty()
                } else {
                    state.currentUrl
                },
                sniffedItems = if (state.activeTabId == tabId) {
                    readSniffedSnapshot(tabId)
                } else {
                    state.sniffedItems
                },
            )
        }
    }
}
