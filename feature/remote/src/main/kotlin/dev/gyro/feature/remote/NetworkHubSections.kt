package dev.gyro.feature.remote

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.HttpUrlNormalizer
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.StreamUrlParser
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
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = 8.dp),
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

/**
 * 空态协议快捷列表：直接由 [RemoteProtocolSpec.all] 驱动，后续新增协议自动出现，无需修改首页布局。
 */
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
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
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

/**
 * 已添加服务器后的紧凑协议直达条：同样由 [RemoteProtocolSpec.all] 驱动，多协议自动换行。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkProtocolQuickAddRow(
    onAddType: (RemoteSourceType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val specs = remember { RemoteProtocolSpec.all }
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        specs.forEach { spec ->
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onAddType(spec.type) },
                shape = RoundedCornerShape(10.dp),
                color = GyroColors.PanelCard,
                border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.Add,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(remoteSourceLabelRes(spec.type)),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 「最近网络播放」横向 16:9 影音卡片流，替代干巴巴的纯文字细行，与首页媒体气质保持一致。
 */
@Composable
internal fun RecentNetworkStreamsCarousel(
    items: List<PlaybackProgress>,
    onPlayItem: (PlaybackProgress) -> Unit,
    modifier: Modifier = Modifier,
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
            )
        }
    }
}

@Composable
private fun RecentNetworkStreamPosterCard(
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
        val shortTime = timeText?.takeIf { it.length >= 16 }?.substring(5) ?: timeText
        listOfNotNull(host.takeIf { it.isNotBlank() }, shortTime).joinToString(" · ")
    }
    val progressFraction = if (item.durationMs > 0L && item.positionMs > 0L) {
        (item.positionMs.toFloat() / item.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        modifier = Modifier
            .width(232.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = GyroColors.PanelCard,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            ) {
                StreamThumbnailImage(
                    uriString = item.uriString,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            GyroColors.Primary.copy(alpha = if (GyroColors.IsDark) 0.24f else 0.14f),
                                            GyroColors.PanelCardElevated,
                                        ),
                                    ),
                                ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .align(Alignment.Center)
                                    .clip(CircleShape)
                                    .background(GyroColors.PanelCard.copy(alpha = 0.82f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = GyroIcons.Play,
                                    contentDescription = null,
                                    tint = GyroColors.PrimaryLight,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    },
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)),
                            ),
                        ),
                )
                if (badge != null) {
                    Text(
                        text = badge,
                        style = GyroTypography.Badge,
                        color = GyroColors.PrimaryLight,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(GyroColors.PanelCard.copy(alpha = 0.86f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (progressFraction > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomStart)
                            .background(GyroColors.PanelTrack),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFraction)
                                .height(3.dp)
                                .background(GyroColors.Primary),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayTitle,
                    style = GyroTypography.RowTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
