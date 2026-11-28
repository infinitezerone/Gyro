package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroNameInputDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem

/** 目录快捷方式：远程 URI 但末段不是可播视频文件名。 */
internal fun isDirectoryShortcut(node: FavoriteNode): Boolean {
    val path = RemoteUri.path(node.targetUri)
    return path != null && !VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))
}

internal fun playFavoriteItem(
    node: FavoriteNode,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (String, String?) -> Unit,
    siblings: List<FavoriteNode> = emptyList(),
) {
    val uri = node.targetUri
    fun FavoriteNode.toPlayableMediaItem(): VideoMediaItem = VideoMediaItem(
        id = targetUri.hashCode().toLong(),
        uriString = targetUri,
        displayName = title,
        durationMs = 0,
        sizeBytes = 0,
        width = 0,
        height = 0,
        dateModified = 0,
        folderName = "",
    )

    val mediaItem = node.toPlayableMediaItem()
    when {
        RemoteUri.isRemoteUri(uri) -> {
            val fileName = RemoteUri.path(uri)?.substringAfterLast('/').orEmpty()
            if (VideoFileTypes.isPlayableVideo(fileName)) {
                val queue = playableSiblingQueue(mediaItem, siblings) { it.toPlayableMediaItem() }
                onPlayVideo(mediaItem, queue)
            } else {
                val sourceId = RemoteUri.sourceId(uri) ?: return
                onOpenRemoteBrowser(sourceId, RemoteUri.path(uri))
            }
        }
        uri.startsWith("content://", ignoreCase = true) ||
            uri.startsWith("file://", ignoreCase = true) ||
            siblings.count { !it.isFolder && !isDirectoryShortcut(it) } > 1 -> {
            val queue = playableSiblingQueue(mediaItem, siblings) { it.toPlayableMediaItem() }
            onPlayVideo(mediaItem, queue)
        }
        else -> onOpenUri(uri.toUri())
    }
}

private inline fun playableSiblingQueue(
    target: VideoMediaItem,
    siblings: List<FavoriteNode>,
    toItem: (FavoriteNode) -> VideoMediaItem,
): List<VideoMediaItem> {
    val queue = siblings.filter { !it.isFolder && !isDirectoryShortcut(it) }.map(toItem)
    return if (queue.any { it.uriString == target.uriString }) queue else listOf(target)
}

@Composable
internal fun FavoriteItemRow(
    node: FavoriteNode,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    showDivider: Boolean,
) {
    val isLocalVideo = node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true)
    MediaItemCard(
        title = node.title,
        subtitle = favoriteItemSubtitle(node),
        onClick = onClick,
        onMoreClick = onMoreClick,
        accentBadge = null,
        durationBadge = null,
        progressFraction = null,
        showDivider = showDivider,
    ) {
        if (isLocalVideo) {
            VideoThumbnail(
                uri = remember(node.targetUri) { node.targetUri.toUri() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(GyroColors.Primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        node.targetUri.startsWith("gyrosmb://", ignoreCase = true) -> GyroIcons.FolderOpen
                        node.targetUri.startsWith("gyrodav://", ignoreCase = true) -> GyroIcons.Globe
                        else -> GyroIcons.Link
                    },
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
private fun favoriteItemSubtitle(node: FavoriteNode): String = when {
    node.targetUri.startsWith("gyrodav://", ignoreCase = true) ->
        stringResource(R.string.remote_type_webdav)
    node.targetUri.startsWith("gyrosmb://", ignoreCase = true) ->
        stringResource(R.string.remote_type_smb)
    node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true) ->
        stringResource(R.string.home_local_group)
    else -> stringResource(R.string.home_recent_filter_remote)
}

/** 播单新建/重命名共用的文本输入对话框（委托给 [GyroNameInputDialog]）。 */
@Composable
internal fun NameInputDialog(
    title: String,
    hint: String,
    initialText: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) = GyroNameInputDialog(
    title = title,
    hint = hint,
    initialText = initialText,
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)
