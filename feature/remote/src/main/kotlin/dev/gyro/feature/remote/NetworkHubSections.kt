package dev.gyro.feature.remote

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.CyberMint
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.HttpUrlNormalizer
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.time.formatDuration
import dev.gyro.core.ui.component.media.StreamThumbnailImage
import dev.gyro.feature.remote.protocol.RemoteProtocolSpec

@Composable
internal fun remoteSourceIcon(type: RemoteSourceType): ImageVector = when (type) {
    RemoteSourceType.SMB -> GyroIcons.FolderOpen
    RemoteSourceType.WEBDAV -> GyroIcons.CloudOutline
    RemoteSourceType.OPENLIST -> GyroIcons.Globe
}

@StringRes
internal fun remoteSourceLabelRes(type: RemoteSourceType): Int = when (type) {
    RemoteSourceType.SMB -> R.string.remote_type_smb
    RemoteSourceType.WEBDAV -> R.string.remote_type_webdav
    RemoteSourceType.OPENLIST -> R.string.remote_type_openlist
}

@StringRes
internal fun remoteSourceDescRes(type: RemoteSourceType): Int = when (type) {
    RemoteSourceType.SMB -> R.string.remote_type_smb_desc
    RemoteSourceType.WEBDAV -> R.string.remote_type_webdav_desc
    RemoteSourceType.OPENLIST -> R.string.remote_type_openlist_desc
}

@Composable
internal fun NetworkSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = 18.dp,
    bottomPadding: Dp = 8.dp,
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
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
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
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onActionClick)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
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

/** Empty-state protocol shortcut list: driven directly by [RemoteProtocolSpec.all], so protocols added later appear automatically without touching the home layout. */
@Composable
internal fun NetworkProtocolEmptyCard(
    onAddType: (RemoteSourceType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val specs = remember { RemoteProtocolSpec.all }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = GyroColors.PanelCard,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            specs.forEachIndexed { index, spec ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAddType(spec.type) }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(GyroColors.Primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = remoteSourceIcon(spec.type),
                            contentDescription = null,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(remoteSourceLabelRes(spec.type)),
                            style = GyroTypography.RowTitle,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(remoteSourceDescRes(spec.type)),
                            style = GyroTypography.Subtitle,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = GyroIcons.Add,
                        contentDescription = stringResource(R.string.remote_add_source),
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (index < specs.lastIndex) {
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

/** Top single-line network URL entry: visually lightweight, clearly suggesting pasting or entering an HTTP / M3U8 direct link to play, avoiding confusion with the search box. */
@Composable
internal fun NetworkDirectLinkBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.985f)
            .clip(GyroShapes.Card)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Link,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = stringResource(R.string.action_open_network_stream),
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "HTTP / M3U8",
                style = GyroTypography.Badge,
                color = GyroColors.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.SurfaceVariant)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Horizontal 16:9 'recent network playback' card row, replacing dry plain-text rows to match the home media look. */
@Composable
internal fun RecentNetworkStreamsCarousel(
    items: List<PlaybackProgress>,
    onPlayItem: (PlaybackProgress) -> Unit,
    modifier: Modifier = Modifier,
    onLongClickItem: (PlaybackProgress) -> Unit = {},
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(
            items = items,
            key = { it.uriString },
        ) { entry ->
            RecentNetworkStreamPosterCard(
                item = entry,
                onClick = { onPlayItem(entry) },
                onLongClick = { onLongClickItem(entry) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentNetworkStreamPosterCard(
    item: PlaybackProgress,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val displayTitle = remember(item.title, item.uriString) {
        StreamUrlParser.cleanStoredStreamTitle(item.title, item.uriString)
            .ifBlank { item.uriString }
    }
    val badgeInfo = remember(item.uriString) {
        StreamUrlParser.detectFormatBadge(item.uriString)
    }
    val isLive = item.durationMs <= 0L && badgeInfo?.isLiveLikely == true
    val shortBadge = remember(badgeInfo, isLive) {
        if (isLive) "LIVE" else badgeInfo?.label?.substringBefore(" · ")
    }
    val host = remember(item.uriString) {
        HttpUrlNormalizer.extractHost(item.uriString)
    }
    val timeText = remember(item.lastPlayedTimestamp) {
        item.lastPlayedTimestamp.takeIf { it > 0L }?.let(::formatMediaDateTime)
    }
    val metaText = remember(host, timeText) {
        val shortTime = timeText?.takeIf { it.length >= 16 }?.substring(5) ?: timeText
        listOfNotNull(host.takeIf { it.isNotBlank() }, shortTime).joinToString(" · ")
    }
    val progressFraction = if (item.durationMs > 0L && item.positionMs > 0L) {
        (item.positionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val interactionSource = remember { MutableInteractionSource() }
    val density = LocalDensity.current
    val titleStyle = GyroTypography.RowTitle.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val subtitleStyle = GyroTypography.Subtitle.copy(
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val titleSlotHeight = with(density) { titleStyle.lineHeight.toDp() }
    val subtitleSlotHeight = with(density) { subtitleStyle.lineHeight.toDp() }

    Column(
        modifier = Modifier
            .width(176.dp)
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.97f)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        RecentStreamPosterThumb(
            uriString = item.uriString,
            durationMs = item.durationMs,
            progressFraction = progressFraction,
            badgeLabel = shortBadge,
            isLive = isLive,
        )
        Spacer(Modifier.height(7.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(titleSlotHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = displayTitle,
                    style = titleStyle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(subtitleSlotHeight),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (metaText.isNotEmpty()) {
                    Text(
                        text = metaText,
                        style = subtitleStyle,
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentStreamPosterThumb(
    uriString: String,
    durationMs: Long,
    progressFraction: Float,
    badgeLabel: String?,
    isLive: Boolean,
) {
    val baseColor = if (GyroColors.IsDark) GyroColors.PanelCard else GyroColors.SurfaceVariant
    val glowColor = GyroColors.Primary.copy(alpha = if (GyroColors.IsDark) 0.14f else 0.08f)

    Box(
        modifier = Modifier
            .width(176.dp)
            .height(99.dp)
            .clip(RoundedCornerShape(12.dp)),
    ) {
        StreamThumbnailImage(
            uriString = uriString,
            modifier = Modifier.fillMaxSize(),
            fallback = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(baseColor)
                        .drawBehind {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(glowColor, Color.Transparent),
                                    center = Offset(size.width * 0.22f, size.height * 0.18f),
                                    radius = size.maxDimension * 1.05f,
                                ),
                            )
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(GyroColors.Surface.copy(alpha = if (GyroColors.IsDark) 0.72f else 0.88f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = GyroIcons.Play,
                            contentDescription = null,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            },
        )
        if (!badgeLabel.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.OverlayFill)
                    .border(0.5.dp, GyroColors.OverlayStroke, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isLive) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(CyberMint),
                    )
                }
                Text(
                    text = badgeLabel,
                    style = GyroTypography.Badge,
                    color = Color.White,
                )
            }
        }
        if (durationMs > 0L) {
            Text(
                text = formatDuration(durationMs),
                style = GyroTypography.Badge,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 7.dp,
                        bottom = if (progressFraction > 0.01f) 7.dp else 6.dp,
                    )
                    .clip(RoundedCornerShape(5.dp))
                    .background(GyroColors.OverlayFill)
                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
            )
        }
        if (progressFraction > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .align(Alignment.BottomStart)
                    .background(GyroColors.PanelTrack),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .height(2.5.dp)
                        .background(GyroColors.Primary),
                )
            }
        }
    }
}
