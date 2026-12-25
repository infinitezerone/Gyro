package dev.gyro.feature.playlist

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import dev.gyro.core.ui.FavoriteItemRow
import dev.gyro.core.ui.isDirectoryShortcut
import dev.gyro.core.ui.playFavoriteItem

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
    gridState: LazyGridState = rememberLazyGridState(),
    collapseProgressProvider: () -> Float = { 0f },
    onSelectionModeChanged: (Boolean) -> Unit = {},
) {
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var createThenMoveIds by remember { mutableStateOf<List<String>?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetIds by remember { mutableStateOf<List<String>?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNodes by remember { mutableStateOf<List<FavoriteNode>?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var fallbackSortField by rememberSaveable { mutableStateOf(PlaylistSortField.CREATED_AT) }
    var fallbackSortAscending by rememberSaveable { mutableStateOf(false) }
    var fallbackViewMode by rememberSaveable { mutableStateOf(PlaylistViewMode.LIST) }
    val viewMode = favoritesViewModel?.viewMode?.collectAsStateWithLifecycle()?.value ?: fallbackViewMode
    val sortOrder = favoritesViewModel?.sortOrder?.collectAsStateWithLifecycle()?.value
        ?: PlaylistSortOrder(field = fallbackSortField, isAscending = fallbackSortAscending)
    val onSelectViewMode: (PlaylistViewMode) -> Unit = { mode ->
        if (favoritesViewModel != null) {
            favoritesViewModel.setViewMode(mode)
        } else {
            fallbackViewMode = mode
        }
    }
    val onSelectSortOrder: (PlaylistSortOrder) -> Unit = { next ->
        if (favoritesViewModel != null) {
            favoritesViewModel.setSortOrder(next)
        } else {
            fallbackSortField = next.field
            fallbackSortAscending = next.isAscending
        }
    }

    val displayedNodes = remember(
        favoritesState.children,
        favoritesState.childCounts,
        sortOrder,
    ) {
        sortFavoriteNodes(favoritesState.children, favoritesState.childCounts, sortOrder)
    }
    val selectedNodes = remember(favoritesState.children, selectedIds) {
        favoritesState.children.filter { it.id in selectedIds }
    }
    val isSelectionMode = selectedNodes.isNotEmpty()
    val allSelected = displayedNodes.isNotEmpty() && displayedNodes.all { it.id in selectedIds }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    LaunchedEffect(isSelectionMode) {
        onSelectionModeChanged(isSelectionMode)
    }
    DisposableEffect(Unit) {
        onDispose { onSelectionModeChanged(false) }
    }
    BackHandler(enabled = isSelectionMode) {
        selectedIds = emptySet()
    }

    val isGrid = viewMode == PlaylistViewMode.GRID
    val layoutDirection = LocalLayoutDirection.current
    val resolvedPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
        top = contentPadding.calculateTopPadding(),
        end = contentPadding.calculateEndPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
        bottom = contentPadding.calculateBottomPadding() + if (isSelectionMode) 24.dp else 0.dp,
    )

    Box(modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = gridState,
            columns = if (isGrid) GridCells.Adaptive(minSize = 156.dp) else GridCells.Fixed(1),
            modifier = Modifier.fillMaxSize(),
            contentPadding = resolvedPadding,
            horizontalArrangement = Arrangement.spacedBy(if (isGrid) 12.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(if (isGrid) 12.dp else 0.dp),
        ) {
            item(key = "playlist_large_title", span = { GridItemSpan(maxLineSpan) }) {
                GyroLargePageHeader(
                    title = stringResource(R.string.home_tab_playlist),
                    collapseProgressProvider = collapseProgressProvider,
                    horizontalPadding = if (isGrid) 0.dp else 16.dp,
                )
            }
            when {
                favoritesState.isLoading -> {
                    item(key = "playlist_loading", span = { GridItemSpan(maxLineSpan) }) {
                        GyroLoadingState()
                    }
                }
                favoritesState.children.isEmpty() -> {
                    item(key = "playlist_empty", span = { GridItemSpan(maxLineSpan) }) {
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
                else -> {
                    item(key = "playlist_header", span = { GridItemSpan(maxLineSpan) }) {
                        if (isSelectionMode) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = if (isGrid) 0.dp else 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = { selectedIds = emptySet() }) {
                                        Icon(
                                            imageVector = GyroIcons.Close,
                                            contentDescription = stringResource(R.string.action_cancel),
                                            tint = GyroColors.TextPrimary,
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.downloads_selected_fmt, selectedNodes.size),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = GyroColors.TextPrimary,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        selectedIds = if (allSelected) {
                                            emptySet()
                                        } else {
                                            displayedNodes.map { it.id }.toSet()
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = GyroIcons.Check,
                                        contentDescription = stringResource(
                                            if (allSelected) R.string.downloads_select_none else R.string.downloads_select_all,
                                        ),
                                        tint = if (allSelected) GyroColors.Primary else GyroColors.TextPrimary,
                                    )
                                }
                            }
                        } else {
                            PlaylistSortToolbar(
                                itemCount = displayedNodes.size,
                                sortOrder = sortOrder,
                                onSelectSortOrder = onSelectSortOrder,
                                viewMode = viewMode,
                                onSelectViewMode = onSelectViewMode,
                                showItemCountOption = displayedNodes.any { it.isFolder },
                                horizontalPadding = if (isGrid) 0.dp else 16.dp,
                            )
                        }
                    }

                    items(
                        items = displayedNodes,
                        key = { node -> "playlist:${node.id}" },
                    ) { node ->
                        if (isGrid) {
                            if (node.isFolder) {
                                val childCount = favoritesState.childCounts[node.id] ?: 0
                                FavoriteFolderGridCard(
                                    node = node,
                                    childCount = childCount,
                                    selected = node.id in selectedIds,
                                    selectionMode = isSelectionMode,
                                    onClick = {
                                        if (isSelectionMode) {
                                            toggleSelection(node.id)
                                        } else {
                                            onOpenCollection(node.id, node.title)
                                        }
                                    },
                                    onLongClick = {
                                        if (isSelectionMode) toggleSelection(node.id) else selectedIds = setOf(node.id)
                                    },
                                )
                            } else {
                                val siblingsForNode = displayedNodes
                                FavoriteItemGridCard(
                                    node = node,
                                    selected = node.id in selectedIds,
                                    selectionMode = isSelectionMode,
                                    onClick = {
                                        if (isSelectionMode) {
                                            toggleSelection(node.id)
                                        } else {
                                            playFavoriteItem(
                                                node = node,
                                                onPlayVideo = onPlayVideo,
                                                onOpenUri = onOpenUri,
                                                onOpenRemoteBrowser = onOpenRemoteBrowser,
                                                siblings = siblingsForNode,
                                            )
                                        }
                                    },
                                    onLongClick = {
                                        if (isSelectionMode) toggleSelection(node.id) else selectedIds = setOf(node.id)
                                    },
                                    onMoreClick = { actionTargetNode = node },
                                )
                            }
                        } else if (node.isFolder) {
                            val childCount = favoritesState.childCounts[node.id] ?: 0
                            val isSelected = node.id in selectedIds
                            MediaFolderRow(
                                name = node.title,
                                subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
                                onClick = {
                                    if (isSelectionMode) {
                                        toggleSelection(node.id)
                                    } else {
                                        onOpenCollection(node.id, node.title)
                                    }
                                },
                                onLongClick = {
                                    if (isSelectionMode) toggleSelection(node.id) else selectedIds = setOf(node.id)
                                },
                                showDivider = false,
                                showChevron = !isSelectionMode,
                                leading = {
                                    Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = GyroIcons.PlaylistPlay,
                                            contentDescription = null,
                                            tint = GyroColors.Primary,
                                            modifier = Modifier.size(30.dp),
                                        )
                                        if (isSelectionMode) {
                                            SelectionCheckBadge(
                                                selected = isSelected,
                                                modifier = Modifier.align(Alignment.TopEnd),
                                            )
                                        }
                                    }
                                },
                            )
                        } else {
                            val siblingsForNode = displayedNodes
                            FavoriteItemRow(
                                node = node,
                                selected = node.id in selectedIds,
                                selectionMode = isSelectionMode,
                                onClick = {
                                    if (isSelectionMode) {
                                        toggleSelection(node.id)
                                    } else {
                                        playFavoriteItem(
                                            node = node,
                                            onPlayVideo = onPlayVideo,
                                            onOpenUri = onOpenUri,
                                            onOpenRemoteBrowser = onOpenRemoteBrowser,
                                            siblings = siblingsForNode,
                                        )
                                    }
                                },
                                onLongClick = {
                                    if (isSelectionMode) toggleSelection(node.id) else selectedIds = setOf(node.id)
                                },
                                onMoreClick = { actionTargetNode = node },
                                showDivider = false,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = isSelectionMode,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            CollectionFloatingEditBar(
                selectedCount = selectedNodes.size,
                canDownload = false,
                onMove = {
                    moveTargetIds = selectedNodes.map { it.id }
                },
                onDownload = null,
                onRename = {
                    selectedNodes.singleOrNull()?.let { renameTargetNode = it }
                },
                onDelete = {
                    deleteTargetNodes = selectedNodes
                },
            )
        }
    }

    if (showCreatePlaylistDialog || createThenMoveTarget != null || createThenMoveIds != null) {
        val duplicateError = stringResource(R.string.playlist_duplicate_name_error)
        NameInputDialog(
            title = stringResource(R.string.playlist_new),
            hint = stringResource(R.string.playlist_new_hint),
            validate = { candidate ->
                val exists = favoritesState.children.any {
                    it.isFolder && it.title.equals(candidate, ignoreCase = true)
                }
                if (exists) duplicateError else null
            },
            onConfirm = { title ->
                onDismissCreatePlaylistDialog()
                val moveAfterCreate = createThenMoveTarget
                val moveIdsAfterCreate = createThenMoveIds
                createThenMoveTarget = null
                createThenMoveIds = null
                favoritesViewModel?.createFolder(title) { created ->
                    moveAfterCreate?.let { favoritesViewModel.move(it.id, created.id) }
                    moveIdsAfterCreate?.let {
                        favoritesViewModel.moveNodes(it, created.id)
                        selectedIds = emptySet()
                    }
                }
            },
            onDismiss = {
                onDismissCreatePlaylistDialog()
                createThenMoveTarget = null
                createThenMoveIds = null
            },
        )
    }

    renameTargetNode?.let { node ->
        val duplicateError = stringResource(R.string.playlist_duplicate_name_error)
        NameInputDialog(
            title = stringResource(R.string.favorite_rename),
            hint = stringResource(R.string.playlist_new_hint),
            initialText = node.title,
            validate = if (node.isFolder) {
                { candidate ->
                    val exists = favoritesState.children.any {
                        it.isFolder && it.id != node.id && it.title.equals(candidate, ignoreCase = true)
                    }
                    if (exists) duplicateError else null
                }
            } else {
                null
            },
            onConfirm = { title ->
                renameTargetNode = null
                favoritesViewModel?.rename(node.id, title)
                selectedIds = emptySet()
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

    moveTargetIds?.let { ids ->
        val candidateFolders = favoritesViewModel?.movableFoldersFor(ids, favoritesState.allFolders).orEmpty()
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_move_to),
            options = buildList {
                add(GyroOptionItem(title = stringResource(R.string.home_tab_playlist)))
                candidateFolders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title))
                }
                add(GyroOptionItem(title = "＋ " + stringResource(R.string.playlist_new)))
            },
            onSelect = { index ->
                moveTargetIds = null
                when {
                    index < 1 + candidateFolders.size -> {
                        val newParent = if (index == 0) null else candidateFolders[index - 1].id
                        favoritesViewModel?.moveNodes(ids, newParent)
                        selectedIds = emptySet()
                    }
                    else -> createThenMoveIds = ids
                }
            },
            onDismiss = { moveTargetIds = null },
        )
    }

    deleteTargetNodes?.let { targets ->
        val singleFolder = targets.singleOrNull()?.takeIf { it.isFolder }
        val message = if (singleFolder != null) {
            stringResource(R.string.favorite_remove_folder_confirm, singleFolder.title)
        } else {
            stringResource(R.string.playlist_remove_selected_confirm_fmt, targets.size)
        }
        GyroConfirmDialog(
            title = stringResource(R.string.favorite_remove),
            message = message,
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                deleteTargetNodes = null
                favoritesViewModel?.deleteNodes(targets.map { it.id })
                selectedIds = emptySet()
            },
            onDismiss = { deleteTargetNodes = null },
            isDestructive = true,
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
