package dev.gyro.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind

private val previewBookmarks = listOf(
    BrowserBookmarkItem(
        url = "https://www.bilibili.com/",
        title = "Bilibili",
        host = "www.bilibili.com",
    ),
    BrowserBookmarkItem(
        url = "https://archive.org/details/movies",
        title = "Internet Archive",
        host = "archive.org",
    ),
)

private val previewVisits = listOf(
    BrowserHistoryEntry(
        url = "https://www.bilibili.com/video/BV1xx411c7mD",
        title = "Bilibili 视频站",
        host = "www.bilibili.com",
        visitedAtMs = 1_767_000_200_000L,
    ),
    BrowserHistoryEntry(
        url = "https://archive.org/details/movies",
        title = "Internet Archive",
        host = "archive.org",
        visitedAtMs = 1_767_000_100_000L,
    ),
    BrowserHistoryEntry(
        url = "https://demo.unified-streaming.com/k8s/features/stable/",
        title = "Unified Streaming Demo",
        host = "demo.unified-streaming.com",
        visitedAtMs = 1_766_990_000_000L,
    ),
    BrowserHistoryEntry(
        url = "http://127.0.0.1:18080/",
        title = "Local Sniffer Lab",
        host = "127.0.0.1",
        visitedAtMs = 1_766_980_000_000L,
    ),
)

private val previewSniffedItems = listOf(
    SniffedMediaItem(
        url = "https://cdn.example.com/hls/master.m3u8",
        title = "4K Nature Documentary - Episode 01",
        kind = SniffedMediaKind.HLS_PLAYLIST,
        resolutionLabel = "1920x1080",
        contentLengthBytes = 428_000_000L,
        durationMs = 2_745_000L,
        sourcePageUrl = "https://media.example.com/watch/101",
        segmentCount = 458,
    ),
    SniffedMediaItem(
        url = "https://videos.example.org/clips/trailer_1080p.mp4",
        title = "Official Trailer (HDR)",
        kind = SniffedMediaKind.DIRECT_VIDEO,
        resolutionLabel = "1920x1080",
        contentLengthBytes = 64_500_000L,
        durationMs = 148_000L,
        sourcePageUrl = "https://media.example.com/watch/101",
    ),
    SniffedMediaItem(
        url = "https://dash.example.net/stream/manifest.mpd",
        title = "Adaptive DASH Test Stream",
        kind = SniffedMediaKind.DASH_MANIFEST,
        resolutionLabel = "1280x720",
        durationMs = 600_000L,
        sourcePageUrl = "https://media.example.com/watch/101",
    ),
)

private val previewTabs = listOf(
    BrowserTabSummary(
        id = "t1",
        url = "https://media.example.com/watch/101",
        title = "4K Nature Documentary - Episode 01",
        isDesktopMode = false,
        canGoBack = true,
        canGoForward = false,
        sniffedCount = 3,
    ),
    BrowserTabSummary(
        id = "t2",
        url = "https://archive.org/details/movies",
        title = "Internet Archive: Feature Films",
        isDesktopMode = true,
        canGoBack = false,
        canGoForward = false,
        sniffedCount = 1,
    ),
    BrowserTabSummary(
        id = "t3",
        url = "",
        title = "",
        isDesktopMode = false,
    ),
)

private val previewActiveState = BrowserUiState(
    tabs = previewTabs,
    activeTabId = "t1",
    addressBarText = "https://media.example.com/watch/101",
    currentUrl = "https://media.example.com/watch/101",
    currentTitle = "4K Nature Documentary - Episode 01",
    isLoading = true,
    progress = 64,
    isDesktopMode = false,
    canGoBack = true,
    canGoForward = false,
    sniffedItems = previewSniffedItems,
)

private val previewEmptyState = BrowserUiState(
    tabs = listOf(previewTabs.last()),
    activeTabId = "t3",
)

@Preview(name = "Start Page Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserStartPageDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewBrowserShell(state = previewEmptyState, visits = previewVisits)
    }
}

@Preview(name = "Start Page Light", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserStartPageLightPreview() {
    GyroTheme(darkTheme = false) {
        PreviewBrowserShell(state = previewEmptyState, visits = previewVisits)
    }
}

@Preview(name = "Omnibox Focused Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserOmniboxFocusedDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewBrowserShell(
            state = previewEmptyState.copy(addressBarText = ""),
            visits = previewVisits,
            isOmniboxEditing = true,
            clipboardText = "https://example.com/live/master.m3u8",
        )
    }
}

@Preview(name = "Omnibox Focused Light", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserOmniboxFocusedLightPreview() {
    GyroTheme(darkTheme = false) {
        PreviewBrowserShell(
            state = previewEmptyState.copy(addressBarText = "bili"),
            visits = previewVisits,
            isOmniboxEditing = true,
            clipboardText = "https://example.com/live/master.m3u8",
        )
    }
}

@Preview(name = "Active Chrome Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserActiveChromeDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewBrowserShell(state = previewActiveState, visits = previewVisits)
    }
}

@Preview(name = "Find Bar Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserFindBarDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewBrowserShell(
            state = previewActiveState.copy(
                findQuery = "4K",
                findActiveMatch = 1,
                findMatchCount = 12,
            ),
            visits = previewVisits,
            isFindBarVisible = true,
        )
    }
}

@Preview(name = "User-Agent Sheet Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserUserAgentSheetDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewSheetBackdrop(
            title = stringResource(R.string.browser_ua_title),
        ) {
            BrowserUserAgentSheetContent(
                selectedOption = BrowserUserAgentOption.DESKTOP_CHROME,
                customUserAgent = "",
                onSelect = { _, _ -> },
            )
        }
    }
}

@Preview(name = "Sniffer Sheet Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserSnifferSheetDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewSheetBackdrop(
            title = stringResource(R.string.browser_sniffer_title),
        ) {
            SniffedMediaSheetContent(
                items = previewSniffedItems,
                hlsVariantCounts = mapOf("https://cdn.example.com/hls/master.m3u8" to 4),
                hasBlobVideo = true,
                onPlay = {},
                onDownload = {},
                onDownloadAll = {},
                onCopyUrl = {},
                onClear = {},
            )
        }
    }
}

@Preview(name = "Tabs Grid Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserTabsGridDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewSheetBackdrop(
            title = stringResource(R.string.browser_tabs),
            subtitle = stringResource(
                R.string.browser_tabs_count_fmt,
                previewTabs.size,
                BrowserTabManager.MAX_TABS,
            ),
        ) {
            BrowserTabsSheetContent(
                tabs = previewTabs,
                activeTabId = "t1",
                onSelectTab = {},
                onCloseTab = {},
                onCloseAllTabs = {},
                onNewTab = {},
            )
        }
    }
}

@Preview(name = "Menu Sheet Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BrowserMenuSheetDarkPreview() {
    GyroTheme(darkTheme = true) {
        PreviewSheetBackdrop(
            title = stringResource(R.string.browser_title),
            subtitle = "media.example.com",
        ) {
            BrowserMenuSheetContent(
                currentUrl = "https://media.example.com/watch/101",
                isDesktopMode = true,
                isBookmarked = true,
                onGoHome = {},
                onToggleBookmark = {},
                onOpenHistory = {},
                onFindInPage = {},
                onToggleDesktopMode = {},
                onShare = {},
                onOpenSettings = {},
                onExitBrowser = {},
            )
        }
    }
}

@Composable
private fun PreviewBrowserShell(
    state: BrowserUiState,
    visits: List<BrowserHistoryEntry>,
    isOmniboxEditing: Boolean = false,
    isFindBarVisible: Boolean = false,
    clipboardText: String? = null,
) {
    BrowserScreen(
        uiState = state,
        recentVisits = visits,
        bookmarks = previewBookmarks,
        activeWebView = null,
        onBackClick = {},
        onForwardClick = {},
        onRefreshOrStopClick = {},
        onAddressChange = {},
        onAddressFocusChange = {},
        onAddressCancel = {},
        onAddressSubmit = {},
        onFocusOmnibox = {},
        onOpenUrl = {},
        onOpenHistory = {},
        onRetryError = {},
        onGoHome = {},
        onOpenTabsSheet = {},
        onOpenSnifferSheet = {},
        onOpenMenuSheet = {},
        isOmniboxEditing = isOmniboxEditing,
        isFindBarVisible = isFindBarVisible,
        clipboardText = clipboardText,
    )
}

@Composable
private fun PreviewSheetBackdrop(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        PreviewBrowserShell(state = previewActiveState, visits = previewVisits)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = GyroColors.PanelBackground,
            contentColor = GyroColors.TextPrimary,
            tonalElevation = 0.dp,
            shadowElevation = 16.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = GyroTypography.SheetTitle,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                style = GyroTypography.Subtitle,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    GyroFloatingTopBarActionButton(
                        onClick = {},
                        icon = GyroIcons.Close,
                        contentDescription = null,
                    )
                }
                content()
            }
        }
    }
}
