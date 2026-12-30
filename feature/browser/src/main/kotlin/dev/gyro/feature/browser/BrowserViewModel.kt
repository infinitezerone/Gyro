package dev.gyro.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.BrowserBookmarkRepository
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.BrowserSessionStore
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.BrowserBookmark
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.BrowserSessionSnapshot
import dev.gyro.core.model.BrowserTabSnapshot
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.MediaSnifferAccumulator
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

private const val MAX_RECENT_VISITS = 8

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val browserHistoryRepository: BrowserHistoryRepository,
    private val browserBookmarkRepository: BrowserBookmarkRepository,
    private val browserSessionStore: BrowserSessionStore,
    private val settingsRepository: SettingsRepository,
    downloadRepository: DownloadRepository,
    streamUrlProber: StreamUrlProber,
) : ViewModel() {

    private val snifferState = BrowserSnifferState()
    private val runtimeByTab = LinkedHashMap<String, TabRuntimeState>()
    private val userAgentByTab = LinkedHashMap<String, TabUserAgentState>()
    private var sessionGeneration = 0L

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<BrowserUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowserUiEvent> = _events.asSharedFlow()

    private val downloadCoordinator = BrowserMediaDownloadCoordinator(
        scope = viewModelScope,
        snifferState = snifferState,
        downloadRepository = downloadRepository,
        streamUrlProber = streamUrlProber,
        onSnifferUpdated = ::applySnifferUpdate,
        onPickerStateChanged = { picker -> _uiState.update { it.copy(hlsPicker = picker) } },
        onEvent = { event -> _events.emit(event) },
    )

    val recentVisits: StateFlow<List<BrowserHistoryEntry>> =
        browserHistoryRepository.observeHistory()
            .map { entries -> entries.take(MAX_RECENT_VISITS) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val preferences: StateFlow<BrowserPreferencesState> =
        settingsRepository.settings
            .map { it.toBrowserPreferences() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = (settingsRepository.currentSettings ?: UserSettings()).toBrowserPreferences(),
            )

    val bookmarks: StateFlow<List<BrowserBookmark>> =
        browserBookmarkRepository.observeBookmarks()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isCurrentPageBookmarked: StateFlow<Boolean> =
        combine(
            bookmarks,
            _uiState.map { it.currentUrl }.distinctUntilChanged(),
        ) { list, currentUrl ->
            val key = normalizePageKey(currentUrl)
            key.isNotEmpty() && list.any { normalizePageKey(it.url) == key }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private var initialTabEnsured = false
    private var isRestoring = false
    private var isAddressBarFocused = false
    internal var retainedTabManager: BrowserTabManager? = null

    init {
        viewModelScope.launch {
            preferences
                .map { it.snifferBlockedHosts }
                .distinctUntilChanged()
                .collect { blocked ->
                    _uiState.update { state ->
                        val updatedTabs = state.tabs.map { tab ->
                            val filtered = filterBlocked(snifferState.readSnapshot(tab.id).snapshot, blocked)
                            tab.copy(sniffedCount = filtered.size)
                        }
                        projectTabState(base = state, tabs = updatedTabs, activeTabId = state.activeTabId)
                    }
                }
        }
    }

    override fun onCleared() {
        retainedTabManager?.disposeAll()
        retainedTabManager = null
        super.onCleared()
    }

    fun setAddressBarFocused(focused: Boolean) {
        isAddressBarFocused = focused
    }

    fun toggleBookmark(url: String, title: String) {
        val cleanUrl = url.trim()
        if (!isHttpUrl(cleanUrl)) return
        viewModelScope.launch {
            val added = runCatching {
                browserBookmarkRepository.toggleBookmark(cleanUrl, title.trim())
            }.getOrNull() ?: return@launch
            _events.emit(BrowserUiEvent.BookmarkToggled(added))
        }
    }

    fun deleteBookmark(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        viewModelScope.launch {
            runCatching { browserBookmarkRepository.deleteByUrl(cleanUrl) }
        }
    }

    fun setBottomAddressBar(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserBottomAddressBar(enabled) }
    }

    fun setImmersiveScrollHide(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserImmersiveScrollHide(enabled) }
    }

    fun setSearchEngine(engine: BrowserSearchEngine) {
        viewModelScope.launch { settingsRepository.setBrowserSearchEngine(engine.key) }
    }

    fun setDesktopModeByDefault(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserDesktopModeByDefault(enabled) }
    }

    fun setRestoreSession(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBrowserRestoreSession(enabled)
            if (enabled) {
                if (_uiState.value.tabs.isNotEmpty()) {
                    persistSession()
                }
            } else {
                clearSessionAsync()
            }
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserAdBlockEnabled(enabled) }
    }

    fun setBlockThirdPartyCookies(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserBlockThirdPartyCookies(enabled) }
    }

    fun setBlockMixedContent(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserBlockMixedContent(enabled) }
    }

    fun setAutoDarkening(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserAutoDarkening(enabled) }
    }

    fun setInterceptDirectMedia(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBrowserInterceptDirectMedia(enabled) }
    }

    fun blockSnifferHost(host: String) {
        val clean = host.trim().lowercase(java.util.Locale.ROOT).removePrefix("www.")
        if (clean.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.blockSnifferHost(clean)
            _events.emit(BrowserUiEvent.HostBlocked(clean))
        }
    }

    fun unblockSnifferHost(host: String) {
        viewModelScope.launch { settingsRepository.unblockSnifferHost(host) }
    }

    fun clearBlockedSnifferHosts() {
        viewModelScope.launch { settingsRepository.clearBlockedSnifferHosts() }
    }

    fun ensureInitialTab(initialUrl: String?) {
        if (initialTabEnsured && (_uiState.value.tabs.isNotEmpty() || isRestoring)) return
        initialTabEnsured = true
        isRestoring = true
        viewModelScope.launch {
            var shouldPersistAfterRestore = false
            try {
                val settings = runCatching { settingsRepository.settings.first() }.getOrNull()
                    ?: settingsRepository.currentSettings
                    ?: UserSettings()
                val searchEngine = BrowserSearchEngine.fromKey(settings.browserSearchEngine)
                if (settings.browserRestoreSession) {
                    val saved = runCatching { browserSessionStore.loadSession() }.getOrNull()
                    val savedTabs = saved?.tabs.orEmpty().take(BrowserTabManager.MAX_TABS)
                    if (savedTabs.isNotEmpty()) {
                        shouldPersistAfterRestore = restoreSessionTabs(
                            savedTabs = savedTabs,
                            savedActiveId = saved?.activeTabId,
                            initialUrl = initialUrl,
                            searchEngine = searchEngine,
                        )
                    } else {
                        val normalized = initialUrl?.let { normalizeBrowserInput(it, searchEngine) }.orEmpty()
                        createTabInternal(normalized.takeIf { it.isNotEmpty() }, persist = false)
                    }
                } else {
                    runCatching { browserSessionStore.clearSession() }
                    val normalized = initialUrl?.let { normalizeBrowserInput(it, searchEngine) }.orEmpty()
                    createTabInternal(normalized.takeIf { it.isNotEmpty() }, persist = false)
                }
            } finally {
                isRestoring = false
            }
            if (shouldPersistAfterRestore) {
                persistSession()
            }
        }
    }

    fun createTab(initialUrl: String? = null): String? =
        createTabInternal(initialUrl, persist = true)

    private fun createTabInternal(initialUrl: String?, persist: Boolean): String? {
        if (_uiState.value.tabs.size >= BrowserTabManager.MAX_TABS) return null
        val tabId = UUID.randomUUID().toString()
        val prefs = preferences.value
        val startUrl = initialUrl?.let { normalizeBrowserInput(it, prefs.searchEngine) }.orEmpty()
        val defaultPreset = if (prefs.desktopModeByDefault) {
            BrowserUserAgentPreset.DESKTOP_CHROME
        } else {
            BrowserUserAgentPreset.DEFAULT
        }
        val summary = BrowserTabSummary(
            id = tabId,
            url = startUrl,
            title = "",
            isDesktopMode = defaultPreset != BrowserUserAgentPreset.DEFAULT,
        )
        snifferState.ensureTab(tabId)
        runtimeByTab[tabId] = TabRuntimeState(isLoading = startUrl.isNotEmpty())
        userAgentByTab[tabId] = TabUserAgentState(preset = defaultPreset)
        _uiState.update { state ->
            projectTabState(
                base = state.copy(hlsPicker = null),
                tabs = state.tabs + summary,
                activeTabId = tabId,
                forceAddressSync = true,
            )
        }
        if (persist) persistSession()
        return tabId
    }

    private fun restoreSessionTabs(
        savedTabs: List<BrowserTabSnapshot>,
        savedActiveId: String?,
        initialUrl: String?,
        searchEngine: BrowserSearchEngine,
    ): Boolean {
        val summaries = savedTabs.map { snap ->
            val preset = BrowserUserAgentPreset.entries.firstOrNull { it.name == snap.userAgentPreset }
                ?: if (snap.isDesktopMode) BrowserUserAgentPreset.DESKTOP_CHROME else BrowserUserAgentPreset.DEFAULT
            snifferState.ensureTab(snap.id)
            runtimeByTab[snap.id] = TabRuntimeState(isLoading = snap.url.isNotEmpty())
            userAgentByTab[snap.id] = TabUserAgentState(preset = preset, customUserAgent = snap.customUserAgent)
            BrowserTabSummary(
                id = snap.id,
                url = snap.url,
                title = snap.title,
                isDesktopMode = preset != BrowserUserAgentPreset.DEFAULT,
            )
        }
        val activeId = savedActiveId?.takeIf { id -> summaries.any { it.id == id } } ?: summaries.first().id
        _uiState.update {
            projectTabState(
                base = BrowserUiState(),
                tabs = summaries,
                activeTabId = activeId,
                forceAddressSync = true,
            )
        }
        val normalizedInitial = initialUrl?.let { normalizeBrowserInput(it, searchEngine) }.orEmpty()
        if (normalizedInitial.isNotEmpty()) {
            val targetKey = normalizePageKey(normalizedInitial)
            val existingMatch = summaries.firstOrNull {
                it.url.isNotBlank() && normalizePageKey(it.url) == targetKey
            }
            if (existingMatch != null) {
                if (existingMatch.id != activeId) {
                    _uiState.update { state ->
                        projectTabState(
                            base = state.copy(hlsPicker = null),
                            tabs = state.tabs,
                            activeTabId = existingMatch.id,
                            forceAddressSync = true,
                        )
                    }
                    return true
                }
                return false
            }
            val active = summaries.first { it.id == activeId }
            when {
                active.url.isBlank() -> onUrlSubmittedInternal(activeId, normalizedInitial, persist = false)
                summaries.size < BrowserTabManager.MAX_TABS -> createTabInternal(normalizedInitial, persist = false)
                else -> onUrlSubmittedInternal(activeId, normalizedInitial, persist = false)
            }
            return true
        }
        return false
    }

    fun selectTab(tabId: String) {
        downloadCoordinator.dismissHlsPicker()
        _uiState.update { state ->
            if (state.tabs.none { it.id == tabId }) return@update state
            projectTabState(
                base = state.copy(hlsPicker = null),
                tabs = state.tabs,
                activeTabId = tabId,
                forceAddressSync = true,
            )
        }
        persistSession()
    }

    fun closeTab(tabId: String) {
        snifferState.removeTab(tabId)
        runtimeByTab.remove(tabId)
        userAgentByTab.remove(tabId)
        val remaining = _uiState.value.tabs.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            downloadCoordinator.dismissHlsPicker()
            _uiState.update { BrowserUiState() }
            clearSessionAsync()
            createTabInternal(null, persist = false)
            return
        }
        val closingActive = _uiState.value.activeTabId == tabId
        val nextActiveId = if (closingActive) remaining.last().id else _uiState.value.activeTabId
        if (closingActive) {
            downloadCoordinator.dismissHlsPicker()
        }
        _uiState.update { state ->
            projectTabState(
                base = if (closingActive) state.copy(hlsPicker = null) else state,
                tabs = remaining,
                activeTabId = nextActiveId,
                forceAddressSync = closingActive,
            )
        }
        persistSession()
    }

    fun closeAllTabs() {
        downloadCoordinator.dismissHlsPicker()
        snifferState.clearAll()
        runtimeByTab.clear()
        userAgentByTab.clear()
        _uiState.update { BrowserUiState() }
        clearSessionAsync()
        createTabInternal(null, persist = false)
    }

    fun clearSessionForExit() {
        downloadCoordinator.dismissHlsPicker()
        retainedTabManager?.disposeAll()
        retainedTabManager = null
        snifferState.clearAll()
        runtimeByTab.clear()
        userAgentByTab.clear()
        initialTabEnsured = false
        isRestoring = false
        _uiState.update { BrowserUiState() }
        clearSessionAsync()
    }

    fun clearSniffedItems(tabId: String) {
        if (_uiState.value.activeTabId == tabId) {
            downloadCoordinator.dismissHlsPicker()
        }
        snifferState.resetTab(tabId, clearTitles = false)
        updateTabAndProject(tabId) { it.copy(sniffedCount = 0) }
    }

    fun onSpaRouteChanged(tabId: String, newUrl: String) {
        val cleanUrl = newUrl.trim()
        if (!isHttpUrl(cleanUrl) || isTabOnStartPage(tabId)) return
        if (_uiState.value.activeTabId == tabId) {
            downloadCoordinator.dismissHlsPicker()
        }
        snifferState.resetTab(tabId, clearTitles = false)
        updateTabAndProject(tabId) { it.copy(url = cleanUrl, sniffedCount = 0) }
        persistSession()
    }

    fun navigateHome(tabId: String) {
        if (_uiState.value.activeTabId == tabId) {
            downloadCoordinator.dismissHlsPicker()
        }
        snifferState.resetTab(tabId, clearTitles = true)
        runtimeByTab[tabId] = TabRuntimeState()
        updateTabAndProject(tabId) {
            it.copy(url = "", title = "", sniffedCount = 0, canGoBack = false, canGoForward = false)
        }
        persistSession()
    }

    fun updateAddressBarText(text: String) {
        _uiState.update { it.copy(addressBarText = text) }
    }

    fun onUrlSubmitted(tabId: String, normalizedUrl: String) {
        onUrlSubmittedInternal(tabId, normalizedUrl, persist = true)
    }

    private fun onUrlSubmittedInternal(tabId: String, normalizedUrl: String, persist: Boolean) {
        if (normalizedUrl.isEmpty()) return
        if (_uiState.value.activeTabId == tabId) {
            downloadCoordinator.dismissHlsPicker()
        }
        snifferState.resetTab(tabId, clearTitles = true)
        runtimeByTab[tabId] = TabRuntimeState(isLoading = true, progress = 0)
        updateTabAndProject(tabId) { it.copy(url = normalizedUrl, sniffedCount = 0) }
        if (persist) persistSession()
    }

    fun setUserAgentPreset(
        tabId: String,
        preset: BrowserUserAgentPreset,
        customUserAgent: String = "",
    ) {
        val cleanCustom = customUserAgent.trim()
        userAgentByTab[tabId] = TabUserAgentState(preset = preset, customUserAgent = cleanCustom)
        updateTabAndProject(tabId) { it.copy(isDesktopMode = preset != BrowserUserAgentPreset.DEFAULT) }
        persistSession()
    }

    fun toggleDesktopMode(tabId: String): Boolean {
        val current = userAgentByTab[tabId]?.preset ?: BrowserUserAgentPreset.DEFAULT
        val nextPreset = if (current == BrowserUserAgentPreset.DEFAULT) {
            BrowserUserAgentPreset.DESKTOP_CHROME
        } else {
            BrowserUserAgentPreset.DEFAULT
        }
        setUserAgentPreset(tabId, nextPreset)
        return nextPreset != BrowserUserAgentPreset.DEFAULT
    }

    fun updateFindQuery(tabId: String, query: String) {
        updateRuntime(tabId) {
            it.copy(
                findQuery = query,
                findActiveMatch = if (query.isEmpty()) 0 else it.findActiveMatch,
                findMatchCount = if (query.isEmpty()) 0 else it.findMatchCount,
            )
        }
        reprojectIfActive(tabId)
    }

    fun onFindResult(
        tabId: String,
        activeMatchOrdinal: Int,
        numberOfMatches: Int,
        @Suppress("UNUSED_PARAMETER") isDoneCounting: Boolean,
    ) {
        val safeCount = numberOfMatches.coerceAtLeast(0)
        val displayActive = if (safeCount > 0) (activeMatchOrdinal + 1).coerceIn(1, safeCount) else 0
        updateRuntime(tabId) { it.copy(findActiveMatch = displayActive, findMatchCount = safeCount) }
        reprojectIfActive(tabId)
    }

    fun clearFindState(tabId: String) {
        updateFindQuery(tabId, "")
    }

    fun onBlobVideoDetected(tabId: String) {
        if (snifferState.markBlobVideoDetected(tabId)) {
            reprojectIfActive(tabId)
        }
    }

    fun onPageStarted(tabId: String, url: String) {
        if (isBlankUrl(url) || isTabOnStartPage(tabId)) return
        val currentRuntime = runtimeByTab[tabId]
        val changedPage = currentRuntime != null &&
            currentRuntime.lastCommittedUrl.isNotEmpty() &&
            normalizePageKey(currentRuntime.lastCommittedUrl) != normalizePageKey(url)
        if (changedPage) {
            if (_uiState.value.activeTabId == tabId) {
                downloadCoordinator.dismissHlsPicker()
            }
            snifferState.resetTab(tabId, clearTitles = true)
        }
        updateRuntime(tabId) {
            it.copy(
                isLoading = true,
                progress = 10,
                errorMessage = null,
                findQuery = if (changedPage) "" else it.findQuery,
                findActiveMatch = if (changedPage) 0 else it.findActiveMatch,
                findMatchCount = if (changedPage) 0 else it.findMatchCount,
            )
        }
        updateTabAndProject(tabId) { tab ->
            tab.copy(
                url = url.ifBlank { tab.url },
                sniffedCount = if (changedPage) 0 else tab.sniffedCount,
            )
        }
    }

    fun onPageError(tabId: String, url: String, description: String) {
        if (isBlankUrl(url) || isTabOnStartPage(tabId)) return
        val message = description.trim()
        updateRuntime(tabId) { it.copy(isLoading = false, progress = 100, errorMessage = message) }
        updateTabAndProject(tabId) { tab -> tab.copy(url = url.ifBlank { tab.url }) }
    }

    fun onRenderProcessGone(tabId: String, url: String, description: String) {
        if (isBlankUrl(url) && isTabOnStartPage(tabId)) return
        updateRuntime(tabId) {
            it.copy(isLoading = false, progress = 100, errorMessage = description.trim())
        }
        updateTabAndProject(tabId) { tab ->
            tab.copy(url = url.ifBlank { tab.url }, canGoBack = false, canGoForward = false)
        }
    }

    fun onDirectDownload(tabId: String, resource: RawNetworkResource) {
        onRawMediaCandidate(tabId, resource)
        viewModelScope.launch {
            _events.emit(BrowserUiEvent.DirectDownloadCaptured)
        }
    }

    fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        if (isBlankUrl(url) || isTabOnStartPage(tabId)) return
        val safeTitle = title.takeUnless(::isBlankUrl).orEmpty()
        updateRuntime(tabId) { it.copy(isLoading = false, progress = 100) }
        snifferState.recordRealPageTitle(tabId, url, safeTitle)
        updateTabAndProject(tabId) { tab ->
            tab.copy(
                url = url.ifBlank { tab.url },
                title = safeTitle.ifBlank { tab.title },
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
        }
        persistSession()
    }

    fun onHistoryUpdated(
        tabId: String,
        url: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        if (isBlankUrl(url) || isTabOnStartPage(tabId)) return
        updateTabAndProject(tabId) { tab ->
            tab.copy(
                url = url.ifBlank { tab.url },
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
        }
    }

    fun onPageCommitted(tabId: String, url: String, title: String) {
        val cleanUrl = url.trim()
        if (!isHttpUrl(cleanUrl)) return
        val cleanTitle = title.trim()
        if (snifferState.recordRealPageTitle(tabId, cleanUrl, cleanTitle) != null) {
            reprojectIfActive(tabId)
        }
        val runtime = runtimeByTab[tabId] ?: TabRuntimeState()
        if (runtime.lastCommittedUrl == cleanUrl && runtime.lastCommittedTitle == cleanTitle) {
            return
        }
        runtimeByTab[tabId] = runtime.copy(
            lastCommittedUrl = cleanUrl,
            lastCommittedTitle = cleanTitle,
        )
        persistSession()
        viewModelScope.launch {
            runCatching { browserHistoryRepository.recordVisit(cleanUrl, cleanTitle) }
        }
    }

    fun onProgressChanged(tabId: String, progress: Int) {
        val clamped = progress.coerceIn(0, 100)
        updateRuntime(tabId) { it.copy(progress = clamped, isLoading = clamped < 100) }
        reprojectIfActive(tabId)
    }

    fun onTitleChanged(tabId: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty() || isBlankUrl(clean)) return
        val pageUrl = _uiState.value.tabs.firstOrNull { it.id == tabId }?.url.orEmpty()
        snifferState.recordRealPageTitle(tabId, pageUrl, clean)
        updateTabAndProject(tabId) { tab -> tab.copy(title = clean) }
    }

    /**
     * Thread-safe ingestion entry point called from WebView's background `shouldInterceptRequest`
     * thread as well as WebMessageListener callbacks.
     */
    fun onRawMediaCandidate(tabId: String, resource: RawNetworkResource) {
        val (update, probeTarget) = snifferState.ingestCandidate(tabId, resource) ?: return
        applySnifferUpdate(tabId, update)
        if (probeTarget != null) {
            downloadCoordinator.launchMetadataProbe(tabId, probeTarget)
        }
    }

    fun onPagePosterDetected(tabId: String, pageUrl: String, posterUrl: String) {
        val update = snifferState.recordPagePoster(tabId, pageUrl, posterUrl) ?: return
        applySnifferUpdate(tabId, update)
    }

    fun downloadSniffedItem(item: SniffedMediaItem) {
        downloadCoordinator.downloadItem(_uiState.value.activeTabId, item)
    }

    fun downloadSniffedItems(items: List<SniffedMediaItem>) {
        downloadCoordinator.downloadItems(_uiState.value.activeTabId, items)
    }

    fun selectHlsVariant(resolved: HlsResolvedVariant) {
        downloadCoordinator.selectHlsVariant(resolved)
    }

    fun dismissHlsPicker() {
        downloadCoordinator.dismissHlsPicker()
    }

    private fun applySnifferUpdate(tabId: String, update: SnifferUpdate) {
        val filtered = filterBlocked(update.snapshot, preferences.value.snifferBlockedHosts)
        _uiState.update { state ->
            val updatedTabs = state.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(sniffedCount = filtered.size) else tab
            }
            if (state.activeTabId == tabId) {
                state.copy(
                    tabs = updatedTabs,
                    sniffedItems = filtered,
                    hlsVariantCounts = update.variantCounts,
                )
            } else {
                state.copy(tabs = updatedTabs)
            }
        }
    }

    private fun filterBlocked(
        items: List<SniffedMediaItem>,
        blockedHosts: Set<String> = preferences.value.snifferBlockedHosts,
    ): List<SniffedMediaItem> {
        if (blockedHosts.isEmpty()) return items
        return items.filterNot { MediaSnifferAccumulator.matchesBlockedHost(it.url, blockedHosts) }
    }

    private fun clearSessionAsync() {
        val gen = ++sessionGeneration
        viewModelScope.launch {
            if (gen == sessionGeneration) {
                runCatching { browserSessionStore.clearSession() }
            }
        }
    }

    private fun persistSession() {
        if (isRestoring || !preferences.value.restoreSession) return
        val gen = ++sessionGeneration
        val state = _uiState.value
        val snapshot = BrowserSessionSnapshot(
            tabs = state.tabs.map { tab ->
                val ua = userAgentByTab[tab.id] ?: TabUserAgentState()
                BrowserTabSnapshot(
                    id = tab.id,
                    url = tab.url,
                    title = tab.title,
                    isDesktopMode = tab.isDesktopMode,
                    userAgentPreset = ua.preset.name,
                    customUserAgent = ua.customUserAgent,
                )
            },
            activeTabId = state.activeTabId,
        )
        viewModelScope.launch {
            if (gen == sessionGeneration) {
                runCatching { browserSessionStore.saveSession(snapshot) }
            }
        }
    }

    private fun updateRuntime(tabId: String, transform: (TabRuntimeState) -> TabRuntimeState) {
        runtimeByTab[tabId] = transform(runtimeByTab[tabId] ?: TabRuntimeState())
    }

    private fun reprojectIfActive(tabId: String) {
        _uiState.update { state ->
            if (state.activeTabId != tabId) return@update state
            projectTabState(base = state, tabs = state.tabs, activeTabId = tabId)
        }
    }

    private fun isTabOnStartPage(tabId: String): Boolean {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return true
        return tab.url.isBlank()
    }

    private fun updateTabAndProject(tabId: String, transform: (BrowserTabSummary) -> BrowserTabSummary) {
        _uiState.update { state ->
            val updated = state.tabs.map { if (it.id == tabId) transform(it) else it }
            projectTabState(base = state, tabs = updated, activeTabId = state.activeTabId)
        }
    }

    private fun projectTabState(
        base: BrowserUiState,
        tabs: List<BrowserTabSummary>,
        activeTabId: String?,
        forceAddressSync: Boolean = false,
    ): BrowserUiState {
        val active = activeTabId?.let { id -> tabs.firstOrNull { it.id == id } }
        if (active == null) {
            return base.copy(tabs = tabs, activeTabId = activeTabId)
        }
        val runtime = runtimeByTab[active.id] ?: TabRuntimeState()
        val uaState = userAgentByTab[active.id] ?: TabUserAgentState()
        val sniffer = snifferState.readSnapshot(active.id)
        val filteredItems = filterBlocked(sniffer.snapshot)
        return base.copy(
            tabs = tabs,
            activeTabId = active.id,
            addressBarText = if (forceAddressSync || !isAddressBarFocused) active.url else base.addressBarText,
            currentUrl = active.url,
            currentTitle = active.title,
            isLoading = runtime.isLoading,
            progress = runtime.progress,
            isDesktopMode = active.isDesktopMode,
            canGoBack = active.canGoBack,
            canGoForward = active.canGoForward,
            errorMessage = runtime.errorMessage,
            sniffedItems = filteredItems,
            hlsVariantCounts = sniffer.variantCounts,
            hasBlobVideo = snifferState.hasBlobVideo(active.id),
            userAgentPreset = uaState.preset,
            customUserAgent = uaState.customUserAgent,
            findQuery = runtime.findQuery,
            findActiveMatch = runtime.findActiveMatch,
            findMatchCount = runtime.findMatchCount,
        )
    }
}

private fun UserSettings.toBrowserPreferences(): BrowserPreferencesState =
    BrowserPreferencesState(
        bottomAddressBar = browserBottomAddressBar,
        immersiveScrollHide = browserImmersiveScrollHide,
        searchEngine = BrowserSearchEngine.fromKey(browserSearchEngine),
        desktopModeByDefault = browserDesktopModeByDefault,
        restoreSession = browserRestoreSession,
        adBlockEnabled = browserAdBlockEnabled,
        blockThirdPartyCookies = browserBlockThirdPartyCookies,
        blockMixedContent = browserBlockMixedContent,
        autoDarkening = browserAutoDarkening,
        interceptDirectMedia = browserInterceptDirectMedia,
        snifferBlockedHosts = browserSnifferBlockedHosts,
    )
