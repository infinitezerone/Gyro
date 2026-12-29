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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.gyro.core.ui.formatStreamSubtitle

@Composable
internal fun SniffedMediaSheet(
    items: List<SniffedMediaItem>,
    onPlay: (SniffedMediaItem) -> Unit,
    onDownload: (SniffedMediaItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_sniffer_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        if (items.isEmpty()) {
            GyroEmptyState(
                icon = GyroIcons.Movie,
                title = stringResource(R.string.browser_sniffer_empty),
            )
            return@GyroBottomSheet
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                items = items,
                key = { it.url },
            ) { item ->
                SniffedMediaRow(
                    item = item,
                    onPlay = { onPlay(item) },
                    onDownload = { onDownload(item) },
                )
            }
        }
    }
}

@Composable
private fun SniffedMediaRow(
    item: SniffedMediaItem,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val kindLabel = when (item.kind) {
        SniffedMediaKind.HLS_PLAYLIST -> "HLS"
        SniffedMediaKind.DASH_MANIFEST -> "DASH"
        SniffedMediaKind.DIRECT_VIDEO -> "VIDEO"
        SniffedMediaKind.HLS_SEGMENT -> "SEG"
    }
    val metaParts = buildList {
        item.resolutionLabel?.takeIf { it.isNotBlank() }?.let(::add)
        formatSniffedSize(item.contentLengthBytes)?.let(::add)
        formatSniffedDuration(item.durationMs)?.let(::add)
        if (item.segmentCount > 0) {
            add(stringResource(R.string.browser_sniffer_segments_fmt, item.segmentCount))
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(GyroShapes.Badge)
                        .background(GyroColors.Primary.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = kindLabel,
                        style = GyroTypography.Badge,
                        color = GyroColors.PrimaryLight,
                    )
                }
                Text(
                    text = item.title.ifBlank { item.url },
                    style = GyroTypography.ItemTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = formatStreamSubtitle(item.url),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GyroButton(
                    text = stringResource(R.string.browser_sniffer_play),
                    onClick = onPlay,
                    icon = GyroIcons.Play,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                )
                GyroButton(
                    text = stringResource(R.string.browser_sniffer_download),
                    onClick = onDownload,
                    style = GyroButtonStyle.Tonal,
                    icon = GyroIcons.Download,
                    enabled = item.kind != SniffedMediaKind.DASH_MANIFEST,
                    height = 38.dp,
                    modifier = Modifier.weight(1f),
                )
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
    onNewTab: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_tabs),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = tabs,
                    key = { it.id },
                ) { tab ->
                    BrowserTabRow(
                        tab = tab,
                        isActive = tab.id == activeTabId,
                        onClick = { onSelectTab(tab.id) },
                        onClose = { onCloseTab(tab.id) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            GyroButton(
                text = stringResource(R.string.browser_new_tab),
                onClick = onNewTab,
                icon = GyroIcons.Add,
                enabled = tabs.size < BrowserTabManager.MAX_TABS,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BrowserTabRow(
    tab: BrowserTabSummary,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (isActive) GyroColors.Primary else GyroColors.PanelBorder
    val containerColor = if (isActive) GyroColors.Primary.copy(alpha = 0.10f) else GyroColors.PanelCard
    val displayTitle = tab.title.ifBlank {
        extractHost(tab.url).ifBlank { stringResource(R.string.browser_new_tab) }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(
            width = if (isActive) 1.dp else GyroDimens.HairlineBorder,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = GyroIcons.Globe,
                contentDescription = null,
                tint = if (isActive) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    style = GyroTypography.RowTitle,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tab.url.isNotBlank()) {
                    Text(
                        text = formatStreamSubtitle(tab.url),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (tab.sniffedCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(GyroColors.Primary)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = tab.sniffedCount.toString(),
                        style = GyroTypography.Badge,
                        color = GyroColors.OnPrimary,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.browser_close_tab),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
