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
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
private const val MAX_CONCURRENT_PROBES = 3

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val browserHistoryRepository: BrowserHistoryRepository,
    private val downloadRepository: DownloadRepository,
    private val streamUrlProber: StreamUrlProber,
) : ViewModel() {

    private val snifferState = BrowserSnifferState()
    private val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES)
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
        snifferState.ensureTab(tabId)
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
        dismissHlsPicker()
        val update = snifferState.readSnapshot(tabId)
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
                sniffedItems = update.snapshot,
                hlsVariantCounts = update.variantCounts,
                hlsPicker = null,
            )
        }
    }

    fun closeTab(tabId: String) {
        snifferState.removeTab(tabId)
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
        val update = snifferState.readSnapshot(nextActiveId)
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
                sniffedItems = update.snapshot,
                hlsVariantCounts = update.variantCounts,
                hlsPicker = if (state.activeTabId == tabId) null else state.hlsPicker,
            )
        }
    }

    fun closeAllTabs() {
        dismissHlsPicker()
        snifferState.clearAll()
        runtimeByTab.clear()
        _uiState.update { BrowserUiState() }
        createTab(null)
    }

    fun clearSniffedItems(tabId: String) {
        dismissHlsPicker()
        snifferState.resetTab(tabId, clearTitles = false)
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
        snifferState.resetTab(tabId, clearTitles = true)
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
        snifferState.resetTab(tabId, clearTitles = true)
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
        if (isBlankUrl(url)) return
        val currentRuntime = runtimeByTab[tabId]
        val changedPage = currentRuntime != null &&
            currentRuntime.lastCommittedUrl.isNotEmpty() &&
            normalizePageKey(currentRuntime.lastCommittedUrl) != normalizePageKey(url)
        if (changedPage) {
            if (_uiState.value.activeTabId == tabId) {
                dismissHlsPicker()
            }
            snifferState.resetTab(tabId, clearTitles = true)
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
        if (isBlankUrl(url)) return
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
        if (isBlankUrl(url)) return
        val safeTitle = title.takeUnless(::isBlankUrl).orEmpty()
        updateRuntime(tabId) { it.copy(isLoading = false, progress = 100) }
        val backfilled = snifferState.recordRealPageTitle(tabId, url, safeTitle)
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id != tabId) return@map tab
                tab.copy(
                    url = url.ifBlank { tab.url },
                    title = safeTitle.ifBlank { tab.title },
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
                    currentTitle = safeTitle.ifBlank { state.currentTitle },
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
        val backfilled = snifferState.recordRealPageTitle(tabId, cleanUrl, cleanTitle)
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
        if (clean.isEmpty() || isBlankUrl(clean)) return
        val pageUrl = _uiState.value.tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
        val backfilled = snifferState.recordRealPageTitle(tabId, pageUrl, clean)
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
        val (update, probeTarget) = snifferState.ingestCandidate(tabId, resource) ?: return
        applySnifferUpdate(tabId, update)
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
        val cached = tabId?.let { snifferState.readCachedHlsProbe(it, item.url) }
        if (cached != null) {
            hlsPickerProbeJob?.cancel()
            hlsPickerProbeJob = viewModelScope.launch {
                handleHlsProbeResultForDownload(item, cached)
            }
            return
        }
        val expectedToken = tabId?.let(snifferState::captureTabToken)
        hlsPickerProbeJob?.cancel()
        _uiState.update { it.copy(hlsPicker = BrowserHlsPickerState.Probing(item)) }
        hlsPickerProbeJob = viewModelScope.launch {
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
                    if (update != null) applySnifferUpdate(tabId, update)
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

    private fun launchMetadataProbe(tabId: String, item: SniffedMediaItem) {
        val expectedToken = snifferState.captureTabToken(tabId)
        val job = viewModelScope.launch {
            try {
                probeSemaphore.withPermit {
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
                            if (update != null) applySnifferUpdate(tabId, update)
                        }
                        SniffedMediaKind.DIRECT_VIDEO -> {
                            val meta = streamUrlProber.probeMetadata(item.url, item.headers)
                            if (meta == null) {
                                snifferState.recordProbeFailure(tabId, item.url, item.headers, expectedToken)
                                return@withPermit
                            }
                            val update = snifferState.recordDirectMetadata(
                                tabId = tabId,
                                url = item.url,
                                contentType = meta.contentType,
                                contentLengthBytes = meta.contentLengthBytes,
                                expectedToken = expectedToken,
                            )
                            if (update != null) applySnifferUpdate(tabId, update)
                        }
                        SniffedMediaKind.DASH_MANIFEST,
                        SniffedMediaKind.HLS_SEGMENT,
                        -> Unit
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                snifferState.recordProbeFailure(tabId, item.url, item.headers, expectedToken)
            }
        }
        snifferState.registerProbeJob(tabId, job)
    }

    private fun applySnifferUpdate(tabId: String, update: SnifferUpdate) {
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(sniffedCount = update.snapshot.size) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    sniffedItems = update.snapshot,
                    hlsVariantCounts = update.variantCounts,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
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

    private fun updateRuntime(tabId: String, transform: (TabRuntimeState) -> TabRuntimeState) {
        val current = runtimeByTab[tabId] ?: TabRuntimeState()
        runtimeByTab[tabId] = transform(current)
    }

    private fun updateTab(tabId: String, transform: (BrowserTabSummary) -> BrowserTabSummary) {
        _uiState.update { state ->
            val updated = state.tabs.map { if (it.id == tabId) transform(it) else it }
            val active = updated.firstOrNull { it.id == state.activeTabId }
            val snapshot = if (state.activeTabId == tabId) {
                snifferState.readSnapshot(tabId).snapshot
            } else {
                state.sniffedItems
            }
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
                sniffedItems = snapshot,
            )
        }
    }
}
