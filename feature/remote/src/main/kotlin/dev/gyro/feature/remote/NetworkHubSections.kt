package dev.gyro.feature.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.HttpUrlNormalizer
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.ui.component.browser.BrowserFavicon

@Composable
internal fun NetworkBrowserHeroCard(
    onOpenBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpenBrowser),
        shape = RoundedCornerShape(18.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.GlobeFilled,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.browser_title),
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.browser_open_action),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun NetworkSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    badgeText: String? = null,
    actionText: String? = null,
    onActionClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val label = if (count != null && count > 0) "$title · $count" else title
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Text(
                text = label,
                style = GyroTypography.SectionHeader,
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!badgeText.isNullOrBlank()) {
                Text(
                    text = badgeText,
                    style = GyroTypography.Badge,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(GyroColors.PanelCardElevated)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        when {
            trailingContent != null -> trailingContent()
            actionText != null && onActionClick != null -> {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onActionClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = actionText,
                        style = GyroTypography.Caption,
                        color = GyroColors.PrimaryLight,
                        fontWeight = FontWeight.Medium,
                    )
                    Icon(
                        imageVector = GyroIcons.ChevronRight,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun NetworkServersLoadingCard(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(GyroColors.PanelTrack),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.45f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(GyroColors.PanelTrack),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(GyroColors.PanelTrack.copy(alpha = 0.7f)),
                )
            }
        }
    }
}

@Composable
internal fun NetworkEmptyServersCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(GyroColors.PanelCardElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.CloudOutline,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.network_servers_empty_title),
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.network_servers_empty_desc),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun RecentNetworkStreamsCard(
    items: List<PlaybackProgress>,
    onPlayItem: (PlaybackProgress) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                RecentNetworkStreamRow(
                    item = item,
                    onClick = { onPlayItem(item) },
                )
                if (index < items.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                        thickness = GyroDimens.HairlineBorder,
                        color = GyroColors.PanelDivider,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentNetworkStreamRow(
    item: PlaybackProgress,
    onClick: () -> Unit,
) {
    val displayTitle = remember(item.title, item.uriString) {
        StreamUrlParser.cleanStoredStreamTitle(item.title, item.uriString)
            .ifBlank { item.uriString }
    }
    val badge = remember(item.uriString) {
        StreamUrlParser.detectFormatBadge(item.uriString)?.label
    }
    val host = remember(item.uriString) {
        HttpUrlNormalizer.extractHost(item.uriString)
    }
    val timeText = remember(item.lastPlayedTimestamp) {
        item.lastPlayedTimestamp.takeIf { it > 0L }?.let(::formatMediaDateTime)
    }
    val metaText = remember(host, timeText) {
        listOfNotNull(host.takeIf { it.isNotBlank() }, timeText).joinToString(" · ")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(GyroColors.Primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.Play,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge != null || metaText.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (badge != null) {
                        Text(
                            text = badge,
                            style = GyroTypography.Badge,
                            color = GyroColors.PrimaryLight,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    if (metaText.isNotEmpty()) {
                        Text(
                            text = metaText,
                            style = GyroTypography.Subtitle,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecentBrowserHistoryCard(
    entries: List<BrowserHistoryEntry>,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                RecentBrowserHistoryRow(
                    entry = entry,
                    onClick = { onOpenUrl(entry.url) },
                )
                if (index < entries.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 66.dp, end = 14.dp),
                        thickness = GyroDimens.HairlineBorder,
                        color = GyroColors.PanelDivider,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentBrowserHistoryRow(
    entry: BrowserHistoryEntry,
    onClick: () -> Unit,
) {
    val displayTitle = entry.title.ifBlank { entry.host.ifBlank { entry.url } }
    val timeText = remember(entry.visitedAtMs) {
        entry.visitedAtMs.takeIf { it > 0L }?.let(::formatMediaDateTime)
    }
    val metaText = remember(entry.host, timeText) {
        listOfNotNull(entry.host.takeIf { it.isNotBlank() }, timeText).joinToString(" · ")
    }

    val host = remember(entry.host, entry.url) {
        entry.host.ifBlank { HttpUrlNormalizer.extractHost(entry.url) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrowserFavicon(
            host = host,
            size = 40.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayTitle,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (metaText.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metaText,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = GyroIcons.ChevronRight,
            contentDescription = null,
            tint = GyroColors.TextMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}
