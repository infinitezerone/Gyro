package dev.gyro.feature.browser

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.RawNetworkResource

private enum class BrowserActiveSheet {
    SNIFFER,
    TABS,
}

@Composable
fun BrowserRoute(
    initialUrl: String?,
    onBack: () -> Unit,
    onPlayMedia: (url: String, title: String, headers: Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = LocalSnackbarHostState.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var activeSheet by remember { mutableStateOf<BrowserActiveSheet?>(null) }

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

    BackHandler {
        when {
            activeSheet != null -> activeSheet = null
            activeTabId != null && tabManager.goBack(activeTabId) -> Unit
            else -> onBack()
        }
    }

    BrowserScreen(
        uiState = uiState,
        activeWebView = activeWebView,
        onBackClick = {
            if (activeTabId == null || !tabManager.goBack(activeTabId)) {
                onBack()
            }
        },
        onForwardClick = { activeTabId?.let(tabManager::goForward) },
        onRefreshOrStopClick = {
            val id = activeTabId ?: return@BrowserScreen
            if (uiState.isLoading) tabManager.stopLoading(id) else tabManager.reload(id)
        },
        onAddressChange = viewModel::updateAddressBarText,
        onAddressFocusChange = viewModel::setAddressBarFocused,
        onAddressSubmit = {
            val id = activeTabId ?: return@BrowserScreen
            focusManager.clearFocus()
            viewModel.setAddressBarFocused(false)
            val normalized = tabManager.loadUrl(id, uiState.addressBarText)
            viewModel.onUrlSubmitted(id, normalized)
        },
        onToggleDesktopMode = {
            val id = activeTabId ?: return@BrowserScreen
            val next = viewModel.toggleDesktopMode(id)
            tabManager.setDesktopMode(id, next)
        },
        onNewTab = {
            viewModel.createTab(null)
            activeSheet = null
        },
        onOpenTabsSheet = { activeSheet = BrowserActiveSheet.TABS },
        onOpenSnifferSheet = { activeSheet = BrowserActiveSheet.SNIFFER },
        modifier = modifier,
    )

    when (activeSheet) {
        BrowserActiveSheet.SNIFFER -> SniffedMediaSheet(
            items = uiState.sniffedItems,
            onPlay = { item ->
                activeSheet = null
                onPlayMedia(item.url, item.title.ifBlank { item.url }, item.headers)
            },
            onDownload = { item ->
                viewModel.downloadSniffedItem(item)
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
            onNewTab = {
                viewModel.createTab(null)
                activeSheet = null
            },
            onDismiss = { activeSheet = null },
        )
        null -> Unit
    }
}

@Composable
internal fun BrowserScreen(
    uiState: BrowserUiState,
    activeWebView: WebView?,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onAddressSubmit: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onNewTab: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        BrowserTopBar(
            addressBarText = uiState.addressBarText,
            isLoading = uiState.isLoading,
            isDesktopMode = uiState.isDesktopMode,
            onBackClick = onBackClick,
            onAddressChange = onAddressChange,
            onAddressFocusChange = onAddressFocusChange,
            onAddressSubmit = onAddressSubmit,
            onRefreshOrStopClick = onRefreshOrStopClick,
            onToggleDesktopMode = onToggleDesktopMode,
        )
        if (uiState.isLoading) {
            LinearProgressIndicator(
                progress = { uiState.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
            )
        } else {
            HorizontalDivider(thickness = GyroDimens.HairlineBorder, color = GyroColors.PanelDivider)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(GyroColors.Surface),
        ) {
            BrowserWebViewContainer(
                activeWebView = activeWebView,
                modifier = Modifier.fillMaxSize(),
            )
        }

        HorizontalDivider(thickness = GyroDimens.HairlineBorder, color = GyroColors.PanelDivider)
        BrowserBottomToolbar(
            canGoBack = uiState.canGoBack,
            canGoForward = uiState.canGoForward,
            tabCount = uiState.tabs.size,
            canCreateTab = uiState.tabs.size < BrowserTabManager.MAX_TABS,
            sniffedCount = uiState.sniffedItems.size,
            onBackClick = onBackClick,
            onForwardClick = onForwardClick,
            onRefreshClick = onRefreshOrStopClick,
            onNewTab = onNewTab,
            onOpenTabsSheet = onOpenTabsSheet,
            onOpenSnifferSheet = onOpenSnifferSheet,
        )
    }
}

@Composable
private fun BrowserTopBar(
    addressBarText: String,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    onBackClick: () -> Unit,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onAddressSubmit: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var addressFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(onClick = onBackClick) {
            Icon(
                imageVector = GyroIcons.Back,
                contentDescription = stringResource(R.string.browser_back),
                tint = GyroColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(38.dp),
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
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Globe,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (addressBarText.isEmpty()) {
                        Text(
                            text = stringResource(R.string.browser_url_hint),
                            style = GyroTypography.Body,
                            color = GyroColors.TextMuted,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = addressBarText,
                        onValueChange = onAddressChange,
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
                            .onFocusChanged {
                                addressFocused = it.isFocused
                                onAddressFocusChange(it.isFocused)
                            },
                    )
                }
                if (addressFocused && addressBarText.isNotEmpty()) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = null,
                        tint = GyroColors.TextMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .clickable { onAddressChange("") },
                    )
                }
            }
        }
        IconButton(onClick = onRefreshOrStopClick) {
            Icon(
                imageVector = if (isLoading) GyroIcons.Close else GyroIcons.Refresh,
                contentDescription = stringResource(
                    if (isLoading) R.string.action_cancel else R.string.browser_refresh,
                ),
                tint = GyroColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onToggleDesktopMode) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        if (isDesktopMode) GyroColors.Primary.copy(alpha = 0.16f) else GyroColors.TopBarBackground,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.FitScreen,
                    contentDescription = stringResource(R.string.browser_desktop_mode),
                    tint = if (isDesktopMode) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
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
    canCreateTab: Boolean,
    sniffedCount: Int,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onRefreshClick: () -> Unit,
    onNewTab: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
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
            .height(50.dp)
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
        IconButton(onClick = onRefreshClick) {
            Icon(
                imageVector = GyroIcons.Refresh,
                contentDescription = stringResource(R.string.browser_refresh),
                tint = GyroColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onNewTab, enabled = canCreateTab) {
            Icon(
                imageVector = GyroIcons.Add,
                contentDescription = stringResource(R.string.browser_new_tab),
                tint = if (canCreateTab) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(22.dp),
            )
        }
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
        IconButton(onClick = onOpenSnifferSheet) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = GyroIcons.Movie,
                    contentDescription = stringResource(R.string.browser_sniffer_title),
                    tint = if (sniffedCount > 0) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.size(21.dp),
                )
                if (sniffedCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 7.dp, y = (-5).dp)
                            .clip(CircleShape)
                            .background(GyroColors.Primary)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = if (sniffedCount > 99) "99+" else sniffedCount.toString(),
                            style = GyroTypography.Badge,
                            color = GyroColors.OnPrimary,
                        )
                    }
                }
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
