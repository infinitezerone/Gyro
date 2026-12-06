package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroFolderIcon
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.GyroNameInputDialog
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.component.GyroSortPill
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.expressivePress
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem

enum class PlaylistViewMode {
    LIST,
    GRID;

    fun toSettingsValue(): String = when (this) {
        LIST -> UserSettings.VIEW_MODE_LIST
        GRID -> UserSettings.VIEW_MODE_GRID
    }

    companion object {
        fun fromSettingsValue(raw: String): PlaylistViewMode = when (raw) {
            UserSettings.VIEW_MODE_GRID -> GRID
            else -> LIST
        }
    }
}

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
            FavoriteThumbnailBox(
                node = node,
                iconSize = 28.dp,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FavoriteFolderGridCard(
    node: FavoriteNode,
    childCount: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.96f)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GyroFolderIcon(
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = node.title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = stringResource(R.string.playlist_item_count_fmt, childCount),
            fontSize = 11.5.sp,
            color = GyroColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FavoriteItemGridCard(
    node: FavoriteNode,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLocalVideo = node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true)
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.97f)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onMoreClick,
            )
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.SurfaceVariant),
        ) {
            if (isLocalVideo) {
                VideoThumbnail(
                    uri = remember(node.targetUri) { node.targetUri.toUri() },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FavoriteThumbnailBox(
                    node = node,
                    iconSize = 32.dp,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = favoriteItemSubtitle(node)
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = sub,
                        fontSize = 11.5.sp,
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun FavoriteThumbnailBox(
    node: FavoriteNode,
    iconSize: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GyroColors.Primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = when {
                node.targetUri.startsWith("gyrosmb://", ignoreCase = true) -> GyroIcons.FolderOpen
                node.targetUri.startsWith("gyrodav://", ignoreCase = true) ||
                    node.targetUri.startsWith("gyroopenlist://", ignoreCase = true) -> GyroIcons.Globe
                else -> GyroIcons.Link
            },
            contentDescription = null,
            tint = GyroColors.Primary,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun favoriteItemSubtitle(node: FavoriteNode): String = when {
    node.targetUri.startsWith("gyrodav://", ignoreCase = true) ->
        stringResource(R.string.remote_type_webdav)
    node.targetUri.startsWith("gyroopenlist://", ignoreCase = true) ->
        stringResource(R.string.remote_type_openlist)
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

enum class PlaylistSortField {
    CREATED_AT,
    NAME,
    ITEM_COUNT;

    fun defaultAscending(): Boolean = this == NAME
}

data class PlaylistSortOrder(
    val field: PlaylistSortField = PlaylistSortField.CREATED_AT,
    val isAscending: Boolean = false,
) {
    fun selectField(newField: PlaylistSortField): PlaylistSortOrder =
        if (newField == field) {
            toggleDirection()
        } else {
            PlaylistSortOrder(field = newField, isAscending = newField.defaultAscending())
        }

    fun toggleDirection(): PlaylistSortOrder = copy(isAscending = !isAscending)
}

internal fun sortFavoriteNodes(
    nodes: List<FavoriteNode>,
    childCounts: Map<String, Int>,
    order: PlaylistSortOrder,
): List<FavoriteNode> {
    if (nodes.size <= 1) return nodes
    val valueComparator = when (order.field) {
        PlaylistSortField.NAME -> compareBy<FavoriteNode> { it.title.lowercase() }
        PlaylistSortField.CREATED_AT -> compareBy<FavoriteNode> { it.createdAtEpochMs }
        PlaylistSortField.ITEM_COUNT -> compareBy<FavoriteNode> {
            if (it.isFolder) childCounts[it.id] ?: 0 else 0
        }
    }
    val directedComparator = if (order.isAscending) {
        valueComparator
    } else {
        valueComparator.reversed()
    }
    val combined = compareBy<FavoriteNode> { !it.isFolder }
        .then(directedComparator)
        .thenBy { it.title.lowercase() }
        .thenBy { it.id }
    return nodes.sortedWith(combined)
}

@Composable
internal fun PlaylistSortToolbar(
    itemCount: Int,
    sortOrder: PlaylistSortOrder,
    onSelectSortOrder: (PlaylistSortOrder) -> Unit,
    viewMode: PlaylistViewMode = PlaylistViewMode.LIST,
    onSelectViewMode: ((PlaylistViewMode) -> Unit)? = null,
    showItemCountOption: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    val viewOptions = listOf(
        GyroFloatingMenuViewOption(
            value = PlaylistViewMode.LIST,
            label = stringResource(R.string.view_mode_list),
            icon = GyroIcons.ViewList,
        ),
        GyroFloatingMenuViewOption(
            value = PlaylistViewMode.GRID,
            label = stringResource(R.string.view_mode_grid),
            icon = GyroIcons.GridView,
        ),
    )
    val resolvedOptions = buildList {
        add(GyroSortFieldOption(PlaylistSortField.CREATED_AT, stringResource(R.string.sort_field_created)))
        add(GyroSortFieldOption(PlaylistSortField.NAME, stringResource(R.string.sort_field_name)))
        if (showItemCountOption) {
            add(GyroSortFieldOption(PlaylistSortField.ITEM_COUNT, stringResource(R.string.sort_field_items_count)))
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.playlist_item_count_fmt, itemCount),
            style = MaterialTheme.typography.labelLarge,
            color = GyroColors.TextSecondary,
        )
        Box {
            GyroSortPill(onClick = { showSortMenu = true })
            GyroSortMenu(
                expanded = showSortMenu,
                options = resolvedOptions,
                currentField = sortOrder.field,
                isAscending = sortOrder.isAscending,
                onSelectField = { field -> onSelectSortOrder(sortOrder.selectField(field)) },
                onToggleDirection = { onSelectSortOrder(sortOrder.toggleDirection()) },
                onDismissRequest = { showSortMenu = false },
                header = onSelectViewMode?.let { selectMode ->
                    {
                        GyroFloatingMenuViewToggleRow(
                            options = viewOptions,
                            selectedValue = viewMode,
                            onSelect = { mode ->
                                selectMode(mode)
                                showSortMenu = false
                            },
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun FavoriteNodeDetailsDialog(
    node: FavoriteNode,
    childCount: Int,
    onDismiss: () -> Unit,
) {
    if (node.isFolder) {
        val rows = listOfNotNull(
            MediaDetailRow(stringResource(R.string.video_details_filename), node.title, copyable = true),
            MediaDetailRow(
                stringResource(R.string.media_details_item_count),
                stringResource(R.string.playlist_item_count_fmt, childCount),
            ),
            formatMediaDateTime(node.createdAtEpochMs)?.let {
                MediaDetailRow(stringResource(R.string.media_details_created_time), it)
            },
        )
        GyroMediaDetailsDialog(
            title = stringResource(R.string.media_details_title),
            rows = rows,
            onDismiss = onDismiss,
        )
        return
    }

    val isDirectory = isDirectoryShortcut(node)
    val pathOrLinkRow = when {
        RemoteUri.isRemoteUri(node.targetUri) -> {
            val remotePath = RemoteUri.path(node.targetUri)?.ifBlank { "/" } ?: "/"
            MediaDetailRow(stringResource(R.string.media_details_path), remotePath, copyable = true)
        }
        node.targetUri.startsWith("http://", ignoreCase = true) ||
            node.targetUri.startsWith("https://", ignoreCase = true) ||
            node.targetUri.startsWith("rtsp://", ignoreCase = true) ||
            node.targetUri.startsWith("rtmp://", ignoreCase = true) ||
            node.targetUri.startsWith("rtmps://", ignoreCase = true) ->
            MediaDetailRow(stringResource(R.string.media_details_link), node.targetUri, copyable = true)
        node.targetUri.startsWith("file://", ignoreCase = true) ->
            node.targetUri.toUri().path?.takeIf { it.isNotBlank() }?.let {
                MediaDetailRow(stringResource(R.string.media_details_path), it, copyable = true)
            }
        else -> null
    }
    val rows = listOfNotNull(
        MediaDetailRow(stringResource(R.string.video_details_filename), node.title, copyable = true),
        pathOrLinkRow,
        MediaDetailRow(stringResource(R.string.media_details_source), favoriteItemSubtitle(node)),
        formatMediaDateTime(node.createdAtEpochMs)?.let {
            MediaDetailRow(stringResource(R.string.media_details_created_time), it)
        },
    )
    GyroMediaDetailsDialog(
        title = stringResource(
            if (isDirectory) R.string.media_details_title else R.string.video_details_title,
        ),
        rows = rows,
        onDismiss = onDismiss,
    )
}
