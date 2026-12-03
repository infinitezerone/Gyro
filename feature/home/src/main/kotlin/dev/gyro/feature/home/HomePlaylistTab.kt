package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroLargePageHeader
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroToolbarPillButton
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.VideoMediaItem

@Composable
fun HomePlaylistTab(
    favoritesState: FavoritesUiState,
    favoritesViewModel: FavoritesViewModel?,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onShowMessage: (String) -> Unit = {},
    showCreatePlaylistDialog: Boolean = false,
    onOpenCreatePlaylistDialog: () -> Unit = {},
    onDismissCreatePlaylistDialog: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    collapseProgress: Float = 0f,
) {
    val resources = LocalResources.current
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var showImportM3uDialog by remember { mutableStateOf(false) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    val importState = favoritesViewModel?.m3uImportState?.collectAsStateWithLifecycle()?.value
        ?: M3uImportUiState()

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "playlist_large_title") {
            GyroLargePageHeader(
                title = stringResource(R.string.home_tab_playlist),
                collapseProgress = collapseProgress,
            )
        }
        when {
            favoritesState.isLoading -> {
                item(key = "playlist_loading") {
                    GyroLoadingState()
                }
            }
            favoritesState.children.isEmpty() -> {
                item(key = "playlist_empty") {
                    GyroEmptyState(
                        icon = GyroIcons.PlaylistPlay,
                        title = stringResource(R.string.playlist_empty_title),
                        description = stringResource(R.string.playlist_empty_desc),
                        actions = {
                            GyroButton(
                                text = stringResource(R.string.playlist_new),
                                onClick = onOpenCreatePlaylistDialog,
                                icon = GyroIcons.Add,
                            )
                            if (favoritesViewModel != null) {
                                GyroButton(
                                    text = stringResource(R.string.playlist_import_m3u),
                                    onClick = {
                                        favoritesViewModel.clearM3uImportError()
                                        showImportM3uDialog = true
                                    },
                                    style = GyroButtonStyle.Tonal,
                                )
                            }
                        },
                    )
                }
            }
            else -> {
            item(key = "playlist_header") {
                val countLabel = stringResource(
                    R.string.playlist_item_count_fmt,
                    favoritesState.children.size,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = GyroColors.TextSecondary,
                    )
                    if (favoritesViewModel != null) {
                        GyroToolbarPillButton(
                            onClick = {
                                favoritesViewModel.clearM3uImportError()
                                showImportM3uDialog = true
                            },
                            icon = GyroIcons.Link,
                            label = stringResource(R.string.playlist_import_m3u),
                            tint = GyroColors.Primary,
                            textColor = GyroColors.Primary,
                            containerColor = GyroColors.Primary.copy(alpha = 0.12f),
                            horizontalPadding = 12.dp,
                        )
                    }
                }
            }

            itemsIndexed(
                items = favoritesState.children,
                key = { _, node -> "playlist:${node.id}" },
            ) { index, node ->
                if (node.isFolder) {
                    val childCount = favoritesState.childCounts[node.id] ?: 0
                    MediaFolderRow(
                        name = node.title,
                        subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
                        onClick = { onOpenCollection(node.id, node.title) },
                        onLongClick = { actionTargetNode = node },
                        showDivider = index < favoritesState.children.lastIndex,
                        leading = {
                            Icon(
                                imageVector = GyroIcons.PlaylistPlay,
                                contentDescription = null,
                                tint = GyroColors.Primary,
                                modifier = Modifier.size(26.dp),
                            )
                        },
                    )
                } else {
                    FavoriteItemRow(
                        node = node,
                        onClick = {
                            playFavoriteItem(
                                node = node,
                                onPlayVideo = onPlayVideo,
                                onOpenUri = onOpenUri,
                                onOpenRemoteBrowser = onOpenRemoteBrowser,
                                siblings = favoritesState.children,
                            )
                        },
                        onMoreClick = { actionTargetNode = node },
                        showDivider = index < favoritesState.children.lastIndex,
                    )
                }
            }
            }
        }
    }

    if (showCreatePlaylistDialog || createThenMoveTarget != null) {
        NameInputDialog(
            title = stringResource(R.string.playlist_new),
            hint = stringResource(R.string.playlist_new_hint),
            onConfirm = { title ->
                onDismissCreatePlaylistDialog()
                val moveAfterCreate = createThenMoveTarget
                createThenMoveTarget = null
                favoritesViewModel?.createFolder(title) { created ->
                    moveAfterCreate?.let { favoritesViewModel.move(it.id, created.id) }
                }
            },
            onDismiss = {
                onDismissCreatePlaylistDialog()
                createThenMoveTarget = null
            },
        )
    }

    renameTargetNode?.let { node ->
        NameInputDialog(
            title = stringResource(R.string.favorite_rename),
            hint = stringResource(R.string.playlist_new_hint),
            initialText = node.title,
            onConfirm = { title ->
                renameTargetNode = null
                favoritesViewModel?.rename(node.id, title)
            },
            onDismiss = { renameTargetNode = null },
        )
    }

    actionTargetNode?.let { node ->
        MediaActionBottomSheet(
            title = node.title,
            subtitle = if (node.isFolder) stringResource(R.string.home_tab_playlist) else node.targetUri,
            actions = buildList {
                if (!node.isFolder) {
                    add(
                        MediaActionItem(
                            label = stringResource(
                                if (isDirectoryShortcut(node)) R.string.favorite_open_dir else R.string.action_play
                            ),
                            icon = if (isDirectoryShortcut(node)) GyroIcons.FolderOpen else GyroIcons.Play,
                            onClick = {
                                actionTargetNode = null
                                playFavoriteItem(
                                    node = node,
                                    onPlayVideo = onPlayVideo,
                                    onOpenUri = onOpenUri,
                                    onOpenRemoteBrowser = onOpenRemoteBrowser,
                                    siblings = favoritesState.children,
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
                            actionTargetNode = null
                            renameTargetNode = node
                        },
                    ),
                )
                add(
                    MediaActionItem(
                        label = stringResource(R.string.favorite_move_to),
                        icon = GyroIcons.FolderOpen,
                        onClick = {
                            actionTargetNode = null
                            moveTargetNode = node
                        },
                    ),
                )
                add(
                    MediaActionItem(
                        label = stringResource(R.string.favorite_remove),
                        icon = GyroIcons.Delete,
                        onClick = {
                            actionTargetNode = null
                            if (node.isFolder) {
                                deleteTargetNode = node
                            } else {
                                favoritesViewModel?.delete(node.id)
                            }
                        },
                        isDestructive = true,
                    ),
                )
            },
            onDismiss = { actionTargetNode = null },
        )
    }

    moveTargetNode?.let { target ->
        val candidateFolders = favoritesViewModel?.movableFoldersFor(target.id, favoritesState.allFolders).orEmpty()
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_move_to),
            options = buildList {
                add(
                    GyroOptionItem(
                        title = stringResource(R.string.home_tab_playlist),
                        selected = target.parentId == null,
                    )
                )
                candidateFolders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title, selected = target.parentId == folder.id))
                }
                add(GyroOptionItem(title = "＋ " + stringResource(R.string.playlist_new)))
            },
            onSelect = { index ->
                moveTargetNode = null
                when {
                    index < 1 + candidateFolders.size -> {
                        val newParent = if (index == 0) null else candidateFolders[index - 1].id
                        favoritesViewModel?.move(target.id, newParent)
                    }
                    else -> createThenMoveTarget = target
                }
            },
            onDismiss = { moveTargetNode = null },
        )
    }

    deleteTargetNode?.let { node ->
        GyroConfirmDialog(
            title = stringResource(R.string.favorite_remove),
            message = stringResource(R.string.favorite_remove_folder_confirm, node.title),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                deleteTargetNode = null
                favoritesViewModel?.delete(node.id)
            },
            onDismiss = { deleteTargetNode = null },
            isDestructive = true,
        )
    }

    if (showImportM3uDialog && favoritesViewModel != null) {
        ImportM3uDialog(
            importState = importState,
            onImportUrl = { url, customTitle ->
                favoritesViewModel.importM3uFromUrl(url, customTitle) { result ->
                    showImportM3uDialog = false
                    onShowMessage(
                        resources.getString(
                            R.string.playlist_import_success_fmt,
                            result.folderTitle,
                            result.itemCount,
                        )
                    )
                }
            },
            onImportUri = { uri, customTitle ->
                favoritesViewModel.importM3uFromUri(uri, customTitle) { result ->
                    showImportM3uDialog = false
                    onShowMessage(
                        resources.getString(
                            R.string.playlist_import_success_fmt,
                            result.folderTitle,
                            result.itemCount,
                        )
                    )
                }
            },
            onDismiss = {
                if (!importState.isImporting) {
                    favoritesViewModel.clearM3uImportError()
                    showImportM3uDialog = false
                }
            },
        )
    }
}

@Composable
private fun ImportM3uDialog(
    importState: M3uImportUiState,
    onImportUrl: (url: String, title: String?) -> Unit,
    onImportUri: (uri: Uri, title: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var titleInput by remember { mutableStateOf("") }
    var urlInput by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val invalidUrlMsg = stringResource(R.string.playlist_import_invalid_url)
    val emptyErrorMsg = stringResource(R.string.playlist_import_empty_error)

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            localError = null
            onImportUri(uri, titleInput.trim().ifEmpty { null })
        }
    }

    val displayedError = localError ?: importState.errorMessage?.let { raw ->
        if (raw == "EMPTY_PLAYLIST") emptyErrorMsg else raw
    }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.playlist_import_dialog_title),
                style = GyroTypography.DialogTitle,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GyroTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    enabled = !importState.isImporting,
                    label = stringResource(R.string.playlist_import_name_label),
                    placeholder = stringResource(R.string.playlist_import_name_hint),
                    showClearButton = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )

                GyroTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        localError = null
                    },
                    enabled = !importState.isImporting,
                    label = stringResource(R.string.playlist_import_url_label),
                    placeholder = stringResource(R.string.playlist_import_url_hint),
                    isError = displayedError != null,
                    showClearButton = true,
                    autoFocus = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                )

                GyroButton(
                    text = stringResource(R.string.playlist_import_pick_file),
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    style = GyroButtonStyle.Outlined,
                    icon = GyroIcons.FolderOpen,
                    enabled = !importState.isImporting,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (importState.isImporting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = GyroColors.Primary,
                        )
                        Text(
                            text = stringResource(R.string.playlist_importing),
                            fontSize = 12.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }
                } else if (displayedError != null) {
                    Text(
                        text = displayedError,
                        fontSize = 12.sp,
                        color = GyroColors.Error,
                    )
                }
            }
        },
        confirmButton = {
            GyroButton(
                text = stringResource(R.string.playlist_import_submit),
                enabled = !importState.isImporting && urlInput.isNotBlank(),
                height = 40.dp,
                onClick = {
                    val trimmed = urlInput.trim()
                    if (trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true)
                    ) {
                        localError = null
                        onImportUrl(trimmed, titleInput.trim().ifEmpty { null })
                    } else {
                        localError = invalidUrlMsg
                    }
                },
            )
        },
        dismissButton = {
            TextButton(
                enabled = !importState.isImporting,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
        },
    )
}
