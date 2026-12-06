package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroLargePageHeader
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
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
    isSearching: Boolean = false,
    searchQuery: String = "",
    listState: LazyListState = rememberLazyListState(),
    collapseProgressProvider: () -> Float = { 0f },
) {
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var sortField by rememberSaveable { mutableStateOf(PlaylistSortField.CREATED_AT) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }
    var fallbackViewMode by rememberSaveable { mutableStateOf(PlaylistViewMode.LIST) }
    val viewMode = favoritesViewModel?.viewMode?.collectAsStateWithLifecycle()?.value ?: fallbackViewMode
    val onSelectViewMode: (PlaylistViewMode) -> Unit = { mode ->
        if (favoritesViewModel != null) {
            favoritesViewModel.setViewMode(mode)
        } else {
            fallbackViewMode = mode
        }
    }

    val sortOrder = PlaylistSortOrder(field = sortField, isAscending = sortAscending)
    val trimmedQuery = remember(searchQuery) { searchQuery.trim() }
    val searchPool = if (favoritesState.allNodes.isNotEmpty()) {
        favoritesState.allNodes
    } else {
        favoritesState.children
    }
    val displayedNodes = remember(
        favoritesState.children,
        searchPool,
        favoritesState.childCounts,
        isSearching,
        trimmedQuery,
        sortField,
        sortAscending,
    ) {
        val base = if (isSearching && trimmedQuery.isNotEmpty()) {
            searchPool.filter { node ->
                node.title.contains(trimmedQuery, ignoreCase = true) ||
                    (!node.isFolder && node.targetUri.contains(trimmedQuery, ignoreCase = true))
            }
        } else {
            favoritesState.children
        }
        sortFavoriteNodes(base, favoritesState.childCounts, sortOrder)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        if (!isSearching) {
            item(key = "playlist_large_title") {
                GyroLargePageHeader(
                    title = stringResource(R.string.home_tab_playlist),
                    collapseProgressProvider = collapseProgressProvider,
                )
            }
        }
        when {
            favoritesState.isLoading -> {
                item(key = "playlist_loading") {
                    GyroLoadingState()
                }
            }
            favoritesState.children.isEmpty() && !(isSearching && trimmedQuery.isNotEmpty()) -> {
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
                        },
                    )
                }
            }
            displayedNodes.isEmpty() && isSearching && trimmedQuery.isNotEmpty() -> {
                item(key = "playlist_search_empty") {
                    GyroEmptyState(
                        icon = GyroIcons.Search,
                        title = stringResource(R.string.home_empty_search_title),
                        description = stringResource(R.string.home_empty_search_desc),
                    )
                }
            }
            else -> {
                item(key = "playlist_header") {
                    PlaylistSortToolbar(
                        itemCount = displayedNodes.size,
                        sortOrder = sortOrder,
                        onSelectSortOrder = { next ->
                            sortField = next.field
                            sortAscending = next.isAscending
                        },
                        viewMode = viewMode,
                        onSelectViewMode = onSelectViewMode,
                        showItemCountOption = displayedNodes.any { it.isFolder },
                    )
                }

                if (viewMode == PlaylistViewMode.GRID) {
                    val folderNodes = displayedNodes.filter { it.isFolder }
                    val itemNodes = displayedNodes.filterNot { it.isFolder }
                    items(
                        items = folderNodes.chunked(2),
                        key = { row -> "playlist_grid_folder:${row.first().id}" },
                    ) { rowNodes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rowNodes.forEach { node ->
                                val childCount = favoritesState.childCounts[node.id] ?: 0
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
                        key = { row -> "playlist_grid_item:${row.first().id}" },
                    ) { rowNodes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            rowNodes.forEach { node ->
                                val siblingsForNode = if (isSearching && trimmedQuery.isNotEmpty()) {
                                    sortFavoriteNodes(
                                        searchPool.filter { it.parentId == node.parentId },
                                        favoritesState.childCounts,
                                        sortOrder,
                                    )
                                } else {
                                    displayedNodes
                                }
                                FavoriteItemGridCard(
                                    node = node,
                                    onClick = {
                                        playFavoriteItem(
                                            node = node,
                                            onPlayVideo = onPlayVideo,
                                            onOpenUri = onOpenUri,
                                            onOpenRemoteBrowser = onOpenRemoteBrowser,
                                            siblings = siblingsForNode,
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
                        items = displayedNodes,
                        key = { _, node -> "playlist:${node.id}" },
                    ) { index, node ->
                        if (node.isFolder) {
                            val childCount = favoritesState.childCounts[node.id] ?: 0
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
                            val siblingsForNode = if (isSearching && trimmedQuery.isNotEmpty()) {
                                sortFavoriteNodes(
                                    searchPool.filter { it.parentId == node.parentId },
                                    favoritesState.childCounts,
                                    sortOrder,
                                )
                            } else {
                                displayedNodes
                            }
                            FavoriteItemRow(
                                node = node,
                                onClick = {
                                    playFavoriteItem(
                                        node = node,
                                        onPlayVideo = onPlayVideo,
                                        onOpenUri = onOpenUri,
                                        onOpenRemoteBrowser = onOpenRemoteBrowser,
                                        siblings = siblingsForNode,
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

    detailTargetNode?.let { node ->
        FavoriteNodeDetailsDialog(
            node = node,
            childCount = favoritesState.childCounts[node.id] ?: 0,
            onDismiss = { detailTargetNode = null },
        )
    }
}
