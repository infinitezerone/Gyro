package dev.gyro.feature.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.VideoMediaItem

@Composable
fun CollectionDetailScreen(
    onBack: () -> Unit,
    onOpenCollection: (folderId: String, title: String) -> Unit,
    onPlayVideo: (item: VideoMediaItem, currentList: List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    viewModel: CollectionDetailViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()

    var showCreateDialog by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var showAddLinkDialog by remember { mutableStateOf(false) }
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var sortField by rememberSaveable { mutableStateOf(PlaylistSortField.CREATED_AT) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }

    val sortOrder = PlaylistSortOrder(field = sortField, isAscending = sortAscending)
    val sortedChildren = remember(state.children, state.childCounts, sortField, sortAscending) {
        sortFavoriteNodes(state.children, state.childCounts, sortOrder)
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event is CollectionDetailEvent.ShowMessage) {
                snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    val addFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) viewModel.addFiles(uris) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        snackbarHost = { GyroSnackbarHost(snackbarHostState) },
        topBar = {
            GyroFloatingTopBar(
                title = state.title,
                onBack = onBack,
                actions = {
                    GyroFloatingTopBarActionButton(
                        onClick = { showCreateDialog = true },
                        icon = GyroIcons.CreateNewFolder,
                        contentDescription = stringResource(R.string.playlist_new),
                    )
                },
            )
        },
        floatingActionButton = {
            Box {
                GyroCircleActionButton(
                    onClick = { addMenuExpanded = true },
                    icon = GyroIcons.Add,
                    contentDescription = stringResource(R.string.collection_add_content),
                    size = 56.dp,
                    iconSize = 26.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else GyroColors.Surface,
                    contentColor = GyroColors.Primary,
                    border = null,
                )
                DropdownMenu(
                    expanded = addMenuExpanded,
                    onDismissRequest = { addMenuExpanded = false },
                    containerColor = GyroColors.PanelCardElevated,
                    border = BorderStroke(0.5.dp, GyroColors.PanelBorder),
                    shape = GyroShapes.Card,
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.collection_add_files),
                                fontSize = 14.sp,
                                color = GyroColors.TextPrimary,
                            )
                        },
                        onClick = {
                            addMenuExpanded = false
                            addFilesLauncher.launch(arrayOf("*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.collection_add_link),
                                fontSize = 14.sp,
                                color = GyroColors.TextPrimary,
                            )
                        },
                        onClick = {
                            addMenuExpanded = false
                            showAddLinkDialog = true
                        },
                    )
                }
            }
        },
        content = { contentPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                when {
                    state.isLoading -> {
                        item(key = "collection_loading") {
                            GyroLoadingState()
                        }
                    }
                    state.children.isEmpty() -> {
                        item(key = "collection_empty") {
                            GyroEmptyState(
                                icon = GyroIcons.FolderOpen,
                                title = stringResource(R.string.playlist_folder_empty_title),
                                description = stringResource(R.string.playlist_folder_empty_desc),
                            )
                        }
                    }
                    else -> {
                    item(key = "collection_sort_header") {
                        PlaylistSortToolbar(
                            itemCount = sortedChildren.size,
                            sortOrder = sortOrder,
                            onSelectSortOrder = { next ->
                                sortField = next.field
                                sortAscending = next.isAscending
                            },
                            viewMode = viewMode,
                            onSelectViewMode = viewModel::setViewMode,
                            showItemCountOption = sortedChildren.any { it.isFolder },
                        )
                    }
                    if (viewMode == PlaylistViewMode.GRID) {
                        val folderNodes = sortedChildren.filter { it.isFolder }
                        val itemNodes = sortedChildren.filterNot { it.isFolder }
                        items(
                            items = folderNodes.chunked(2),
                            key = { row -> "collection_grid_folder:${row.first().id}" },
                        ) { rowNodes ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                rowNodes.forEach { node ->
                                    val childCount = state.childCounts[node.id] ?: 0
                                    FavoriteFolderGridCard(
                                        node = node,
                                        childCount = childCount,
                                        onClick = { onOpenCollection(node.id, node.title) },
                                        onLongClick = { actionTargetNode = node },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowNodes.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        items(
                            items = itemNodes.chunked(2),
                            key = { row -> "collection_grid_item:${row.first().id}" },
                        ) { rowNodes ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                rowNodes.forEach { node ->
                                    FavoriteItemGridCard(
                                        node = node,
                                        onClick = {
                                            playFavoriteItem(
                                                node = node,
                                                onPlayVideo = onPlayVideo,
                                                onOpenUri = onOpenUri,
                                                onOpenRemoteBrowser = onOpenRemoteBrowser,
                                                siblings = sortedChildren,
                                            )
                                        },
                                        onMoreClick = { actionTargetNode = node },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowNodes.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = sortedChildren,
                            key = { _, node -> "collection:${node.id}" },
                        ) { index, node ->
                            if (node.isFolder) {
                                val childCount = state.childCounts[node.id] ?: 0
                                MediaFolderRow(
                                    name = node.title,
                                    subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
                                    onClick = { onOpenCollection(node.id, node.title) },
                                    onLongClick = { actionTargetNode = node },
                                    showDivider = false,
                                    leading = {
                                        Icon(
                                            imageVector = GyroIcons.PlaylistPlay,
                                            contentDescription = null,
                                            tint = GyroColors.Primary,
                                            modifier = Modifier.size(30.dp),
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
                                            siblings = sortedChildren,
                                        )
                                    },
                                    onMoreClick = { actionTargetNode = node },
                                    showDivider = false,
                                )
                            }
                        }
                    }
                    }
                }
            }
        },
    )

    if (showCreateDialog || createThenMoveTarget != null) {
        NameInputDialog(
            title = stringResource(R.string.playlist_new),
            hint = stringResource(R.string.playlist_new_hint),
            onConfirm = { title ->
                showCreateDialog = false
                val moveAfterCreate = createThenMoveTarget
                createThenMoveTarget = null
                viewModel.createFolder(title) { created ->
                    moveAfterCreate?.let { viewModel.move(it.id, created.id) }
                }
            },
            onDismiss = {
                showCreateDialog = false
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
                viewModel.rename(node.id, title)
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
                            actionTargetNode = null
                            renameTargetNode = node
                        },
                    ),
                )
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_view_details),
                        icon = GyroIcons.Info,
                        onClick = {
                            actionTargetNode = null
                            detailTargetNode = node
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
                                viewModel.delete(node.id)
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
        val candidateFolders = viewModel.movableFoldersFor(target.id, state.allFolders)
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
                        viewModel.move(target.id, newParent)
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
                viewModel.delete(node.id)
            },
            onDismiss = { deleteTargetNode = null },
            isDestructive = true,
        )
    }

    if (showAddLinkDialog) {
        NameInputDialog(
            title = stringResource(R.string.collection_add_link),
            hint = stringResource(R.string.collection_add_link_hint),
            onConfirm = { url ->
                showAddLinkDialog = false
                viewModel.addLink(url)
            },
            onDismiss = { showAddLinkDialog = false },
        )
    }

    detailTargetNode?.let { node ->
        FavoriteNodeDetailsDialog(
            node = node,
            childCount = state.childCounts[node.id] ?: 0,
            onDismiss = { detailTargetNode = null },
        )
    }
}
