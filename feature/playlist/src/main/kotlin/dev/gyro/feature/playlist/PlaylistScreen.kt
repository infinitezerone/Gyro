package dev.gyro.feature.playlist

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.selection.GyroAnimatedFloatingSelectionBar
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroLargePageHeader
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.selection.GyroSelectionActionItem
import dev.gyro.core.designsystem.component.selection.GyroSelectionCheckBadge
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FavoriteItemRow
import dev.gyro.core.ui.isDirectoryShortcut
import dev.gyro.core.ui.playFavoriteItem

@Stable
class PlaylistSelectionState {
    var isSelectionMode by mutableStateOf(false)
        private set
    var selectedIds by mutableStateOf(emptySet<String>())
        private set
    private var allVisibleIds by mutableStateOf(emptyList<String>())

    val selectedCount: Int
        get() = selectedIds.size

    val allSelected: Boolean
        get() = allVisibleIds.isNotEmpty() && allVisibleIds.all { it in selectedIds }

    fun enter(initialId: String? = null) {
        isSelectionMode = true
        selectedIds = if (initialId != null) setOf(initialId) else emptySet()
    }

    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun toggleSelectAll() {
        selectedIds = if (allSelected) emptySet() else allVisibleIds.toSet()
    }

    fun clear() {
        isSelectionMode = false
        selectedIds = emptySet()
    }

    internal fun syncVisibleIds(visibleIds: List<String>) {
        allVisibleIds = visibleIds
        if (visibleIds.isEmpty()) {
            if (isSelectionMode) clear()
        } else {
            val validSet = visibleIds.toSet()
            val filtered = selectedIds.intersect(validSet)
            if (filtered.size != selectedIds.size) {
                selectedIds = filtered
            }
        }
    }
}

@Composable
fun PlaylistScreen(
    favoritesState: FavoritesUiState,
    favoritesViewModel: FavoritesViewModel?,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    localM3uFiles: List<LocalM3uFile> = emptyList(),
    hasLocalM3uPermission: Boolean = true,
    onRequestLocalM3uPermission: () -> Unit = {},
    onPlayLocalM3u: (LocalM3uFile) -> Unit = {},
    onImportLocalM3u: (LocalM3uFile) -> Unit = {},
    onDeleteLocalM3u: (LocalM3uFile) -> Unit = {},
    onOpenCollection: (folderId: String, title: String) -> Unit = { _, _ -> },
    onShowMessage: (String) -> Unit = {},
    showCreatePlaylistDialog: Boolean = false,
    onOpenCreatePlaylistDialog: () -> Unit = {},
    onDismissCreatePlaylistDialog: () -> Unit = {},
    gridState: LazyGridState = rememberLazyGridState(),
    listState: LazyGridState = rememberLazyGridState(),
    collapseProgressProvider: () -> Float = { 0f },
    selectionState: PlaylistSelectionState = remember { PlaylistSelectionState() },
) {
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var createThenMoveIds by remember { mutableStateOf<List<String>?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetM3u by remember { mutableStateOf<LocalM3uFile?>(null) }
    var deleteTargetM3u by remember { mutableStateOf<LocalM3uFile?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetIds by remember { mutableStateOf<List<String>?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNodes by remember { mutableStateOf<List<FavoriteNode>?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    val isSelectionMode = selectionState.isSelectionMode
    val selectedIds = selectionState.selectedIds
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

    val localM3uById = remember(localM3uFiles) {
        localM3uFiles.associateBy { localM3uFolderId(it.uriString) }
    }
    val combinedNodes = remember(favoritesState.children, localM3uFiles) {
        val m3uNodes = localM3uFiles.map { file ->
            FavoriteNode(
                id = localM3uFolderId(file.uriString),
                parentId = null,
                isFolder = true,
                title = file.title,
                targetUri = file.uriString,
                createdAtEpochMs = file.dateModified * 1000L,
            )
        }
        favoritesState.children + m3uNodes
    }
    val combinedChildCounts = remember(favoritesState.childCounts, localM3uFiles) {
        buildMap {
            putAll(favoritesState.childCounts)
            localM3uFiles.forEach { file ->
                put(localM3uFolderId(file.uriString), file.itemCount)
            }
        }
    }
    val displayedNodes = remember(
        combinedNodes,
        combinedChildCounts,
        sortOrder,
    ) {
        sortFavoriteNodes(combinedNodes, combinedChildCounts, sortOrder)
    }
    val selectedNodes = remember(favoritesState.children, selectedIds) {
        favoritesState.children.filter { it.id in selectedIds }
    }
    val showSelectionBar = isSelectionMode && selectedNodes.isNotEmpty()

    LaunchedEffect(favoritesState.children) {
        selectionState.syncVisibleIds(favoritesState.children.map { it.id })
    }
    BackHandler(enabled = isSelectionMode) {
        selectionState.clear()
    }

    val layoutDirection = LocalLayoutDirection.current
    val viewModeMotion = rememberViewModeMotionSpecs()

    Box(modifier = modifier.fillMaxSize()) {
        @OptIn(ExperimentalSharedTransitionApi::class)
        SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = viewMode,
            transitionSpec = { viewModeSharedContentTransform() },
            label = "home_playlist_view_mode",
        ) { targetMode ->
            val targetIsGrid = targetMode == PlaylistViewMode.GRID
            val resolvedPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + if (targetIsGrid) 16.dp else 0.dp,
                top = contentPadding.calculateTopPadding(),
                end = contentPadding.calculateEndPadding(layoutDirection) + if (targetIsGrid) 16.dp else 0.dp,
                bottom = contentPadding.calculateBottomPadding() + if (showSelectionBar) 96.dp else 0.dp,
            )
            val headerInsetModifier = if (targetIsGrid) Modifier else Modifier.padding(horizontal = 16.dp)

            LazyVerticalGrid(
                state = if (targetIsGrid) gridState else listState,
                columns = if (targetIsGrid) GridCells.Adaptive(minSize = 152.dp) else GridCells.Fixed(1),
                modifier = Modifier.fillMaxSize(),
                contentPadding = resolvedPadding,
                horizontalArrangement = Arrangement.spacedBy(if (targetIsGrid) 14.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "playlist_large_title", span = { GridItemSpan(maxLineSpan) }) {
                    val largeTitle = when {
                        !isSelectionMode -> stringResource(R.string.home_tab_playlist)
                        selectedNodes.isEmpty() -> stringResource(R.string.action_select)
                        else -> stringResource(R.string.downloads_selected_fmt, selectedNodes.size)
                    }
                    GyroLargePageHeader(
                        title = largeTitle,
                        collapseProgressProvider = collapseProgressProvider,
                        horizontalPadding = 0.dp,
                        modifier = headerInsetModifier.sharedElement(
                            sharedContentState = rememberSharedContentState(key = "playlist_header"),
                            animatedVisibilityScope = this@AnimatedContent,
                        ),
                    )
                }
            when {
                favoritesState.isLoading -> {
                    item(key = "playlist_loading", span = { GridItemSpan(maxLineSpan) }) {
                        GyroLoadingState()
                    }
                }
                favoritesState.children.isEmpty() && localM3uFiles.isEmpty() -> {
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
                                if (!hasLocalM3uPermission) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    GyroButton(
                                        text = stringResource(R.string.playlist_scan_local_m3u),
                                        onClick = onRequestLocalM3uPermission,
                                        icon = GyroIcons.FolderOpen,
                                    )
                                }
                            },
                        )
                    }
                }
                else -> {
                    item(key = "playlist_header", span = { GridItemSpan(maxLineSpan) }) {
                        PlaylistSortToolbar(
                            itemCount = displayedNodes.size,
                            sortOrder = sortOrder,
                            onSelectSortOrder = onSelectSortOrder,
                            viewMode = viewMode,
                            onSelectViewMode = onSelectViewMode,
                            showItemCountOption = displayedNodes.any { it.isFolder },
                            horizontalPadding = 0.dp,
                            onEnterSelection = { selectionState.enter() },
                            showControls = !isSelectionMode,
                            modifier = headerInsetModifier.sharedElement(
                                sharedContentState = rememberSharedContentState(key = "playlist_toolbar"),
                                animatedVisibilityScope = this@AnimatedContent,
                            ),
                        )
                    }

                    items(
                        items = displayedNodes,
                        key = { node -> "playlist:${node.id}" },
                    ) { node ->
                        val localM3uFile = localM3uById[node.id]
                        if (targetIsGrid) {
                            if (node.isFolder) {
                                val childCount = combinedChildCounts[node.id] ?: 0
                                val baseSubtitle = stringResource(R.string.playlist_item_count_fmt, childCount)
                                val subtitle = if (localM3uFile != null) {
                                    "$baseSubtitle · ${stringResource(R.string.playlist_local_m3u_section)}"
                                } else {
                                    baseSubtitle
                                }
                                val sharedIconModifier = Modifier.sharedBounds(
                                    sharedContentState = rememberSharedContentState(
                                        key = "playlist_folder:${node.id}",
                                    ),
                                    animatedVisibilityScope = this@AnimatedContent,
                                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                        contentScale = ContentScale.Fit,
                                        alignment = Alignment.Center,
                                    ),
                                )
                                FavoriteFolderGridCard(
                                    node = node,
                                    childCount = childCount,
                                    subtitleOverride = subtitle,
                                    iconModifier = sharedIconModifier,
                                    selected = localM3uFile == null && node.id in selectedIds,
                                    selectionMode = isSelectionMode && localM3uFile == null,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                                    onClick = {
                                        if (isSelectionMode) {
                                            if (localM3uFile == null) selectionState.toggle(node.id)
                                        } else {
                                            onOpenCollection(node.id, node.title)
                                        }
                                    },
                                    onLongClick = {
                                        if (localM3uFile != null) {
                                            if (!isSelectionMode) actionTargetM3u = localM3uFile
                                        } else if (!isSelectionMode) {
                                            selectionState.enter(node.id)
                                        } else {
                                            selectionState.toggle(node.id)
                                        }
                                    },
                                )
                            } else {
                                val siblingsForNode = displayedNodes
                                val sharedThumbModifier = Modifier.sharedElement(
                                    sharedContentState = rememberSharedContentState(
                                        key = "playlist_thumb:${node.id}",
                                    ),
                                    animatedVisibilityScope = this@AnimatedContent,
                                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                )
                                FavoriteItemGridCard(
                                    node = node,
                                    thumbnailModifier = sharedThumbModifier,
                                    selected = node.id in selectedIds,
                                    selectionMode = isSelectionMode,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectionState.toggle(node.id)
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
                                        if (!isSelectionMode) {
                                            selectionState.enter(node.id)
                                        } else {
                                            selectionState.toggle(node.id)
                                        }
                                    },
                                    onMoreClick = { actionTargetNode = node },
                                )
                            }
                        } else if (node.isFolder) {
                            val childCount = combinedChildCounts[node.id] ?: 0
                            val baseSubtitle = stringResource(R.string.playlist_item_count_fmt, childCount)
                            val subtitle = if (localM3uFile != null) {
                                "$baseSubtitle · ${stringResource(R.string.playlist_local_m3u_section)}"
                            } else {
                                baseSubtitle
                            }
                            val isSelected = localM3uFile == null && node.id in selectedIds
                            val sharedIconModifier = Modifier.sharedBounds(
                                sharedContentState = rememberSharedContentState(
                                    key = "playlist_folder:${node.id}",
                                ),
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                    contentScale = ContentScale.Fit,
                                    alignment = Alignment.Center,
                                ),
                            )
                            MediaFolderRow(
                                name = node.title,
                                subtitle = subtitle,
                                onClick = {
                                    if (isSelectionMode) {
                                        if (localM3uFile == null) selectionState.toggle(node.id)
                                    } else {
                                        onOpenCollection(node.id, node.title)
                                    }
                                },
                                onLongClick = {
                                    if (localM3uFile != null) {
                                        if (!isSelectionMode) actionTargetM3u = localM3uFile
                                    } else if (!isSelectionMode) {
                                        selectionState.enter(node.id)
                                    } else {
                                        selectionState.toggle(node.id)
                                    }
                                },
                                showDivider = false,
                                showChevron = !isSelectionMode,
                                iconModifier = sharedIconModifier,
                                leading = {
                                    Icon(
                                        imageVector = GyroIcons.PlaylistPlay,
                                        contentDescription = null,
                                        tint = GyroColors.Primary,
                                        modifier = Modifier.size(30.dp),
                                    )
                                },
                                trailing = if (isSelectionMode && localM3uFile == null) {
                                    {
                                        GyroSelectionCheckBadge(
                                            selected = isSelected,
                                            onThumbnail = false,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        } else {
                            val siblingsForNode = displayedNodes
                            val sharedThumbModifier = Modifier.sharedElement(
                                sharedContentState = rememberSharedContentState(
                                    key = "playlist_thumb:${node.id}",
                                ),
                                animatedVisibilityScope = this@AnimatedContent,
                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                            )
                            FavoriteItemRow(
                                node = node,
                                thumbnailModifier = sharedThumbModifier,
                                selected = node.id in selectedIds,
                                selectionMode = isSelectionMode,
                                onClick = {
                                    if (isSelectionMode) {
                                        selectionState.toggle(node.id)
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
                                    if (!isSelectionMode) {
                                        selectionState.enter(node.id)
                                    } else {
                                        selectionState.toggle(node.id)
                                    }
                                },
                                onMoreClick = { actionTargetNode = node },
                                showDivider = false,
                            )
                        }
                    }

                    if (!hasLocalM3uPermission && localM3uFiles.isEmpty() && !isSelectionMode) {
                        item(key = "local_m3u_permission_prompt", span = { GridItemSpan(maxLineSpan) }) {
                            MediaFolderRow(
                                name = stringResource(R.string.playlist_scan_local_m3u),
                                subtitle = stringResource(R.string.playlist_scan_local_m3u_desc),
                                onClick = onRequestLocalM3uPermission,
                                showDivider = false,
                                showChevron = true,
                                leading = {
                                    Icon(
                                        imageVector = GyroIcons.FolderOpen,
                                        contentDescription = null,
                                        tint = GyroColors.Primary,
                                        modifier = Modifier.size(28.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
        }
        }

        val moveLabel = stringResource(R.string.favorite_move_to)
        val renameLabel = stringResource(R.string.favorite_rename)
        val deleteLabel = stringResource(R.string.favorite_remove)
        val selectionActions = if (showSelectionBar) {
            buildList {
                add(
                    GyroSelectionActionItem(
                        icon = GyroIcons.DriveFileMove,
                        label = moveLabel,
                        onClick = {
                            moveTargetIds = selectedNodes.map { it.id }
                        },
                    ),
                )
                if (selectedNodes.size == 1) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Edit,
                            label = renameLabel,
                            onClick = {
                                selectedNodes.singleOrNull()?.let { renameTargetNode = it }
                            },
                        ),
                    )
                }
                add(
                    GyroSelectionActionItem(
                        icon = GyroIcons.Delete,
                        label = deleteLabel,
                        isDestructive = true,
                        onClick = {
                            deleteTargetNodes = selectedNodes
                        },
                    ),
                )
            }
        } else {
            emptyList()
        }

        GyroAnimatedFloatingSelectionBar(
            visible = showSelectionBar,
            actions = selectionActions,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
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
                        selectionState.clear()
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
                selectionState.clear()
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
                        icon = GyroIcons.DriveFileMove,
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
                        selectionState.clear()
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
                selectionState.clear()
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

    actionTargetM3u?.let { file ->
        MediaActionBottomSheet(
            title = file.title,
            subtitle = "${file.folderName} · ${file.displayName}",
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.action_play),
                    icon = GyroIcons.Play,
                    onClick = {
                        actionTargetM3u = null
                        onPlayLocalM3u(file)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_save_to_collection),
                    icon = GyroIcons.Add,
                    onClick = {
                        actionTargetM3u = null
                        onImportLocalM3u(file)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.playlist_local_m3u_delete_action),
                    icon = GyroIcons.Delete,
                    onClick = {
                        actionTargetM3u = null
                        deleteTargetM3u = file
                    },
                    isDestructive = true,
                ),
            ),
            onDismiss = { actionTargetM3u = null },
        )
    }

    deleteTargetM3u?.let { file ->
        GyroConfirmDialog(
            title = stringResource(R.string.playlist_local_m3u_delete_title),
            message = stringResource(R.string.playlist_local_m3u_delete_confirm_fmt, file.displayName),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = {
                deleteTargetM3u = null
                onDeleteLocalM3u(file)
            },
            onDismiss = { deleteTargetM3u = null },
            isDestructive = true,
        )
    }
}
