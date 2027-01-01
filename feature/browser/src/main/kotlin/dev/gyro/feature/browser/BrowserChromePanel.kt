package dev.gyro.feature.browser

import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroErrorState
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.BrowserHistoryEntry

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
    bookmarks: List<BrowserBookmarkItem> = emptyList(),
    onDeleteBookmark: ((String) -> Unit)? = null,
    onFindQueryChange: (String) -> Unit = {},
    onFindPrev: () -> Unit = {},
    onFindNext: () -> Unit = {},
    onCloseFindBar: () -> Unit = {},
    focusRequestToken: Int = 0,
    isOmniboxEditing: Boolean = false,
    isFindBarVisible: Boolean = false,
    isChromeHidden: Boolean = false,
    bottomAddressBar: Boolean = true,
    immersiveScrollHide: Boolean = false,
    clipboardText: String? = null,
    onOpenClipboardUrl: (String) -> Unit = onOpenUrl,
) {
    val isStartPage = uiState.currentUrl.isBlank()
    val hasError = !isStartPage && uiState.errorMessage != null
    val hideChrome = immersiveScrollHide &&
        isChromeHidden &&
        !isStartPage &&
        !isFindBarVisible &&
        !isOmniboxEditing &&
        !hasError
    val collapseFraction by animateFloatAsState(
        targetValue = if (hideChrome) 1f else 0f,
        animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "browserChromeCollapse",
    )
    var topChromeHeightPx by remember { mutableIntStateOf(0) }
    var bottomChromeHeightPx by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        if (isStartPage) {
            Column(modifier = Modifier.fillMaxSize()) {
                BrowserStartPage(
                    recentVisits = recentVisits,
                    bookmarks = bookmarks,
                    onDeleteBookmark = onDeleteBookmark,
                    onFocusOmnibox = onFocusOmnibox,
                    onOpenUrl = onOpenUrl,
                    onOpenHistory = onOpenHistory,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
                if (!isFindBarVisible) {
                    HorizontalDivider(
                        thickness = GyroDimens.HairlineBorder,
                        color = GyroColors.PanelDivider,
                    )
                    BrowserBottomToolbar(
                        canGoBack = uiState.canGoBack || !isStartPage,
                        canGoForward = uiState.canGoForward,
                        canOpenSniffer = false,
                        sniffedCount = 0,
                        tabCount = uiState.tabs.size,
                        isDesktopMode = uiState.isDesktopMode,
                        onBackClick = onBackClick,
                        onForwardClick = onForwardClick,
                        onOpenSnifferSheet = onOpenSnifferSheet,
                        onOpenTabsSheet = onOpenTabsSheet,
                        onOpenMenuSheet = onOpenMenuSheet,
                    )
                }
            }
        } else if (!immersiveScrollHide) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (isFindBarVisible) {
                    BrowserFindBar(
                        query = uiState.findQuery,
                        activeMatch = uiState.findActiveMatch,
                        matchCount = uiState.findMatchCount,
                        onQueryChange = onFindQueryChange,
                        onFindPrev = onFindPrev,
                        onFindNext = onFindNext,
                        onClose = onCloseFindBar,
                    )
                } else if (!bottomAddressBar) {
                    BrowserTopWebChrome(
                        uiState = uiState,
                        focusRequestToken = focusRequestToken,
                        onAddressChange = onAddressChange,
                        onAddressFocusChange = onAddressFocusChange,
                        onFocusOmnibox = onFocusOmnibox,
                        onAddressCancel = onAddressCancel,
                        onAddressSubmit = onAddressSubmit,
                        onRefreshOrStopClick = onRefreshOrStopClick,
                    )
                } else {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GyroColors.TopBarBackground)
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
                            ),
                    )
                }
                BrowserWebContentArea(
                    activeWebView = activeWebView,
                    hasError = hasError,
                    errorMessage = uiState.errorMessage,
                    currentUrl = uiState.currentUrl,
                    onRetryError = onRetryError,
                    onGoHome = onGoHome,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
                if (!isFindBarVisible) {
                    BrowserBottomWebChrome(
                        uiState = uiState,
                        bottomAddressBar = bottomAddressBar,
                        focusRequestToken = focusRequestToken,
                        onAddressChange = onAddressChange,
                        onAddressFocusChange = onAddressFocusChange,
                        onFocusOmnibox = onFocusOmnibox,
                        onAddressCancel = onAddressCancel,
                        onAddressSubmit = onAddressSubmit,
                        onRefreshOrStopClick = onRefreshOrStopClick,
                        onBackClick = onBackClick,
                        onForwardClick = onForwardClick,
                        onOpenSnifferSheet = onOpenSnifferSheet,
                        onOpenTabsSheet = onOpenTabsSheet,
                        onOpenMenuSheet = onOpenMenuSheet,
                    )
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GyroColors.TopBarBackground)
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
                            ),
                    )
                    BrowserWebContentArea(
                        activeWebView = activeWebView,
                        hasError = hasError,
                        errorMessage = uiState.errorMessage,
                        currentUrl = uiState.currentUrl,
                        onRetryError = onRetryError,
                        onGoHome = onGoHome,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }

                if (isFindBarVisible) {
                    BrowserFindBar(
                        query = uiState.findQuery,
                        activeMatch = uiState.findActiveMatch,
                        matchCount = uiState.findMatchCount,
                        onQueryChange = onFindQueryChange,
                        onFindPrev = onFindPrev,
                        onFindNext = onFindNext,
                        onClose = onCloseFindBar,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                } else if (!bottomAddressBar) {
                    BrowserTopWebChrome(
                        uiState = uiState,
                        focusRequestToken = focusRequestToken,
                        onAddressChange = onAddressChange,
                        onAddressFocusChange = onAddressFocusChange,
                        onFocusOmnibox = onFocusOmnibox,
                        onAddressCancel = onAddressCancel,
                        onAddressSubmit = onAddressSubmit,
                        onRefreshOrStopClick = onRefreshOrStopClick,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .onSizeChanged { size ->
                                if (size.height > 0) topChromeHeightPx = size.height
                            }
                            .graphicsLayer {
                                translationY = -topChromeHeightPx * collapseFraction
                            },
                    )
                }

                if (!isFindBarVisible) {
                    BrowserBottomWebChrome(
                        uiState = uiState,
                        bottomAddressBar = bottomAddressBar,
                        focusRequestToken = focusRequestToken,
                        onAddressChange = onAddressChange,
                        onAddressFocusChange = onAddressFocusChange,
                        onFocusOmnibox = onFocusOmnibox,
                        onAddressCancel = onAddressCancel,
                        onAddressSubmit = onAddressSubmit,
                        onRefreshOrStopClick = onRefreshOrStopClick,
                        onBackClick = onBackClick,
                        onForwardClick = onForwardClick,
                        onOpenSnifferSheet = onOpenSnifferSheet,
                        onOpenTabsSheet = onOpenTabsSheet,
                        onOpenMenuSheet = onOpenMenuSheet,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { size ->
                                if (size.height > 0) bottomChromeHeightPx = size.height
                            }
                            .graphicsLayer {
                                translationY = bottomChromeHeightPx * collapseFraction
                            },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = isOmniboxEditing,
            enter = fadeIn(tween(durationMillis = 150, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(durationMillis = 120, easing = FastOutSlowInEasing)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(GyroColors.Background)
                    .pointerInput(Unit) {},
            ) {
                BrowserOmniboxTopBar(
                    addressBarText = uiState.addressBarText,
                    currentUrl = uiState.currentUrl,
                    currentTitle = uiState.currentTitle,
                    isLoading = uiState.isLoading,
                    isDesktopMode = uiState.isDesktopMode,
                    isEditing = true,
                    focusRequestToken = focusRequestToken,
                    isBottomPositioned = false,
                    onAddressChange = onAddressChange,
                    onAddressFocusChange = onAddressFocusChange,
                    onRequestEdit = onFocusOmnibox,
                    onAddressCancel = onAddressCancel,
                    onAddressSubmit = onAddressSubmit,
                    onRefreshOrStopClick = onRefreshOrStopClick,
                    modifier = Modifier.animateEnterExit(
                        enter = slideInVertically(
                            tween(durationMillis = 160, easing = FastOutSlowInEasing),
                        ) { -it / 3 },
                        exit = slideOutVertically(
                            tween(durationMillis = 120, easing = FastOutSlowInEasing),
                        ) { -it / 3 },
                    ),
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
                    onOpenClipboardUrl = onOpenClipboardUrl,
                    onOpenHistory = onOpenHistory,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun BrowserWebContentArea(
    activeWebView: WebView?,
    hasError: Boolean,
    errorMessage: String?,
    currentUrl: String,
    onRetryError: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        if (activeWebView != null) {
            BrowserWebViewContainer(
                activeWebView = activeWebView,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (hasError) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(GyroColors.Background)
                    .pointerInput(Unit) {},
                contentAlignment = Alignment.Center,
            ) {
                GyroErrorState(
                    title = stringResource(R.string.browser_error_title),
                    message = errorMessage.orEmpty()
                        .ifBlank { formatDisplayDomain(currentUrl) },
                    icon = GyroIcons.Error,
                    retryLabel = stringResource(R.string.action_retry),
                    onRetry = onRetryError,
                    secondaryActionLabel = stringResource(R.string.browser_error_home),
                    onSecondaryAction = onGoHome,
                )
            }
        }
    }
}

@Composable
private fun BrowserTopWebChrome(
    uiState: BrowserUiState,
    focusRequestToken: Int,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onFocusOmnibox: () -> Unit,
    onAddressCancel: () -> Unit,
    onAddressSubmit: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground),
    ) {
        BrowserOmniboxTopBar(
            addressBarText = uiState.addressBarText,
            currentUrl = uiState.currentUrl,
            currentTitle = uiState.currentTitle,
            isLoading = uiState.isLoading,
            isDesktopMode = uiState.isDesktopMode,
            isEditing = false,
            focusRequestToken = focusRequestToken,
            isBottomPositioned = false,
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
    }
}

@Composable
private fun BrowserBottomWebChrome(
    uiState: BrowserUiState,
    bottomAddressBar: Boolean,
    focusRequestToken: Int,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onFocusOmnibox: () -> Unit,
    onAddressCancel: () -> Unit,
    onAddressSubmit: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenMenuSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground),
    ) {
        if (bottomAddressBar && uiState.isLoading) {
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
        if (bottomAddressBar) {
            BrowserOmniboxTopBar(
                addressBarText = uiState.addressBarText,
                currentUrl = uiState.currentUrl,
                currentTitle = uiState.currentTitle,
                isLoading = uiState.isLoading,
                isDesktopMode = uiState.isDesktopMode,
                isEditing = false,
                focusRequestToken = focusRequestToken,
                isBottomPositioned = true,
                onAddressChange = onAddressChange,
                onAddressFocusChange = onAddressFocusChange,
                onRequestEdit = onFocusOmnibox,
                onAddressCancel = onAddressCancel,
                onAddressSubmit = onAddressSubmit,
                onRefreshOrStopClick = onRefreshOrStopClick,
            )
        }
        BrowserBottomToolbar(
            canGoBack = uiState.canGoBack || !uiState.isStartPage,
            canGoForward = uiState.canGoForward,
            canOpenSniffer = true,
            sniffedCount = uiState.sniffedItems.size,
            tabCount = uiState.tabs.size,
            isDesktopMode = uiState.isDesktopMode,
            onBackClick = onBackClick,
            onForwardClick = onForwardClick,
            onOpenSnifferSheet = onOpenSnifferSheet,
            onOpenTabsSheet = onOpenTabsSheet,
            onOpenMenuSheet = onOpenMenuSheet,
        )
    }
}
