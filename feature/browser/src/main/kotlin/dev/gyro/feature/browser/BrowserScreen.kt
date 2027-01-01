package dev.gyro.feature.browser

import android.content.Intent
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.platform.readPlainText
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.ui.component.media.HlsQualityPickerSheet
import dev.gyro.core.ui.component.media.HlsQualityProbingSheet
import dev.gyro.core.ui.component.media.StreamThumbnailCache
import kotlinx.coroutines.launch

private enum class BrowserActiveSheet {
    SNIFFER,
    TABS,
    MENU,
    USER_AGENT,
    SETTINGS,
    SEARCH_ENGINE,
    BLOCKED_HOSTS,
}

@Composable
fun BrowserRoute(
    initialUrl: String?,
    onBack: () -> Unit,
    onPlayMedia: (url: String, title: String, headers: Map<String, String>, posterUrl: String?) -> Unit,
    modifier: Modifier = Modifier,
    onOpenHistory: (() -> Unit)? = null,
    pendingUrl: String? = null,
    onConsumePendingUrl: () -> Unit = {},
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val recentVisits by viewModel.recentVisits.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val isCurrentPageBookmarked by viewModel.isCurrentPageBookmarked.collectAsStateWithLifecycle()

    var activeSheet by remember { mutableStateOf<BrowserActiveSheet?>(null) }
    var isOmniboxEditing by remember { mutableStateOf(false) }
    var isFindBarVisible by remember { mutableStateOf(false) }
    var isChromeHidden by remember { mutableStateOf(false) }
    var showClearSiteDataConfirm by remember { mutableStateOf(false) }
    var focusRequestToken by remember { mutableIntStateOf(0) }
    var clipboardText by remember { mutableStateOf<String?>(null) }
    var consumedClipboardText by remember { mutableStateOf<String?>(null) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }

    val tabManager = remember(viewModel) {
        viewModel.retainedTabPool ?: BrowserTabPool(
            context = context.applicationContext,
            initialAdBlockEnabled = preferences.adBlockEnabled,
            initialBlockThirdPartyCookies = preferences.blockThirdPartyCookies,
        ).also {
            viewModel.retainedTabPool = it
        }
    }
    var activeWebView by remember(tabManager) { mutableStateOf<WebView?>(null) }
    val tabCallbacks = remember(viewModel) {
        object : BrowserTabCallbacks {
            override fun onPageStarted(tabId: String, url: String) {
                if (tabId == uiState.activeTabId) {
                    isChromeHidden = false
                }
                viewModel.onPageStarted(tabId, url)
            }

            override fun onPageFinished(
                tabId: String,
                url: String,
                title: String,
                canGoBack: Boolean,
                canGoForward: Boolean,
            ) = viewModel.onPageFinished(tabId, url, title, canGoBack, canGoForward)

            override fun onPageCommitted(tabId: String, url: String, title: String) =
                viewModel.onPageCommitted(tabId, url, title)

            override fun onHistoryUpdated(
                tabId: String,
                url: String,
                canGoBack: Boolean,
                canGoForward: Boolean,
            ) = viewModel.onHistoryUpdated(tabId, url, canGoBack, canGoForward)

            override fun onProgressChanged(tabId: String, progress: Int) =
                viewModel.onProgressChanged(tabId, progress)

            override fun onTitleChanged(tabId: String, title: String) =
                viewModel.onTitleChanged(tabId, title)

            override fun onPageError(tabId: String, url: String, description: String) =
                viewModel.onPageError(tabId, url, description)

            override fun onSslError(tabId: String, url: String) =
                viewModel.onPageError(tabId, url, resources.getString(R.string.browser_error_ssl_certificate))

            override fun onRenderProcessGone(tabId: String, url: String, didCrash: Boolean) {
                if (tabId == viewModel.uiState.value.activeTabId) {
                    activeWebView = null
                }
                viewModel.onRenderProcessGone(
                    tabId = tabId,
                    url = url,
                    description = resources.getString(R.string.browser_error_render_crashed),
                )
            }

            override fun onDirectDownload(tabId: String, resource: RawNetworkResource) =
                viewModel.onDirectDownload(tabId, resource)

            override fun onOpenNewTabRequested(url: String) {
                val createdId = viewModel.createTab(url)
                if (createdId == null) {
                    val fallbackId = viewModel.uiState.value.activeTabId ?: return
                    val normalized = tabManager.loadUrl(
                        fallbackId,
                        url,
                        viewModel.preferences.value.searchEngine,
                    )
                    viewModel.onUrlSubmitted(fallbackId, normalized)
                }
            }

            override fun onMediaCandidate(tabId: String, resource: RawNetworkResource) =
                viewModel.onRawMediaCandidate(tabId, resource)

            override fun onPagePosterDetected(tabId: String, pageUrl: String, posterUrl: String) =
                viewModel.onPagePosterDetected(tabId, pageUrl, posterUrl)

            override fun onBlobVideoDetected(tabId: String) =
                viewModel.onBlobVideoDetected(tabId)

            override fun onSpaRouteChanged(tabId: String, newUrl: String) =
                viewModel.onSpaRouteChanged(tabId, newUrl)

            override fun onFindResult(
                tabId: String,
                activeMatchOrdinal: Int,
                numberOfMatches: Int,
                isDoneCounting: Boolean,
            ) = viewModel.onFindResult(tabId, activeMatchOrdinal, numberOfMatches, isDoneCounting)

            override fun onChromeHiddenChanged(tabId: String, hidden: Boolean) {
                if (tabId == uiState.activeTabId && preferences.immersiveScrollHide) {
                    isChromeHidden = hidden
                }
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                customFullscreenView = view
            }

            override fun onHideCustomView() {
                customFullscreenView = null
            }
        }
    }

    LaunchedEffect(initialUrl) {
        viewModel.ensureInitialTab(initialUrl)
    }

    LaunchedEffect(isOmniboxEditing) {
        if (isOmniboxEditing) {
            val candidate = extractClipboardUrl(runCatching { clipboard.readPlainText() }.getOrNull())
            clipboardText = candidate?.takeIf { it != consumedClipboardText }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                BrowserUiEvent.DownloadQueued -> snackbarHostState.showTransient(
                    message = resources.getString(R.string.browser_sniffer_queued_download),
                    kind = SnackbarKind.CONFIRM,
                )
                is BrowserUiEvent.BatchDownloadResult -> snackbarHostState.showTransient(
                    message = resources.getString(
                        R.string.browser_batch_download_result_fmt,
                        event.queued,
                        event.skipped,
                    ),
                    kind = if (event.queued > 0) SnackbarKind.CONFIRM else SnackbarKind.RESULT,
                )
                is BrowserUiEvent.BookmarkToggled -> snackbarHostState.showTransient(
                    message = resources.getString(
                        if (event.added) R.string.browser_bookmark_added else R.string.browser_bookmark_removed,
                    ),
                    kind = SnackbarKind.CONFIRM,
                )
                BrowserUiEvent.DownloadLiveNotSupported -> snackbarHostState.showTransient(
                    message = resources.getString(R.string.download_hls_live_unsupported),
                    kind = SnackbarKind.ERROR,
                )
                is BrowserUiEvent.DownloadEncryptionUnsupported -> snackbarHostState.showTransient(
                    message = resources.getString(R.string.download_hls_drm_unsupported_fmt, event.method),
                    kind = SnackbarKind.ERROR,
                )
                is BrowserUiEvent.DownloadFailed -> snackbarHostState.showTransient(
                    message = event.reason?.takeIf { it.isNotBlank() }
                        ?: resources.getString(R.string.download_enqueue_failed_message),
                    kind = SnackbarKind.ERROR,
                )
                is BrowserUiEvent.HostBlocked -> snackbarHostState.showTransient(
                    message = resources.getString(R.string.browser_sniffer_host_blocked_fmt, event.host),
                    kind = SnackbarKind.CONFIRM,
                )
                BrowserUiEvent.DirectDownloadCaptured -> {
                    activeSheet = BrowserActiveSheet.SNIFFER
                    snackbarHostState.showTransient(
                        message = resources.getString(R.string.browser_direct_download_detected),
                        kind = SnackbarKind.CONFIRM,
                    )
                }
            }
        }
    }

    LaunchedEffect(
        tabManager,
        preferences.adBlockEnabled,
        preferences.blockThirdPartyCookies,
        preferences.restoreSession,
        preferences.blockMixedContent,
        preferences.autoDarkening,
        preferences.interceptDirectMedia,
    ) {
        tabManager.updatePrivacySettings(
            adBlockEnabled = preferences.adBlockEnabled,
            blockThirdPartyCookies = preferences.blockThirdPartyCookies,
            restoreSession = preferences.restoreSession,
            blockMixedContent = preferences.blockMixedContent,
            autoDarkening = preferences.autoDarkening,
            interceptDirectMedia = preferences.interceptDirectMedia,
        )
    }

    LaunchedEffect(tabManager, uiState.tabs, preferences.restoreSession) {
        if (uiState.tabs.isNotEmpty()) {
            tabManager.prunePersistedStates(uiState.tabs.mapTo(HashSet()) { it.id })
        }
    }

    DisposableEffect(tabManager, context, tabCallbacks) {
        tabManager.attachHost(context, tabCallbacks)
        onDispose {
            customFullscreenView = null
            tabManager.detachHost()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, tabManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> tabManager.onHostPause()
                Lifecycle.Event.ON_RESUME -> tabManager.onHostResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeTabId = uiState.activeTabId
    LaunchedEffect(
        activeTabId,
        uiState.currentUrl.isBlank(),
        isOmniboxEditing,
        isFindBarVisible,
        uiState.errorMessage != null,
        preferences.immersiveScrollHide,
    ) {
        isChromeHidden = false
    }
    fun ensureLiveWebView(tabId: String): WebView {
        val summary = uiState.tabs.firstOrNull { it.id == tabId }
        tabManager.updatePrivacySettings(
            adBlockEnabled = preferences.adBlockEnabled,
            blockThirdPartyCookies = preferences.blockThirdPartyCookies,
            restoreSession = preferences.restoreSession,
            blockMixedContent = preferences.blockMixedContent,
            autoDarkening = preferences.autoDarkening,
            interceptDirectMedia = preferences.interceptDirectMedia,
        )
        val created = tabManager.ensureTab(
            tabId = tabId,
            initialUrl = summary?.url,
            isDesktopMode = summary?.isDesktopMode == true,
            userAgentPreset = uiState.userAgentPreset,
            customUserAgent = uiState.customUserAgent,
        )
        return (tabManager.activateTab(tabId) ?: created).also { activeWebView = it }
    }

    fun exitOmniboxEditing(restoreUrl: Boolean) {
        focusManager.clearFocus()
        isOmniboxEditing = false
        viewModel.setAddressBarFocused(false)
        if (restoreUrl) viewModel.updateAddressBarText(uiState.currentUrl)
    }

    fun closeFindBar() {
        focusManager.clearFocus()
        isFindBarVisible = false
        activeTabId?.let { id ->
            tabManager.clearFind(id)
            viewModel.clearFindState(id)
        }
    }

    fun exitBrowser() {
        activeSheet = null
        closeFindBar()
        exitOmniboxEditing(restoreUrl = false)
        if (!preferences.restoreSession) {
            tabManager.clearPersistedStates()
            viewModel.clearSessionForExit()
        }
        viewModel.retainedTabPool?.disposeAll()
        viewModel.retainedTabPool = null
        onBack()
    }

    fun openUrlInTab(tabId: String, rawUrl: String) {
        if (uiState.isStartPage) tabManager.discardTab(tabId)
        val wv = ensureLiveWebView(tabId)
        activeWebView = wv
        val normalized = tabManager.loadUrl(tabId, rawUrl, preferences.searchEngine)
        viewModel.onUrlSubmitted(tabId, normalized)
    }

    fun goHomeInTab(tabId: String) {
        closeFindBar()
        exitOmniboxEditing(restoreUrl = false)
        tabManager.goHome(tabId)
        activeWebView = null
        viewModel.navigateHome(tabId)
    }

    fun navigateBackInTab(tabId: String) {
        if (!tabManager.goBack(tabId)) {
            goHomeInTab(tabId)
        }
    }

    LaunchedEffect(tabManager, activeTabId, uiState.isStartPage) {
        activeWebView = if (activeTabId == null || uiState.isStartPage) {
            null
        } else {
            ensureLiveWebView(activeTabId)
        }
    }

    LaunchedEffect(pendingUrl, activeTabId) {
        val target = pendingUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val id = activeTabId ?: return@LaunchedEffect
        onConsumePendingUrl()
        openUrlInTab(id, target)
    }

    fun copyToClipboard(url: String) {
        if (url.isBlank()) return
        scope.launch {
            clipboard.setPlainText(url)
            snackbarHostState.showTransient(
                message = resources.getString(R.string.browser_copied_url),
                kind = SnackbarKind.CONFIRM,
            )
        }
    }

    fun shareUrl(url: String, title: String) {
        if (url.isBlank()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, null)) }
    }

    val shouldInterceptBack = customFullscreenView != null ||
        uiState.hlsPicker != null ||
        activeSheet != null ||
        showClearSiteDataConfirm ||
        isFindBarVisible ||
        isOmniboxEditing ||
        activeTabId != null

    BackHandler(enabled = shouldInterceptBack) {
        when {
            customFullscreenView != null -> tabManager.hideCustomView()
            uiState.hlsPicker != null -> viewModel.dismissHlsPicker()
            activeSheet != null -> activeSheet = null
            showClearSiteDataConfirm -> showClearSiteDataConfirm = false
            isFindBarVisible -> closeFindBar()
            isOmniboxEditing -> exitOmniboxEditing(restoreUrl = true)
            activeTabId != null && !uiState.isStartPage -> navigateBackInTab(activeTabId)
            else -> exitBrowser()
        }
    }

    val bookmarkItems = remember(bookmarks) {
        bookmarks.map { BrowserBookmarkItem(it.url, it.title, it.host) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        BrowserScreen(
            uiState = uiState,
            recentVisits = recentVisits,
            bookmarks = bookmarkItems,
            activeWebView = activeWebView,
            onBackClick = {
                val id = activeTabId ?: return@BrowserScreen
                if (!uiState.isStartPage) navigateBackInTab(id)
            },
            onForwardClick = {
                val id = activeTabId ?: return@BrowserScreen
                if (uiState.isStartPage) {
                    val restored = tabManager.unparkTab(id)
                    if (restored != null) {
                        activeWebView = restored.first
                        viewModel.restoreParkedPage(id, restored.second)
                    } else {
                        viewModel.consumeStartPageForwardUrl(id)?.let { openUrlInTab(id, it) }
                    }
                } else {
                    tabManager.goForward(id)
                }
            },
            onRefreshOrStopClick = {
                val id = activeTabId ?: return@BrowserScreen
                if (uiState.isLoading) tabManager.stopLoading(id) else { viewModel.clearSniffedItems(id); tabManager.reload(id) }
            },
            onAddressChange = viewModel::updateAddressBarText,
            onAddressFocusChange = viewModel::setAddressBarFocused,
            onAddressCancel = { exitOmniboxEditing(restoreUrl = true) },
            onAddressSubmit = {
                val id = activeTabId ?: return@BrowserScreen
                exitOmniboxEditing(restoreUrl = false)
                openUrlInTab(id, uiState.addressBarText)
            },
            onFocusOmnibox = {
                closeFindBar()
                isOmniboxEditing = true
                viewModel.setAddressBarFocused(true)
                focusRequestToken += 1
            },
            onOpenUrl = { url ->
                val id = activeTabId ?: return@BrowserScreen
                exitOmniboxEditing(restoreUrl = false)
                openUrlInTab(id, url)
            },
            onDeleteBookmark = viewModel::deleteBookmark,
            onOpenHistory = onOpenHistory?.let { cb ->
                {
                    exitOmniboxEditing(restoreUrl = true)
                    cb()
                }
            },
            onRetryError = {
                val id = activeTabId ?: return@BrowserScreen
                val target = uiState.currentUrl
                if (target.isNotBlank()) {
                    openUrlInTab(id, target)
                }
            },
            onGoHome = {
                val id = activeTabId ?: return@BrowserScreen
                goHomeInTab(id)
            },
            onFindQueryChange = { query ->
                activeTabId?.let { id ->
                    viewModel.updateFindQuery(id, query)
                    tabManager.findInPage(id, query)
                }
            },
            onFindPrev = { activeTabId?.let { tabManager.findNext(it, forward = false) } },
            onFindNext = { activeTabId?.let { tabManager.findNext(it, forward = true) } },
            onCloseFindBar = ::closeFindBar,
            onOpenTabsSheet = { activeSheet = BrowserActiveSheet.TABS },
            onOpenSnifferSheet = { activeSheet = BrowserActiveSheet.SNIFFER },
            onOpenMenuSheet = { activeSheet = BrowserActiveSheet.MENU },
            focusRequestToken = focusRequestToken,
            isOmniboxEditing = isOmniboxEditing,
            isFindBarVisible = isFindBarVisible,
            isChromeHidden = isChromeHidden,
            bottomAddressBar = preferences.bottomAddressBar,
            immersiveScrollHide = preferences.immersiveScrollHide,
            clipboardText = clipboardText,
            onOpenClipboardUrl = { url ->
                consumedClipboardText = url.trim()
                val id = activeTabId ?: return@BrowserScreen
                exitOmniboxEditing(restoreUrl = false)
                openUrlInTab(id, url)
            },
        )

        customFullscreenView?.let { fsView ->
            BrowserFullscreenVideoOverlay(customView = fsView)
        }
    }

    val currentUaLabel = uiState.userAgentPreset.displayLabelOrNull()

    LaunchedEffect(activeSheet, uiState.sniffedItems) {
        if (activeSheet != BrowserActiveSheet.SNIFFER) return@LaunchedEffect
        for (item in uiState.sniffedItems) {
            val poster = item.posterUrl?.takeIf { it.isNotBlank() } ?: continue
            StreamThumbnailCache.cacheFromUrlAsync(
                context = context,
                streamUri = item.url,
                posterUrl = poster,
                headers = item.headers,
            )
        }
    }

    when (activeSheet) {
        BrowserActiveSheet.SNIFFER -> SniffedMediaSheet(
            items = uiState.sniffedItems,
            hlsVariantCounts = uiState.hlsVariantCounts,
            hasBlobVideo = uiState.hasBlobVideo,
            onPlay = { item ->
                item.posterUrl?.takeIf { it.isNotBlank() }?.let { poster ->
                    StreamThumbnailCache.cacheFromUrlAsync(
                        context = context,
                        streamUri = item.url,
                        posterUrl = poster,
                        headers = item.headers,
                    )
                }
                activeSheet = null
                onPlayMedia(
                    item.url,
                    item.title.ifBlank { item.url },
                    item.headers,
                    item.posterUrl?.takeIf { it.isNotBlank() },
                )
            },
            onDownload = viewModel::downloadSniffedItem,
            onDownloadAll = { targets ->
                viewModel.downloadSniffedItems(targets)
            },
            onCopyUrl = { item -> copyToClipboard(item.url) },
            onBlockHost = viewModel::blockSnifferHost,
            onClear = { activeTabId?.let(viewModel::clearSniffedItems) },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.TABS -> BrowserTabsSheet(
            tabs = uiState.tabs,
            activeTabId = uiState.activeTabId,
            onSelectTab = { id ->
                closeFindBar()
                exitOmniboxEditing(restoreUrl = false)
                viewModel.selectTab(id)
                activeSheet = null
            },
            onCloseTab = { id ->
                tabManager.closeTab(id)
                viewModel.closeTab(id)
            },
            onCloseAllTabs = {
                closeFindBar()
                exitOmniboxEditing(restoreUrl = false)
                tabManager.clearPersistedStates()
                tabManager.disposeAll()
                viewModel.closeAllTabs()
                activeSheet = null
            },
            onNewTab = {
                closeFindBar()
                exitOmniboxEditing(restoreUrl = false)
                viewModel.createTab(null)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.MENU -> BrowserMenuSheet(
            currentUrl = uiState.currentUrl,
            isDesktopMode = uiState.isDesktopMode,
            isBookmarked = isCurrentPageBookmarked,
            onGoHome = {
                activeSheet = null
                val id = activeTabId ?: return@BrowserMenuSheet
                goHomeInTab(id)
            },
            onToggleBookmark = {
                activeSheet = null
                viewModel.toggleBookmark(uiState.currentUrl, uiState.currentTitle)
            },
            onOpenHistory = onOpenHistory?.let { cb ->
                {
                    activeSheet = null
                    cb()
                }
            },
            onFindInPage = {
                activeSheet = null
                exitOmniboxEditing(restoreUrl = true)
                isFindBarVisible = true
            },
            onToggleDesktopMode = {
                val id = activeTabId ?: return@BrowserMenuSheet
                val next = viewModel.toggleDesktopMode(id)
                if (tabManager.setDesktopMode(id, next)) viewModel.clearSniffedItems(id)
                activeSheet = null
            },
            onShare = {
                activeSheet = null
                shareUrl(uiState.currentUrl, uiState.currentTitle)
            },
            onOpenSettings = { activeSheet = BrowserActiveSheet.SETTINGS },
            onExitBrowser = ::exitBrowser,
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.USER_AGENT -> BrowserUserAgentSheet(
            selectedOption = uiState.userAgentPreset.toOption(),
            customUserAgent = uiState.customUserAgent,
            onSelect = { option, customUa ->
                activeSheet = null
                val id = activeTabId ?: return@BrowserUserAgentSheet
                val preset = option.toPreset()
                viewModel.setUserAgentPreset(id, preset, customUa)
                if (tabManager.setUserAgent(id, preset, customUa)) viewModel.clearSniffedItems(id)
            },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.SETTINGS -> BrowserSettingsSheet(
            preferences = preferences,
            currentUserAgentLabel = currentUaLabel,
            onOpenSearchEngineSheet = { activeSheet = BrowserActiveSheet.SEARCH_ENGINE },
            onBottomAddressBarChange = viewModel::setBottomAddressBar,
            onImmersiveScrollHideChange = viewModel::setImmersiveScrollHide,
            onRestoreSessionChange = viewModel::setRestoreSession,
            onOpenUserAgentSheet = { activeSheet = BrowserActiveSheet.USER_AGENT },
            onDesktopModeByDefaultChange = viewModel::setDesktopModeByDefault,
            onAdBlockChange = viewModel::setAdBlockEnabled,
            onBlockThirdPartyCookiesChange = viewModel::setBlockThirdPartyCookies,
            onBlockMixedContentChange = viewModel::setBlockMixedContent,
            onAutoDarkeningChange = viewModel::setAutoDarkening,
            onInterceptDirectMediaChange = viewModel::setInterceptDirectMedia,
            onOpenBlockedHostsSheet = { activeSheet = BrowserActiveSheet.BLOCKED_HOSTS },
            onClearSiteData = {
                activeSheet = null
                showClearSiteDataConfirm = true
            },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.SEARCH_ENGINE -> BrowserSearchEngineSheet(
            selectedEngine = preferences.searchEngine,
            onSelect = { engine ->
                viewModel.setSearchEngine(engine)
                activeSheet = BrowserActiveSheet.SETTINGS
            },
            onDismiss = { activeSheet = BrowserActiveSheet.SETTINGS },
        )
        BrowserActiveSheet.BLOCKED_HOSTS -> BrowserBlockedHostsSheet(
            blockedHosts = preferences.snifferBlockedHosts,
            onUnblockHost = viewModel::unblockSnifferHost,
            onClearAll = viewModel::clearBlockedSnifferHosts,
            onDismiss = { activeSheet = BrowserActiveSheet.SETTINGS },
        )
        null -> Unit
    }

    if (showClearSiteDataConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.browser_clear_site_data_title),
            message = stringResource(R.string.browser_clear_site_data_message),
            confirmText = stringResource(R.string.action_clear),
            isDestructive = true,
            onConfirm = {
                showClearSiteDataConfirm = false
                tabManager.clearAllSiteData {
                    scope.launch {
                        snackbarHostState.showTransient(
                            message = resources.getString(R.string.browser_clear_site_data_done),
                            kind = SnackbarKind.CONFIRM,
                        )
                    }
                }
            },
            onDismiss = { showClearSiteDataConfirm = false },
        )
    }

    when (val picker = uiState.hlsPicker) {
        is BrowserHlsPickerState.Probing -> HlsQualityProbingSheet(
            subtitle = picker.item.title.ifBlank { picker.item.url },
            onDismiss = viewModel::dismissHlsPicker,
        )
        is BrowserHlsPickerState.Ready -> HlsQualityPickerSheet(
            variants = picker.variants,
            selectionKey = picker.item.url,
            onSelectVariant = { resolved ->
                activeSheet = null
                viewModel.selectHlsVariant(resolved)
            },
            onDismiss = viewModel::dismissHlsPicker,
            subtitle = picker.item.title.ifBlank { picker.item.url },
        )
        null -> Unit
    }
}
