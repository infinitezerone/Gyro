package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem

/**
 * 收藏夹浏览页：用户自建的虚拟目录树，内部可自由建文件夹（支持多级嵌套），存放
 * URL 网络流 / 本地视频 / SMB·WebDAV 视频与目录快捷方式；删除只删快捷方式，不动源内容。
 */
@Composable
fun FavoritesScreen(
    onBack: () -> Unit,
    onPlayVideo: (item: VideoMediaItem, currentList: List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FavoritesViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    BackHandler(enabled = state.stack.isNotEmpty()) { viewModel.goUp() }

    var showCreateFolder by remember { mutableStateOf(false) }
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var renameTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTarget by remember { mutableStateOf<FavoriteNode?>(null) }

    val currentTitle = state.stack.lastOrNull()?.title ?: stringResource(R.string.favorite_title)
    val breadcrumb = stringResource(R.string.favorite_title) +
        state.stack.joinToString(prefix = " / ") { it.title }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroCircleActionButton(
                    onClick = { if (state.stack.isEmpty()) onBack() else viewModel.goUp() },
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = currentTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = GyroColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.stack.isNotEmpty()) {
                        Text(
                            text = breadcrumb,
                            fontSize = 11.sp,
                            color = GyroColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                GyroCircleActionButton(
                    onClick = { showCreateFolder = true },
                    icon = GyroIcons.CreateNewFolder,
                    contentDescription = stringResource(R.string.favorite_new_folder),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
            }
        },
        content = {
            LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)) {
                when {
                    state.children.isEmpty() && state.stack.isEmpty() -> {
                        item(key = "empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 96.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = GyroIcons.Star,
                                        contentDescription = null,
                                        tint = GyroColors.TextMuted,
                                        modifier = Modifier.size(56.dp),
                                    )
                                    Spacer(Modifier.height(16.dp))
                                    Text(
                                        text = stringResource(R.string.favorite_empty_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = GyroColors.TextPrimary,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = stringResource(R.string.favorite_empty_desc),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = GyroColors.TextSecondary,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 32.dp),
                                    )
                                }
                            }
                        }
                    }
                    state.children.isEmpty() -> {
                        item(key = "empty_dir") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 64.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.remote_empty_dir),
                                    fontSize = 13.sp,
                                    color = GyroColors.TextSecondary,
                                )
                            }
                        }
                    }
                    else -> {
                        itemsIndexed(
                            items = state.children,
                            key = { _, node -> node.id },
                        ) { index, node ->
                            when {
                                node.isFolder -> MediaFolderRow(
                                    name = node.title,
                                    subtitle = "",
                                    onClick = { viewModel.navigateTo(node) },
                                    onLongClick = { actionTarget = node },
                                    showDivider = index < state.children.lastIndex,
                                )
                                else -> FavoriteItemRow(
                                    node = node,
                                    onClick = {
                                        playFavoriteItem(
                                            node = node,
                                            onPlayVideo = onPlayVideo,
                                            onOpenUri = onOpenUri,
                                            onOpenRemoteBrowser = onOpenRemoteBrowser,
                                            siblings = state.children,
                                        )
                                    },
                                    onMoreClick = { actionTarget = node },
                                    showDivider = index < state.children.lastIndex,
                                )
                            }
                        }
                    }
                }
            }
        },
    )

    // 新建文件夹（夹内「📁+」或「移动到」弹层里的内联入口；后者建完直接把节点移进去）
    if (showCreateFolder || createThenMoveTarget != null) {
        NameInputDialog(
            title = stringResource(R.string.favorite_new_folder),
            hint = stringResource(R.string.favorite_new_folder_hint),
            onConfirm = { title ->
                showCreateFolder = false
                val moveAfterCreate = createThenMoveTarget
                createThenMoveTarget = null
                viewModel.createFolder(title) { created ->
                    moveAfterCreate?.let { viewModel.move(it.id, created.id) }
                }
            },
            onDismiss = {
                showCreateFolder = false
                createThenMoveTarget = null
            },
        )
    }
    renameTarget?.let { node ->
        NameInputDialog(
            title = stringResource(R.string.favorite_rename),
            hint = stringResource(R.string.favorite_new_folder_hint),
            initialText = node.title,
            onConfirm = { title ->
                renameTarget = null
                viewModel.rename(node.id, title)
            },
            onDismiss = { renameTarget = null },
        )
    }
    actionTarget?.let { node ->
        val actions = buildList {
            if (!node.isFolder) {
                add(
                    MediaActionItem(
                        label = stringResource(
                            if (isDirectoryShortcut(node)) R.string.favorite_open_dir else R.string.action_play
                        ),
                        icon = if (isDirectoryShortcut(node)) GyroIcons.FolderOpen else GyroIcons.Play,
                        onClick = {
                            actionTarget = null
                            playFavoriteItem(
                                node = node,
                                onPlayVideo = onPlayVideo,
                                onOpenUri = onOpenUri,
                                onOpenRemoteBrowser = onOpenRemoteBrowser,
                                siblings = state.children,
                            )
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = stringResource(R.string.favorite_rename),
                    icon = GyroIcons.Edit,
                    onClick = {
                        actionTarget = null
                        renameTarget = node
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = stringResource(R.string.favorite_move_to),
                    icon = GyroIcons.FolderOpen,
                    onClick = {
                        actionTarget = null
                        moveTarget = node
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = stringResource(R.string.favorite_remove),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        actionTarget = null
                        if (node.isFolder) deleteTarget = node else viewModel.delete(node.id)
                    },
                ),
            )
        }
        MediaActionBottomSheet(
            title = node.title,
            subtitle = stringResource(R.string.favorite_title),
            actions = actions,
            onDismiss = { actionTarget = null },
        )
    }
    moveTarget?.let { target ->
        val candidateFolders = viewModel.movableFoldersFor(target.id, state.allFolders)
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_move_to),
            options = buildList {
                add(
                    GyroOptionItem(
                        title = stringResource(R.string.favorite_title),
                        selected = target.parentId == null,
                    )
                )
                candidateFolders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title, selected = target.parentId == folder.id))
                }
                add(GyroOptionItem(title = "＋ " + stringResource(R.string.favorite_new_folder)))
            },
            onSelect = { index ->
                moveTarget = null
                when {
                    index < 1 + candidateFolders.size -> {
                        val newParent = if (index == 0) null else candidateFolders[index - 1].id
                        viewModel.move(target.id, newParent)
                    }
                    else -> createThenMoveTarget = target
                }
            },
            onDismiss = { moveTarget = null },
        )
    }
    deleteTarget?.let { node ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.favorite_remove)) },
            text = {
                Text(stringResource(R.string.favorite_remove_folder_confirm, node.title))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        viewModel.delete(node.id)
                    }
                ) {
                    Text(stringResource(R.string.action_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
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
                    node.targetUri.startsWith("content://", ignoreCase = true) ||
                        node.targetUri.startsWith("file://", ignoreCase = true) -> GyroIcons.Movie
                    else -> GyroIcons.Link
                },
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(28.dp),
            )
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

/** 收藏夹新建/重命名共用的文本输入对话框（首页收藏目标弹层也复用）。 */
@Composable
internal fun NameInputDialog(
    title: String,
    hint: String,
    initialText: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(hint) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = GyroColors.TextPrimary,
                    unfocusedTextColor = GyroColors.TextPrimary,
                    focusedBorderColor = GyroColors.Primary,
                    unfocusedBorderColor = GyroColors.PanelBorder,
                    focusedLabelColor = GyroColors.Primary,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onConfirm(text.trim()) },
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
