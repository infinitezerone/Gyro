package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserTabSummary
import dev.gyro.core.model.SniffedMediaItem
import dev.gyro.core.model.SniffedMediaKind
import dev.gyro.core.ui.component.browser.BrowserFavicon
import dev.gyro.core.ui.component.media.StreamThumbnailCache
import dev.gyro.core.ui.component.media.StreamThumbnailImage

@Composable
internal fun SniffedMediaSheet(
    items: List<SniffedMediaItem>,
    onPlay: (SniffedMediaItem) -> Unit,
    onDownload: (SniffedMediaItem) -> Unit,
    onCopyUrl: (SniffedMediaItem) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hlsVariantCounts: Map<String, Int> = emptyMap(),
    hasBlobVideo: Boolean = false,
    onDownloadAll: ((List<SniffedMediaItem>) -> Unit)? = null,
    onBlockHost: ((String) -> Unit)? = null,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_sniffer_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        SniffedMediaSheetContent(
            items = items,
            hlsVariantCounts = hlsVariantCounts,
            hasBlobVideo = hasBlobVideo,
            onPlay = onPlay,
            onDownload = onDownload,
            onCopyUrl = onCopyUrl,
            onClear = onClear,
            onDownloadAll = onDownloadAll,
            onBlockHost = onBlockHost,
        )
    }
}

@Composable
internal fun SniffedMediaSheetContent(
    items: List<SniffedMediaItem>,
    onPlay: (SniffedMediaItem) -> Unit,
    onDownload: (SniffedMediaItem) -> Unit,
    onCopyUrl: (SniffedMediaItem) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    hlsVariantCounts: Map<String, Int> = emptyMap(),
    hasBlobVideo: Boolean = false,
    onDownloadAll: ((List<SniffedMediaItem>) -> Unit)? = null,
    onBlockHost: ((String) -> Unit)? = null,
) {
    if (items.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroEmptyState(
                icon = GyroIcons.Radar,
                title = stringResource(R.string.browser_sniffer_empty),
                description = if (hasBlobVideo) {
                    stringResource(R.string.browser_sniffer_blob_hint)
                } else {
                    null
                },
            )
        }
        return
    }

    val downloadableItems = remember(items) {
        items.filter { it.kind != SniffedMediaKind.DASH_MANIFEST && it.kind != SniffedMediaKind.HLS_SEGMENT }
    }
    val downloadableUrls = remember(downloadableItems) {
        downloadableItems.map { it.url }.toSet()
    }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedUrls by remember { mutableStateOf(setOf<String>()) }
    var queuedUrls by remember { mutableStateOf(setOf<String>()) }
    var showSecondary by remember { mutableStateOf(false) }
    val validSelectedUrls = remember(selectedUrls, downloadableUrls) {
        selectedUrls.intersect(downloadableUrls)
    }
    val allSelected = downloadableUrls.isNotEmpty() && validSelectedUrls.size == downloadableUrls.size
    val (primaryItems, secondaryItems) = remember(items, hlsVariantCounts) {
        val primary = items.filter { item ->
            item.durationMs > 0L ||
                item.resolutionLabel != null ||
                item.contentLengthBytes > 0L ||
                (hlsVariantCounts[item.url] ?: 0) > 1
        }
        val secondary = items.filter { it !in primary }
        if (primary.isNotEmpty() && secondary.isNotEmpty()) {
            primary to secondary
        } else {
            items to emptyList()
        }
    }
    val recommendedUrl = remember(items) {
        if (items.size <= 1) {
            null
        } else {
            val first = items.first()
            val hasMainSignal = first.durationMs >= 15_000L ||
                first.resolutionLabel != null ||
                first.contentLengthBytes >= 1_000_000L
            first.url.takeIf { hasMainSignal }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(GyroColors.Primary.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.browser_sniffer_count_fmt, items.size),
                        style = GyroTypography.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = GyroColors.PrimaryLight,
                    )
                }
                if (onDownloadAll != null && downloadableItems.size > 1) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clip(CircleShape)
                            .background(
                                if (multiSelectMode) {
                                    GyroColors.Primary.copy(alpha = 0.14f)
                                } else {
                                    GyroColors.PanelCardElevated
                                },
                            )
                            .clickable {
                                multiSelectMode = !multiSelectMode
                                selectedUrls = if (multiSelectMode) downloadableUrls else emptySet()
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                if (multiSelectMode) R.string.action_cancel else R.string.browser_batch_download,
                            ),
                            style = GyroTypography.Caption,
                            color = if (multiSelectMode) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                        )
                    }
                    if (multiSelectMode) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .clip(CircleShape)
                                .background(GyroColors.PanelCardElevated)
                                .clickable {
                                    selectedUrls = if (allSelected) emptySet() else downloadableUrls
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    if (allSelected) R.string.downloads_select_none else R.string.downloads_select_all,
                                ),
                                style = GyroTypography.Caption,
                                color = GyroColors.TextSecondary,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onClear)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Delete,
                    contentDescription = null,
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.action_clear),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 540.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = primaryItems,
                key = { it.url },
            ) { item ->
                val isDownloadable = item.kind != SniffedMediaKind.DASH_MANIFEST &&
                    item.kind != SniffedMediaKind.HLS_SEGMENT
                val isSelected = item.url in validSelectedUrls
                SniffedMediaCard(
                    item = item,
                    variantCount = hlsVariantCounts[item.url] ?: 0,
                    isRecommended = item.url == recommendedUrl,
                    isQueued = item.url in queuedUrls,
                    onPlay = { onPlay(item) },
                    onDownload = {
                        queuedUrls = queuedUrls + item.url
                        onDownload(item)
                    },
                    onCopyUrl = { onCopyUrl(item) },
                    onBlockHost = onBlockHost,
                    selectionMode = multiSelectMode && isDownloadable,
                    selected = isSelected,
                    onToggleSelect = {
                        selectedUrls = if (isSelected) {
                            validSelectedUrls - item.url
                        } else {
                            validSelectedUrls + item.url
                        }
                    },
                )
            }
            if (secondaryItems.isNotEmpty()) {
                item(key = "secondary_toggle") {
                    SniffedSecondaryToggleRow(
                        count = secondaryItems.size,
                        expanded = showSecondary,
                        onClick = { showSecondary = !showSecondary },
                    )
                }
                if (showSecondary) {
                    items(
                        items = secondaryItems,
                        key = { it.url },
                    ) { item ->
                        val isDownloadable = item.kind != SniffedMediaKind.DASH_MANIFEST &&
                            item.kind != SniffedMediaKind.HLS_SEGMENT
                        val isSelected = item.url in validSelectedUrls
                        SniffedMediaCard(
                            item = item,
                            variantCount = hlsVariantCounts[item.url] ?: 0,
                            isRecommended = false,
                            isQueued = item.url in queuedUrls,
                            onPlay = { onPlay(item) },
                            onDownload = {
                                queuedUrls = queuedUrls + item.url
                                onDownload(item)
                            },
                            onCopyUrl = { onCopyUrl(item) },
                            onBlockHost = onBlockHost,
                            selectionMode = multiSelectMode && isDownloadable,
                            selected = isSelected,
                            onToggleSelect = {
                                selectedUrls = if (isSelected) {
                                    validSelectedUrls - item.url
                                } else {
                                    validSelectedUrls + item.url
                                }
                            },
                        )
                    }
                }
            }
        }
        if (multiSelectMode && onDownloadAll != null && downloadableItems.isNotEmpty()) {
            val targets = downloadableItems.filter { it.url in validSelectedUrls }
            GyroButton(
                text = stringResource(R.string.browser_batch_download_selected_fmt, targets.size),
                onClick = {
                    if (targets.isNotEmpty()) {
                        queuedUrls = queuedUrls + targets.map { it.url }
                        onDownloadAll(targets)
                        multiSelectMode = false
                        selectedUrls = emptySet()
                    }
                },
                icon = GyroIcons.Download,
                enabled = targets.isNotEmpty(),
                height = 42.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun SniffedSecondaryToggleRow(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.browser_sniffer_secondary_section_fmt, count),
            style = GyroTypography.Caption,
            color = GyroColors.TextSecondary,
        )
        Icon(
            imageVector = if (expanded) GyroIcons.ArrowUpward else GyroIcons.ArrowDownward,
            contentDescription = null,
            tint = GyroColors.TextMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun SniffedMediaPosterThumb(
    uriString: String,
    posterUrl: String?,
    headers: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(88.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(8.dp))
            .background(GyroColors.PanelTrack),
    ) {
        StreamThumbnailImage(
            uriString = uriString,
            posterUrl = posterUrl,
            headers = headers,
            modifier = Modifier.fillMaxSize(),
            fallback = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Play,
                        contentDescription = null,
                        tint = GyroColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
}

@Composable
private fun SniffedMediaCard(
    item: SniffedMediaItem,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onCopyUrl: () -> Unit,
    modifier: Modifier = Modifier,
    onBlockHost: ((String) -> Unit)? = null,
    variantCount: Int = 0,
    isRecommended: Boolean = false,
    isQueued: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
) {
    val kindLabel = when (item.kind) {
        SniffedMediaKind.HLS_PLAYLIST -> "HLS"
        SniffedMediaKind.DIRECT_VIDEO -> "MP4"
        SniffedMediaKind.DASH_MANIFEST -> "DASH"
        SniffedMediaKind.HLS_SEGMENT -> "SEG"
    }
    val resolutionBadge = formatResolutionLabel(item.resolutionLabel)
        ?: if (variantCount > 1) {
            stringResource(R.string.browser_sniffer_qualities_fmt, variantCount)
        } else {
            null
        }
    val primaryBadgeText = resolutionBadge ?: kindLabel
    val highlightBadge = isRecommended || resolutionBadge != null
    val badgeBg = when {
        isRecommended -> GyroColors.Primary.copy(alpha = 0.18f)
        highlightBadge -> GyroColors.AccentGreenContainer
        else -> GyroColors.PanelTrack
    }
    val badgeFg = when {
        isRecommended -> GyroColors.PrimaryLight
        highlightBadge -> GyroColors.AccentGreenStrong
        else -> GyroColors.TextSecondary
    }

    val metaParts = buildList {
        formatSniffedDuration(item.durationMs)?.let(::add)
        formatSniffedSize(item.contentLengthBytes)?.let(::add)
        if (resolutionBadge != null) {
            add(kindLabel)
        }
    }
    val subtitleText = if (metaParts.isNotEmpty()) {
        metaParts.joinToString(" · ")
    } else {
        formatDisplayDomain(item.url)
    }
    val context = LocalContext.current
    val isDash = item.kind == SniffedMediaKind.DASH_MANIFEST
    val hasPosterCover = !item.posterUrl.isNullOrBlank() ||
        StreamThumbnailCache.hasMemoryCached(context, item.url)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(GyroShapes.Card)
            .clickable {
                if (selectionMode && onToggleSelect != null) {
                    onToggleSelect()
                } else {
                    onPlay()
                }
            },
        shape = GyroShapes.Card,
        color = if (selectionMode && selected) {
            GyroColors.Primary.copy(alpha = 0.08f)
        } else {
            GyroColors.PanelCard
        },
        border = BorderStroke(
            width = if (selectionMode && selected) 1.dp else GyroDimens.HairlineBorder,
            color = if (selectionMode && selected) GyroColors.Primary else GyroColors.PanelBorder,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (selected) GyroColors.Primary else GyroColors.PanelTrack),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = GyroIcons.Check,
                                contentDescription = null,
                                tint = GyroColors.OnPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                if (hasPosterCover) {
                    SniffedMediaPosterThumb(
                        uriString = item.url,
                        posterUrl = item.posterUrl,
                        headers = item.headers,
                    )
                }
                Text(
                    text = item.title.ifBlank { formatDisplayDomain(item.url) },
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(GyroShapes.Badge)
                            .background(badgeBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = primaryBadgeText,
                            style = GyroTypography.Badge,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeFg,
                        )
                    }
                    Text(
                        text = subtitleText,
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!selectionMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            modifier = Modifier
                                .size(34.dp)
                                .alpha(if (isDash) 0.35f else 1f)
                                .clip(CircleShape)
                                .clickable(enabled = !isDash, onClick = onDownload),
                            shape = CircleShape,
                            color = if (isQueued) {
                                GyroColors.Primary.copy(alpha = 0.14f)
                            } else {
                                GyroColors.PanelCardElevated
                            },
                            border = BorderStroke(
                                width = GyroDimens.HairlineBorder,
                                color = if (isQueued) {
                                    GyroColors.Primary.copy(alpha = 0.45f)
                                } else {
                                    GyroColors.PanelBorder
                                },
                            ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isQueued) GyroIcons.Check else GyroIcons.Download,
                                    contentDescription = stringResource(R.string.browser_sniffer_download),
                                    tint = if (isQueued) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onCopyUrl),
                            shape = CircleShape,
                            color = GyroColors.PanelCardElevated,
                            border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = GyroIcons.ContentCopy,
                                    contentDescription = stringResource(R.string.action_copy_link),
                                    tint = GyroColors.TextSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        if (onBlockHost != null) {
                            val host = formatDisplayDomain(item.url)
                            if (host.isNotBlank()) {
                                Surface(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable { onBlockHost(host) },
                                    shape = CircleShape,
                                    color = GyroColors.PanelCardElevated,
                                    border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = GyroIcons.VisibilityOff,
                                            contentDescription = stringResource(R.string.browser_sniffer_block_host),
                                            tint = GyroColors.TextMuted,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserTabsSheet(
    tabs: List<BrowserTabSummary>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewTab: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_tabs),
        subtitle = stringResource(R.string.browser_tabs_count_fmt, tabs.size),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        BrowserTabsSheetContent(
            tabs = tabs,
            activeTabId = activeTabId,
            onSelectTab = onSelectTab,
            onCloseTab = onCloseTab,
            onCloseAllTabs = onCloseAllTabs,
            onNewTab = onNewTab,
        )
    }
}

@Composable
internal fun BrowserTabsSheetContent(
    tabs: List<BrowserTabSummary>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 420.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = tabs.chunked(2),
                key = { row -> row.joinToString("-") { it.id } },
            ) { rowTabs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowTabs.forEach { tab ->
                        BrowserTabGridCard(
                            tab = tab,
                            isActive = tab.id == activeTabId,
                            onClick = { onSelectTab(tab.id) },
                            onClose = { onCloseTab(tab.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowTabs.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tabs.size > 1) {
                GyroButton(
                    text = stringResource(R.string.browser_close_all_tabs),
                    onClick = onCloseAllTabs,
                    style = GyroButtonStyle.Destructive,
                    height = 44.dp,
                )
            }
            GyroButton(
                text = stringResource(R.string.browser_new_tab),
                onClick = onNewTab,
                icon = GyroIcons.Add,
                enabled = tabs.size < BrowserTabManager.MAX_TABS,
                height = 44.dp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BrowserTabGridCard(
    tab: BrowserTabSummary,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (isActive) GyroColors.Primary else GyroColors.PanelBorder
    val containerColor = if (isActive) {
        GyroColors.Primary.copy(alpha = 0.10f)
    } else {
        GyroColors.PanelCard
    }
    val domain = formatDisplayDomain(tab.url)
    val displayTitle = tab.title.ifBlank {
        domain.ifBlank { stringResource(R.string.browser_new_tab) }
    }

    Surface(
        modifier = modifier
            .height(126.dp)
            .clip(GyroShapes.Card)
            .clickable(onClick = onClick),
        shape = GyroShapes.Card,
        color = containerColor,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else GyroDimens.HairlineBorder,
            color = borderColor,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BrowserFavicon(
                        host = domain,
                        size = 28.dp,
                    )
                    if (tab.isDesktopMode) {
                        Box(
                            modifier = Modifier
                                .clip(GyroShapes.Badge)
                                .background(GyroColors.PanelTrack)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "PC",
                                style = GyroTypography.Badge,
                                color = GyroColors.TextSecondary,
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.browser_close_tab),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = GyroTypography.RowTitle,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = domain.ifBlank { stringResource(R.string.browser_title) },
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab.sniffedCount > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(GyroColors.Primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = GyroIcons.Radar,
                                contentDescription = null,
                                tint = GyroColors.OnPrimary,
                                modifier = Modifier.size(10.dp),
                            )
                            Text(
                                text = if (tab.sniffedCount > 99) "99+" else tab.sniffedCount.toString(),
                                style = GyroTypography.Badge,
                                color = GyroColors.OnPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}
