package dev.gyro.feature.browser

import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroErrorState
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import dev.gyro.core.designsystem.component.platform.readPlainText
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.RawNetworkResource
import dev.gyro.core.ui.component.media.HlsQualityPickerSheet
import dev.gyro.core.ui.component.media.HlsQualityProbingSheet
import kotlinx.coroutines.launch

private enum class BrowserActiveSheet {
    SNIFFER,
    TABS,
    MENU,
}

private enum class BrowserViewportMode {
    START_PAGE,
    OMNIBOX_EDITING,
    WEB_PAGE,
}

@Composable
fun BrowserRoute(
    initialUrl: String?,
    onBack: () -> Unit,
    onPlayMedia: (url: String, title: String, headers: Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
    onOpenHistory: (() -> Unit)? = null,
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val recentVisits by viewModel.recentVisits.collectAsStateWithLifecycle()
    var activeSheet by remember { mutableStateOf<BrowserActiveSheet?>(null) }
    var isOmniboxEditing by remember { mutableStateOf(false) }
    var focusRequestToken by remember { mutableIntStateOf(0) }
    var clipboardText by remember { mutableStateOf<String?>(null) }

    val tabManager = remember(context, viewModel) {
        BrowserTabManager(
            context = context,
            callbacks = object : BrowserTabCallbacks {
                override fun onPageStarted(tabId: String, url: String) {
                    viewModel.onPageStarted(tabId, url)
                }

                override fun onPageFinished(
                    tabId: String,
                    url: String,
                    title: String,
                    canGoBack: Boolean,
                    canGoForward: Boolean,
                ) {
                    viewModel.onPageFinished(tabId, url, title, canGoBack, canGoForward)
                }

                override fun onPageCommitted(tabId: String, url: String, title: String) {
                    viewModel.onPageCommitted(tabId, url, title)
                }

                override fun onProgressChanged(tabId: String, progress: Int) {
                    viewModel.onProgressChanged(tabId, progress)
                }

                override fun onTitleChanged(tabId: String, title: String) {
                    viewModel.onTitleChanged(tabId, title)
                }

                override fun onPageError(tabId: String, url: String, description: String) {
                    viewModel.onPageError(tabId, url, description)
                }

                override fun onMediaCandidate(tabId: String, resource: RawNetworkResource) {
                    viewModel.onRawMediaCandidate(tabId, resource)
                }
            },
        )
    }

    LaunchedEffect(initialUrl) {
        viewModel.ensureInitialTab(initialUrl)
    }

    LaunchedEffect(isOmniboxEditing) {
        clipboardText = if (isOmniboxEditing) {
            runCatching { clipboard.readPlainText() }.getOrNull()
        } else {
            null
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                BrowserUiEvent.DownloadQueued -> snackbarHostState.showTransient(
                    message = resources.getString(R.string.browser_sniffer_queued_download),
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
            }
        }
    }

    DisposableEffect(tabManager) {
        onDispose { tabManager.disposeAll() }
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
    var activeWebView by remember(tabManager) { mutableStateOf<WebView?>(null) }
    LaunchedEffect(tabManager, activeTabId) {
        activeWebView = if (activeTabId == null) {
            null
        } else {
            val summary = uiState.tabs.firstOrNull { it.id == activeTabId }
            val created = tabManager.ensureTab(
                tabId = activeTabId,
                initialUrl = summary?.url,
                isDesktopMode = summary?.isDesktopMode == true,
            )
            tabManager.activateTab(activeTabId) ?: created
        }
    }

    fun exitOmniboxEditing(restoreUrl: Boolean) {
        focusManager.clearFocus()
        isOmniboxEditing = false
        viewModel.setAddressBarFocused(false)
        if (restoreUrl) {
            viewModel.updateAddressBarText(uiState.currentUrl)
        }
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
        runCatching {
            context.startActivity(Intent.createChooser(intent, null))
        }
    }

    fun openExternal(url: String) {
        if (!isHttpUrl(url)) return
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            scope.launch {
                snackbarHostState.showTransient(
                    message = resources.getString(R.string.browser_no_external_app),
                    kind = SnackbarKind.ERROR,
                )
            }
        }
    }

    BackHandler {
        when {
            uiState.hlsPicker != null -> viewModel.dismissHlsPicker()
            activeSheet != null -> activeSheet = null
            isOmniboxEditing -> exitOmniboxEditing(restoreUrl = true)
            activeTabId != null && tabManager.goBack(activeTabId) -> Unit
            else -> onBack()
        }
    }

    BrowserScreen(
        uiState = uiState,
        recentVisits = recentVisits,
        activeWebView = activeWebView,
        onBackClick = {
            if (activeTabId != null) tabManager.goBack(activeTabId)
        },
        onForwardClick = { activeTabId?.let(tabManager::goForward) },
        onRefreshOrStopClick = {
            val id = activeTabId ?: return@BrowserScreen
            if (uiState.isLoading) tabManager.stopLoading(id) else tabManager.reload(id)
        },
        onAddressChange = viewModel::updateAddressBarText,
        onAddressFocusChange = { focused ->
            viewModel.setAddressBarFocused(focused)
        },
        onAddressCancel = {
            exitOmniboxEditing(restoreUrl = true)
        },
        onAddressSubmit = {
            val id = activeTabId ?: return@BrowserScreen
            exitOmniboxEditing(restoreUrl = false)
            val normalized = tabManager.loadUrl(id, uiState.addressBarText)
            viewModel.onUrlSubmitted(id, normalized)
        },
        onFocusOmnibox = {
            isOmniboxEditing = true
            viewModel.setAddressBarFocused(true)
            focusRequestToken += 1
        },
        onOpenUrl = { url ->
            val id = activeTabId ?: return@BrowserScreen
            exitOmniboxEditing(restoreUrl = false)
            val normalized = tabManager.loadUrl(id, url)
            viewModel.onUrlSubmitted(id, normalized)
        },
        onOpenHistory = onOpenHistory?.let { callback ->
            {
                exitOmniboxEditing(restoreUrl = true)
                callback()
            }
        },
        onRetryError = {
            val id = activeTabId ?: return@BrowserScreen
            val target = uiState.currentUrl
            if (target.isNotBlank()) {
                val normalized = tabManager.loadUrl(id, target)
                viewModel.onUrlSubmitted(id, normalized)
            }
        },
        onGoHome = {
            val id = activeTabId ?: return@BrowserScreen
            exitOmniboxEditing(restoreUrl = false)
            tabManager.goHome(id)
            viewModel.navigateHome(id)
        },
        onOpenTabsSheet = { activeSheet = BrowserActiveSheet.TABS },
        onOpenSnifferSheet = { activeSheet = BrowserActiveSheet.SNIFFER },
        onOpenMenuSheet = { activeSheet = BrowserActiveSheet.MENU },
        modifier = modifier,
        focusRequestToken = focusRequestToken,
        isOmniboxEditing = isOmniboxEditing,
        clipboardText = clipboardText,
    )

    when (activeSheet) {
        BrowserActiveSheet.SNIFFER -> SniffedMediaSheet(
            items = uiState.sniffedItems,
            hlsVariantCounts = uiState.hlsVariantCounts,
            onPlay = { item ->
                activeSheet = null
                onPlayMedia(item.url, item.title.ifBlank { item.url }, item.headers)
            },
            onDownload = { item ->
                viewModel.downloadSniffedItem(item)
            },
            onCopyUrl = { item -> copyToClipboard(item.url) },
            onClear = {
                activeTabId?.let(viewModel::clearSniffedItems)
            },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.TABS -> BrowserTabsSheet(
            tabs = uiState.tabs,
            activeTabId = uiState.activeTabId,
            onSelectTab = { id ->
                exitOmniboxEditing(restoreUrl = false)
                viewModel.selectTab(id)
                activeSheet = null
            },
            onCloseTab = { id ->
                tabManager.closeTab(id)
                viewModel.closeTab(id)
            },
            onCloseAllTabs = {
                exitOmniboxEditing(restoreUrl = false)
                tabManager.disposeAll()
                viewModel.closeAllTabs()
                activeSheet = null
            },
            onNewTab = {
                exitOmniboxEditing(restoreUrl = false)
                viewModel.createTab(null)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )
        BrowserActiveSheet.MENU -> BrowserMenuSheet(
            currentUrl = uiState.currentUrl,
            isLoading = uiState.isLoading,
            isDesktopMode = uiState.isDesktopMode,
            canCreateTab = uiState.tabs.size < BrowserTabManager.MAX_TABS,
            sniffedCount = uiState.sniffedItems.size,
            onRefreshOrStop = {
                activeSheet = null
                val id = activeTabId ?: return@BrowserMenuSheet
                if (uiState.isLoading) tabManager.stopLoading(id) else tabManager.reload(id)
            },
            onCopyUrl = {
                activeSheet = null
                copyToClipboard(uiState.currentUrl)
            },
            onShare = {
                activeSheet = null
                shareUrl(uiState.currentUrl, uiState.currentTitle)
            },
            onOpenExternal = {
                activeSheet = null
                openExternal(uiState.currentUrl)
            },
            onToggleDesktopMode = {
                val id = activeTabId ?: return@BrowserMenuSheet
                val next = viewModel.toggleDesktopMode(id)
                tabManager.setDesktopMode(id, next)
                activeSheet = null
            },
            onNewTab = {
                exitOmniboxEditing(restoreUrl = false)
                viewModel.createTab(null)
                activeSheet = null
            },
            onOpenHistory = onOpenHistory?.let { callback ->
                {
                    activeSheet = null
                    callback()
                }
            },
            onClearSniffed = {
                activeTabId?.let(viewModel::clearSniffedItems)
                activeSheet = null
            },
            onExitBrowser = {
                activeSheet = null
                onBack()
            },
            onDismiss = { activeSheet = null },
        )
        null -> Unit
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

@Composable
internal fun BrowserScreen(
    uiState: BrowserUiState,
    recentVisits: List<BrowserHistoryEntry>,
    activeWebView: WebView?,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onAddressCancel: () -> Unit,
    onAddressSubmit: () -> Unit,
    onFocusOmnibox: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenHistory: (() -> Unit)?,
    onRetryError: () -> Unit,
    onGoHome: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
    onOpenMenuSheet: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequestToken: Int = 0,
    isOmniboxEditing: Boolean = false,
    clipboardText: String? = null,
) {
    val isStartPage = uiState.currentUrl.isBlank()
    val hasError = !isStartPage && uiState.errorMessage != null
    val viewportMode = when {
        isOmniboxEditing -> BrowserViewportMode.OMNIBOX_EDITING
        isStartPage -> BrowserViewportMode.START_PAGE
        else -> BrowserViewportMode.WEB_PAGE
    }
    val motionSpecs = rememberViewModeMotionSpecs()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (activeWebView != null) {
                BrowserWebViewContainer(
                    activeWebView = activeWebView,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            @OptIn(ExperimentalSharedTransitionApi::class)
            SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = viewportMode,
                    transitionSpec = { viewModeSharedContentTransform() },
                    label = "BrowserViewportMode",
                    modifier = Modifier.fillMaxSize(),
                ) { mode ->
                    val sharedOmniboxModifier = Modifier.sharedBounds(
                        sharedContentState = rememberSharedContentState(SHARED_OMNIBOX_KEY),
                        animatedVisibilityScope = this,
                        boundsTransform = { _, _ -> motionSpecs.boundsSpec },
                    )
                    when (mode) {
                        BrowserViewportMode.START_PAGE -> BrowserStartPage(
                            recentVisits = recentVisits,
                            onFocusOmnibox = onFocusOmnibox,
                            onOpenUrl = onOpenUrl,
                            onOpenHistory = onOpenHistory,
                            omniboxModifier = sharedOmniboxModifier,
                            modifier = Modifier.fillMaxSize(),
                        )
                        BrowserViewportMode.OMNIBOX_EDITING -> Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(GyroColors.Background),
                        ) {
                            BrowserOmniboxTopBar(
                                addressBarText = uiState.addressBarText,
                                currentUrl = uiState.currentUrl,
                                currentTitle = uiState.currentTitle,
                                isLoading = uiState.isLoading,
                                isDesktopMode = uiState.isDesktopMode,
                                isEditing = true,
                                focusRequestToken = focusRequestToken,
                                omniboxModifier = sharedOmniboxModifier,
                                onAddressChange = onAddressChange,
                                onAddressFocusChange = onAddressFocusChange,
                                onRequestEdit = onFocusOmnibox,
                                onAddressCancel = onAddressCancel,
                                onAddressSubmit = onAddressSubmit,
                                onRefreshOrStopClick = onRefreshOrStopClick,
                            )
                            HorizontalDivider(
                                thickness = GyroDimens.HairlineBorder,
                                color = GyroColors.PanelDivider,
                            )
                            BrowserOmniboxSuggestionsPanel(
                                query = uiState.addressBarText,
                                clipboardText = clipboardText,
                                recentVisits = recentVisits,
                                onSubmitQuery = onAddressSubmit,
                                onOpenUrl = onOpenUrl,
                                onOpenHistory = onOpenHistory,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            )
                        }
                        BrowserViewportMode.WEB_PAGE -> Column(modifier = Modifier.fillMaxSize()) {
                            BrowserOmniboxTopBar(
                                addressBarText = uiState.addressBarText,
                                currentUrl = uiState.currentUrl,
                                currentTitle = uiState.currentTitle,
                                isLoading = uiState.isLoading,
                                isDesktopMode = uiState.isDesktopMode,
                                isEditing = false,
                                focusRequestToken = focusRequestToken,
                                omniboxModifier = sharedOmniboxModifier,
                                onAddressChange = onAddressChange,
                                onAddressFocusChange = onAddressFocusChange,
                                onRequestEdit = onFocusOmnibox,
                                onAddressCancel = onAddressCancel,
                                onAddressSubmit = onAddressSubmit,
                                onRefreshOrStopClick = onRefreshOrStopClick,
                            )
                            if (uiState.isLoading) {
                                LinearProgressIndicator(
                                    progress = { (uiState.progress / 100f).coerceIn(0.05f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp),
                                    color = GyroColors.Primary,
                                    trackColor = GyroColors.PanelTrack,
                                )
                            } else {
                                HorizontalDivider(
                                    thickness = GyroDimens.HairlineBorder,
                                    color = GyroColors.PanelDivider,
                                )
                            }
                            if (hasError) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .background(GyroColors.Background)
                                        .pointerInput(Unit) {},
                                    contentAlignment = Alignment.Center,
                                ) {
                                    GyroErrorState(
                                        title = stringResource(R.string.browser_error_title),
                                        message = uiState.errorMessage.orEmpty()
                                            .ifBlank { formatDisplayDomain(uiState.currentUrl) },
                                        icon = GyroIcons.Error,
                                        retryLabel = stringResource(R.string.action_retry),
                                        onRetry = onRetryError,
                                        secondaryActionLabel = stringResource(R.string.browser_error_home),
                                        onSecondaryAction = onGoHome,
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !isOmniboxEditing,
            enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    thickness = GyroDimens.HairlineBorder,
                    color = GyroColors.PanelDivider,
                )
                BrowserBottomToolbar(
                    canGoBack = uiState.canGoBack,
                    canGoForward = uiState.canGoForward,
                    tabCount = uiState.tabs.size,
                    sniffedCount = uiState.sniffedItems.size,
                    isDesktopMode = uiState.isDesktopMode,
                    onBackClick = onBackClick,
                    onForwardClick = onForwardClick,
                    onOpenSnifferSheet = onOpenSnifferSheet,
                    onOpenTabsSheet = onOpenTabsSheet,
                    onOpenMenuSheet = onOpenMenuSheet,
                )
            }
        }
    }
}

@Composable
private fun BrowserWebViewContainer(
    activeWebView: WebView?,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
        },
        update = { container ->
            if (activeWebView == null) {
                container.removeAllViews()
                return@AndroidView
            }
            if (container.childCount == 1 && container.getChildAt(0) === activeWebView) {
                return@AndroidView
            }
            container.removeAllViews()
            (activeWebView.parent as? ViewGroup)?.removeView(activeWebView)
            container.addView(
                activeWebView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        },
    )
}
