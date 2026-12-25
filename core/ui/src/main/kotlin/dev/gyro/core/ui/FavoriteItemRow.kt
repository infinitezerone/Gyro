package dev.gyro.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri

/**
 * 收藏/播单条目行：本地文件走真实缩略图，远程/网络条目走来源图标占位。
 *
 * 播单 Tab 与搜索结果页共用，保证同一条目在两处看起来完全一致。
 */
@Composable
fun FavoriteItemRow(
    node: FavoriteNode,
    onClick: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    accentBadge: String? = null,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
) {
    val isLocalVideo = node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true)
    MediaItemCard(
        title = node.title,
        subtitle = favoriteItemSubtitle(node),
        onClick = onClick,
        modifier = modifier,
        onLongClick = onLongClick,
        onMoreClick = if (selectionMode) null else onMoreClick,
        accentBadge = accentBadge,
        durationBadge = null,
        progressFraction = null,
        showDivider = showDivider,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (isLocalVideo) {
                VideoThumbnail(
                    uri = remember(node.targetUri) { node.targetUri.toUri() },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FavoriteThumbnailBox(
                    node = node,
                    iconSize = 28.dp,
                )
            }
            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) {
                                GyroColors.Primary
                            } else {
                                Color.Black.copy(alpha = 0.45f)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = GyroIcons.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FavoriteThumbnailBox(
    node: FavoriteNode,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = when (RemoteUri.type(node.targetUri)) {
                RemoteSourceType.SMB -> GyroIcons.FolderOpen
                RemoteSourceType.WEBDAV, RemoteSourceType.OPENLIST -> GyroIcons.Globe
                null -> GyroIcons.Link
            },
            contentDescription = null,
            tint = GyroColors.Primary,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun favoriteItemSubtitle(node: FavoriteNode): String = when (RemoteUri.type(node.targetUri)) {
    RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
    RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
    RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
    null -> if (node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true)
    ) {
        stringResource(R.string.home_local_group)
    } else {
        stringResource(R.string.home_recent_filter_remote)
    }
}
