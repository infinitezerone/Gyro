package dev.gyro.feature.browser

import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroErrorState
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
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
    var addressFocused by remember { mutableStateOf(false) }
    var focusRequestToken by remember { mutableStateOf(0) }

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

    val activeTabId = uiState.activeTabId
    val activeWebView = remember(tabManager, activeTabId) {
        if (activeTabId == null) {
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
            addressFocused -> {
                focusManager.clearFocus()
                viewModel.setAddressBarFocused(false)
                viewModel.updateAddressBarText(uiState.currentUrl)
            }
            activeTabId != null && tabManager.goBack(activeTabId) -> Unit
            else -> onBack()
        }
    }

    BrowserScreen(
        uiState = uiState,
        recentVisits = recentVisits,
        activeWebView = activeWebView,
        focusRequestToken = focusRequestToken,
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
            addressFocused = focused
            viewModel.setAddressBarFocused(focused)
        },
        onAddressCancel = {
            focusManager.clearFocus()
            addressFocused = false
            viewModel.setAddressBarFocused(false)
            viewModel.updateAddressBarText(uiState.currentUrl)
        },
        onAddressSubmit = {
            val id = activeTabId ?: return@BrowserScreen
            focusManager.clearFocus()
            addressFocused = false
            viewModel.setAddressBarFocused(false)
            val normalized = tabManager.loadUrl(id, uiState.addressBarText)
            viewModel.onUrlSubmitted(id, normalized)
        },
        onFocusOmnibox = {
            addressFocused = true
            viewModel.setAddressBarFocused(true)
            focusRequestToken += 1
        },
        onOpenUrl = { url ->
            val id = activeTabId ?: return@BrowserScreen
            focusManager.clearFocus()
            addressFocused = false
            viewModel.setAddressBarFocused(false)
            val normalized = tabManager.loadUrl(id, url)
            viewModel.onUrlSubmitted(id, normalized)
        },
        onOpenHistory = onOpenHistory,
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
            tabManager.goHome(id)
            viewModel.navigateHome(id)
        },
        onOpenTabsSheet = { activeSheet = BrowserActiveSheet.TABS },
        onOpenSnifferSheet = { activeSheet = BrowserActiveSheet.SNIFFER },
        onOpenMenuSheet = { activeSheet = BrowserActiveSheet.MENU },
        modifier = modifier,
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
                viewModel.selectTab(id)
                activeSheet = null
            },
            onCloseTab = { id ->
                tabManager.closeTab(id)
                viewModel.closeTab(id)
            },
            onCloseAllTabs = {
                tabManager.disposeAll()
                viewModel.closeAllTabs()
                activeSheet = null
            },
            onNewTab = {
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
) {
    val isStartPage = uiState.currentUrl.isBlank()
    val hasError = !isStartPage && uiState.errorMessage != null
    var isOmniboxEditing by remember(isStartPage) { mutableStateOf(false) }

    LaunchedEffect(focusRequestToken) {
        if (focusRequestToken > 0) {
            isOmniboxEditing = true
        }
    }

    val showTopBar = !isStartPage || isOmniboxEditing

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        if (showTopBar) {
            BrowserOmniboxTopBar(
                addressBarText = uiState.addressBarText,
                currentUrl = uiState.currentUrl,
                currentTitle = uiState.currentTitle,
                isLoading = uiState.isLoading,
                isDesktopMode = uiState.isDesktopMode,
                focusRequestToken = focusRequestToken,
                onAddressChange = onAddressChange,
                onAddressFocusChange = { focused ->
                    if (!focused && isStartPage) {
                        isOmniboxEditing = false
                    }
                    onAddressFocusChange(focused)
                },
                onAddressCancel = {
                    isOmniboxEditing = false
                    onAddressCancel()
                },
                onAddressSubmit = {
                    isOmniboxEditing = false
                    onAddressSubmit()
                },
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
                HorizontalDivider(thickness = GyroDimens.HairlineBorder, color = GyroColors.PanelDivider)
            }
        } else {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ),
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(GyroColors.Background),
        ) {
            if (activeWebView != null) {
                BrowserWebViewContainer(
                    activeWebView = activeWebView,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isStartPage) {
                BrowserStartPage(
                    recentVisits = recentVisits,
                    onFocusOmnibox = onFocusOmnibox,
                    onOpenUrl = onOpenUrl,
                    onOpenHistory = onOpenHistory,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (hasError) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(GyroColors.Background)
                        .clickable(enabled = true, onClick = {}),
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
            }
        }

        HorizontalDivider(thickness = GyroDimens.HairlineBorder, color = GyroColors.PanelDivider)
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

@Composable
private fun BrowserOmniboxTopBar(
    addressBarText: String,
    currentUrl: String,
    currentTitle: String,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    focusRequestToken: Int,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onAddressCancel: () -> Unit,
    onAddressSubmit: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    var addressFocused by remember { mutableStateOf(false) }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(addressBarText))
    }

    // Keep TextFieldValue synced when external navigation updates addressBarText while unfocused.
    LaunchedEffect(addressBarText, addressFocused) {
        if (!addressFocused && textFieldValue.text != addressBarText) {
            textFieldValue = TextFieldValue(addressBarText, TextRange(addressBarText.length))
        }
    }

    LaunchedEffect(focusRequestToken) {
        if (focusRequestToken > 0) {
            textFieldValue = TextFieldValue(
                text = addressBarText,
                selection = TextRange(0, addressBarText.length),
            )
            runCatching { focusRequester.requestFocus() }
        }
    }

    val hasUrl = currentUrl.isNotBlank()
    val isHttps = isHttpsUrl(currentUrl)
    val displayDomain = formatDisplayDomain(currentUrl)
    val hasRealTitle = currentTitle.isNotBlank() &&
        !currentTitle.equals(displayDomain, ignoreCase = true) &&
        !isHttpUrl(currentTitle)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(
                start = 12.dp,
                end = if (addressFocused || !hasUrl) 12.dp else 6.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .clip(CircleShape)
                .clickable(enabled = !addressFocused) {
                    val fullText = addressBarText.ifBlank { currentUrl }
                    textFieldValue = TextFieldValue(
                        text = fullText,
                        selection = TextRange(0, fullText.length),
                    )
                    runCatching { focusRequester.requestFocus() }
                },
            shape = CircleShape,
            color = GyroColors.PanelCardElevated,
            border = BorderStroke(
                width = if (addressFocused) 1.dp else GyroDimens.HairlineBorder,
                color = if (addressFocused) GyroColors.Primary else GyroColors.PanelBorder,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val (leadingIcon, leadingTint, leadingDesc) = when {
                    addressFocused -> Triple(GyroIcons.Search, GyroColors.PrimaryLight, null)
                    !hasUrl -> Triple(GyroIcons.Search, GyroColors.TextMuted, null)
                    isHttps -> Triple(
                        GyroIcons.Lock,
                        GyroColors.AccentGreenStrong,
                        stringResource(R.string.browser_security_https),
                    )
                    else -> Triple(
                        GyroIcons.Info,
                        GyroColors.Secondary,
                        stringResource(R.string.browser_security_http),
                    )
                }
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = leadingDesc,
                    tint = leadingTint,
                    modifier = Modifier.size(16.dp),
                )

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    // Unfocused display shows clean title/domain (never raw ugly URL).
                    if (!addressFocused && hasUrl) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = if (hasRealTitle) currentTitle else displayDomain,
                                style = GyroTypography.Body.copy(
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = if (hasRealTitle) 16.sp else GyroTypography.Body.lineHeight,
                                ),
                                color = GyroColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (hasRealTitle && displayDomain.isNotEmpty()) {
                                Text(
                                    text = displayDomain,
                                    style = GyroTypography.Badge,
                                    color = GyroColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else if (!addressFocused && !hasUrl) {
                        Text(
                            text = stringResource(R.string.browser_url_hint),
                            style = GyroTypography.Body,
                            color = GyroColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Keep BasicTextField composed so focusRequester is always attached.
                    BasicTextField(
                        value = textFieldValue,
                        onValueChange = { updated ->
                            textFieldValue = updated
                            onAddressChange(updated.text)
                        },
                        singleLine = true,
                        textStyle = GyroTypography.Body.copy(color = GyroColors.TextPrimary),
                        cursorBrush = SolidColor(GyroColors.Primary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { onAddressSubmit() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (addressFocused) 1f else 0f)
                            .focusRequester(focusRequester)
                            .onFocusChanged { state ->
                                if (addressFocused != state.isFocused) {
                                    addressFocused = state.isFocused
                                    if (state.isFocused) {
                                        val full = addressBarText.ifBlank { currentUrl }
                                        textFieldValue = TextFieldValue(
                                            text = full,
                                            selection = TextRange(0, full.length),
                                        )
                                    }
                                    onAddressFocusChange(state.isFocused)
                                }
                            },
                    )
                }

                if (addressFocused && textFieldValue.text.isNotEmpty()) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.browser_clear_url),
                        tint = GyroColors.TextMuted,
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable {
                                textFieldValue = TextFieldValue("")
                                onAddressChange("")
                            },
                    )
                } else if (!addressFocused && isDesktopMode && hasUrl) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(GyroColors.Primary.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "PC",
                            style = GyroTypography.Badge,
                            color = GyroColors.PrimaryLight,
                        )
                    }
                }
            }
        }

        if (addressFocused) {
            Text(
                text = stringResource(R.string.action_cancel),
                style = GyroTypography.RowTitle,
                color = GyroColors.PrimaryLight,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onAddressCancel)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            )
        } else if (hasUrl) {
            IconButton(
                onClick = onRefreshOrStopClick,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = if (isLoading) GyroIcons.Close else GyroIcons.Refresh,
                    contentDescription = stringResource(
                        if (isLoading) R.string.browser_stop else R.string.browser_refresh,
                    ),
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun BrowserBottomToolbar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    tabCount: Int,
    sniffedCount: Int,
    isDesktopMode: Boolean,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenMenuSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = onBackClick, enabled = canGoBack) {
            Icon(
                imageVector = GyroIcons.Back,
                contentDescription = stringResource(R.string.browser_back),
                tint = if (canGoBack) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onForwardClick, enabled = canGoForward) {
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = stringResource(R.string.browser_forward),
                tint = if (canGoForward) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        SnifferToolbarPill(
            sniffedCount = sniffedCount,
            onClick = onOpenSnifferSheet,
        )
        IconButton(onClick = onOpenTabsSheet) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .border(1.5.dp, GyroColors.TextPrimary, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tabCount.coerceAtLeast(1).toString(),
                    style = GyroTypography.Badge,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                )
            }
        }
        IconButton(onClick = onOpenMenuSheet) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.browser_menu),
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
                if (isDesktopMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-2).dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(GyroColors.PrimaryLight),
                    )
                }
            }
        }
    }
}

@Composable
private fun SnifferToolbarPill(
    sniffedCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = sniffedCount > 0
    val containerColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.16f)
    } else {
        GyroColors.PanelCardElevated
    }
    val borderColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.55f)
    } else {
        GyroColors.PanelBorder
    }
    val contentTint = if (active) GyroColors.PrimaryLight else GyroColors.TextSecondary

    Surface(
        modifier = modifier
            .height(34.dp)
            .widthIn(min = 66.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(
            width = if (active) 1.dp else GyroDimens.HairlineBorder,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (active) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(
                imageVector = GyroIcons.Movie,
                contentDescription = stringResource(R.string.browser_sniffer_title),
                tint = contentTint,
                modifier = Modifier.size(17.dp),
            )
            if (active) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(GyroColors.Primary)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (sniffedCount > 99) "99+" else sniffedCount.toString(),
                        style = GyroTypography.Badge,
                        color = GyroColors.OnPrimary,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.browser_sniffer_pill_label),
                    style = GyroTypography.Caption,
                    color = contentTint,
                    maxLines = 1,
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
