package dev.gyro.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.selection.GyroSelectionCheckBadge
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri

/**
 * Favorite/playlist item row: local files use real thumbnails, remote/network entries use a source icon placeholder.
 *
 * Shared by the playlist tab and the search results page so an item looks identical in both.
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
    thumbnailModifier: Modifier = Modifier,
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
        thumbnailModifier = thumbnailModifier,
        trailing = if (selectionMode) {
            {
                GyroSelectionCheckBadge(
                    selected = selected,
                    onThumbnail = false,
                )
            }
        } else {
            null
        },
    ) {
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
                RemoteSourceType.WEBDAV, RemoteSourceType.OPENLIST -> GyroIcons.GlobeFilled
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
