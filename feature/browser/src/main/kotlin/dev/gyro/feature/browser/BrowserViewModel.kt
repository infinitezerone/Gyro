package dev.gyro.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.model.StreamUrlParser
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

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val browserHistoryRepository: BrowserHistoryRepository,
    private val downloadRepository: DownloadRepository,
) : ViewModel() {

    private val snifferLock = Any()
    private val snifferAccumulators = LinkedHashMap<String, MediaSnifferAccumulator>()
    private val pageTitlesByTab = LinkedHashMap<String, MutableMap<String, String>>()
    private val runtimeByTab = LinkedHashMap<String, TabRuntimeState>()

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
            )
        }
        return tabId
    }

    fun selectTab(tabId: String) {
        val snapshot = readSniffedSnapshot(tabId)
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
            )
        }
    }

    fun closeTab(tabId: String) {
        synchronized(snifferLock) {
            snifferAccumulators.remove(tabId)
            pageTitlesByTab.remove(tabId)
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
            _uiState.update {
                it.copy(
                    tabs = emptyList(),
                    activeTabId = null,
                    errorMessage = null,
                    sniffedItems = emptyList(),
                )
            }
            createTab(null)
            return
        }
        val snapshot = readSniffedSnapshot(nextActiveId)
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
            )
        }
    }

    fun closeAllTabs() {
        synchronized(snifferLock) {
            snifferAccumulators.clear()
            pageTitlesByTab.clear()
        }
        runtimeByTab.clear()
        _uiState.update {
            BrowserUiState()
        }
        createTab(null)
    }

    fun clearSniffedItems(tabId: String) {
        synchronized(snifferLock) {
            snifferAccumulators[tabId]?.clear()
        }
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(sniffedCount = 0) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(tabs = updatedTabs, sniffedItems = emptyList())
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    fun navigateHome(tabId: String) {
        synchronized(snifferLock) {
            snifferAccumulators[tabId]?.clear()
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
        synchronized(snifferLock) {
            snifferAccumulators[tabId]?.clear()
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
                snifferAccumulators[tabId]?.clear()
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
        val snapshot = synchronized(snifferLock) {
            val accumulator = snifferAccumulators[tabId] ?: return
            if (!accumulator.ingest(resource)) return
            applyBackfilledTitlesLocked(tabId, accumulator.snapshot())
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
    }

    fun downloadSniffedItem(item: SniffedMediaItem) {
        viewModelScope.launch {
            val event = try {
                when (item.kind) {
                    SniffedMediaKind.HLS_PLAYLIST -> enqueueHlsItem(item)
                    SniffedMediaKind.DIRECT_VIDEO -> enqueueDirectItem(item)
                    SniffedMediaKind.DASH_MANIFEST,
                    SniffedMediaKind.HLS_SEGMENT,
                    -> BrowserUiEvent.DownloadFailed()
                }
            } catch (e: Exception) {
                BrowserUiEvent.DownloadFailed(e.message)
            }
            _events.emit(event)
        }
    }

    private suspend fun enqueueHlsItem(item: SniffedMediaItem): BrowserUiEvent =
        when (val probe = downloadRepository.probeHlsUrl(item.url, item.headers)) {
            is HlsProbeResult.ReadySingle -> {
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = probe.targetUrl,
                    displayName = item.title,
                    estimatedBytes = probe.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                BrowserUiEvent.DownloadQueued
            }
            is HlsProbeResult.ReadyMaster -> {
                val best = probe.variants.firstOrNull()
                downloadRepository.enqueueHlsUrl(
                    url = item.url,
                    variantUrl = best?.variant?.url,
                    displayName = item.title,
                    estimatedBytes = best?.estimatedBytes ?: item.contentLengthBytes,
                    headers = item.headers,
                )
                BrowserUiEvent.DownloadQueued
            }
            HlsProbeResult.LiveNotSupported -> BrowserUiEvent.DownloadLiveNotSupported
            is HlsProbeResult.UnsupportedEncryption ->
                BrowserUiEvent.DownloadEncryptionUnsupported(probe.method)
            is HlsProbeResult.Failed -> BrowserUiEvent.DownloadFailed(probe.reason)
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

    private fun readSniffedSnapshot(tabId: String): List<SniffedMediaItem> =
        synchronized(snifferLock) {
            val items = snifferAccumulators[tabId]?.snapshot().orEmpty()
            applyBackfilledTitlesLocked(tabId, items)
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
            applyBackfilledTitlesLocked(tabId, items)
        }
    }

    private fun applyBackfilledTitlesLocked(
        tabId: String,
        items: List<SniffedMediaItem>,
    ): List<SniffedMediaItem> {
        val titles = pageTitlesByTab[tabId] ?: return items
        if (items.isEmpty() || titles.isEmpty()) return items
        return items.map { item ->
            val candidateTitle = titles[normalizePageKey(item.sourcePageUrl)]
            if (candidateTitle != null && isFallbackTitle(item)) {
                item.copy(title = candidateTitle)
            } else {
                item
            }
        }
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
