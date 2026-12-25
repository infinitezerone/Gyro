package dev.gyro.feature.playlist

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.showTransient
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
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FavoriteItemRow
import dev.gyro.core.ui.isDirectoryShortcut
import dev.gyro.core.ui.playFavoriteItem

@Composable
fun CollectionDetailScreen(
    onBack: () -> Unit,
    onOpenCollection: (folderId: String, title: String) -> Unit,
    onPlayVideo: (item: VideoMediaItem, currentList: List<VideoMediaItem>) -> Unit,
    onOpenUri: (Uri) -> Unit,
    onOpenRemoteBrowser: (sourceId: String, initialPath: String?) -> Unit,
    viewModel: CollectionDetailViewModel,
    modifier: Modifier = Modifier,
    onOpenDownloads: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()

    var showCreateDialog by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var showAddLinkDialog by remember { mutableStateOf(false) }
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var pendingBatchDownload by remember { mutableStateOf<Pair<List<FavoriteNode>, Int>?>(null) }

    val sortedChildren = remember(state.children, state.childCounts, sortOrder) {
        sortFavoriteNodes(state.children, state.childCounts, sortOrder)
    }
    val downloadableChildren = remember(state.children) {
        state.children.filter { viewModel.canDownload(it) }
    }

    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val downloadQueuedMessage = stringResource(R.string.download_queued_message)
    val viewDownloadsShort = stringResource(R.string.downloads_action_view_short)
    val allSkippedMessage = stringResource(R.string.downloads_batch_all_skipped)

    LaunchedEffect(viewModel, onOpenDownloads) {
        viewModel.events.collect { event ->
            when (event) {
                is CollectionDetailEvent.ShowMessage -> snackbarHostState.showTransient(event.message)
                is CollectionDetailEvent.DownloadsQueued -> {
                    val msg = if (event.count == 1) {
                        downloadQueuedMessage
                    } else {
                        resources.getString(R.string.downloads_batch_queued_fmt, event.count)
                    }
                    val result = snackbarHostState.showTransient(
                        message = msg,
                        actionLabel = viewDownloadsShort,
                    )
                    if (result == SnackbarResult.ActionPerformed) onOpenDownloads()
                }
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
        topBar = {
            GyroFloatingTopBar(
                title = state.title,
                onBack = onBack,
                actions = {
                    if (downloadableChildren.isNotEmpty()) {
                        GyroFloatingTopBarActionButton(
                            onClick = {
                                val candidates = downloadableChildren.filter { node ->
                                    val st = state.downloadStatusByUri[node.targetUri]
                                    st != DownloadStatus.COMPLETED &&
                                        st != DownloadStatus.QUEUED &&
                                        st != DownloadStatus.DOWNLOADING
                                }
                                val skipped = downloadableChildren.size - candidates.size
                                when {
                                    candidates.isEmpty() -> scope.launch {
                                        snackbarHostState.showTransient(allSkippedMessage)
                                    }
                                    candidates.size == 1 -> viewModel.downloadAll(candidates)
                                    else -> pendingBatchDownload = candidates to skipped
                                }
                            },
                            icon = GyroIcons.ArrowDownward,
                            contentDescription = stringResource(R.string.downloads_action_download_all_videos),
                        )
                    }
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
            val isGrid = viewMode == PlaylistViewMode.GRID
            val layoutDirection = LocalLayoutDirection.current
            val resolvedPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
                top = contentPadding.calculateTopPadding(),
                end = contentPadding.calculateEndPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
                bottom = contentPadding.calculateBottomPadding(),
            )
            LazyVerticalGrid(
                columns = if (isGrid) GridCells.Adaptive(minSize = 152.dp) else GridCells.Fixed(1),
                modifier = Modifier.fillMaxSize(),
                contentPadding = resolvedPadding,
                horizontalArrangement = Arrangement.spacedBy(if (isGrid) 12.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(if (isGrid) 14.dp else 0.dp),
            ) {
                when {
                    state.isLoading -> {
                        item(key = "collection_loading", span = { GridItemSpan(maxLineSpan) }) {
                            GyroLoadingState()
                        }
                    }
                    state.children.isEmpty() -> {
                        item(key = "collection_empty", span = { GridItemSpan(maxLineSpan) }) {
                            GyroEmptyState(
                                icon = GyroIcons.FolderOpen,
                                title = stringResource(R.string.playlist_folder_empty_title),
                                description = stringResource(R.string.playlist_folder_empty_desc),
                            )
                        }
                    }
                    else -> {
                        item(key = "collection_sort_header", span = { GridItemSpan(maxLineSpan) }) {
                            PlaylistSortToolbar(
                                itemCount = sortedChildren.size,
                                sortOrder = sortOrder,
                                onSelectSortOrder = viewModel::setSortOrder,
                                viewMode = viewMode,
                                onSelectViewMode = viewModel::setViewMode,
                                showItemCountOption = sortedChildren.any { it.isFolder },
                                horizontalPadding = if (isGrid) 0.dp else 16.dp,
                            )
                        }
                        items(
                            items = sortedChildren,
                            key = { node -> "collection:${node.id}" },
                        ) { node ->
                            if (isGrid) {
                                if (node.isFolder) {
                                    val childCount = state.childCounts[node.id] ?: 0
                                    FavoriteFolderGridCard(
                                        node = node,
                                        childCount = childCount,
                                        onClick = { onOpenCollection(node.id, node.title) },
                                        onLongClick = { actionTargetNode = node },
                                    )
                                } else {
                                    val offlineBadge = when (state.downloadStatusByUri[node.targetUri]) {
                                        dev.gyro.core.model.DownloadStatus.COMPLETED ->
                                            stringResource(R.string.downloads_badge_offline)
                                        dev.gyro.core.model.DownloadStatus.QUEUED,
                                        dev.gyro.core.model.DownloadStatus.DOWNLOADING,
                                        -> stringResource(R.string.downloads_badge_downloading)
                                        else -> null
                                    }
                                    FavoriteItemGridCard(
                                        node = node,
                                        accentBadge = offlineBadge,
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
                                    )
                                }
                            } else if (node.isFolder) {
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
                                val offlineBadge = when (state.downloadStatusByUri[node.targetUri]) {
                                    dev.gyro.core.model.DownloadStatus.COMPLETED ->
                                        stringResource(R.string.downloads_badge_offline)
                                    dev.gyro.core.model.DownloadStatus.QUEUED,
                                    dev.gyro.core.model.DownloadStatus.DOWNLOADING,
                                    -> stringResource(R.string.downloads_badge_downloading)
                                    else -> null
                                }
                                FavoriteItemRow(
                                    node = node,
                                    accentBadge = offlineBadge,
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
        },
    )

    if (showCreateDialog || createThenMoveTarget != null) {
        val duplicateError = stringResource(R.string.playlist_duplicate_name_error)
        NameInputDialog(
            title = stringResource(R.string.playlist_new),
            hint = stringResource(R.string.playlist_new_hint),
            validate = { candidate ->
                val exists = state.children.any {
                    it.isFolder && it.title.equals(candidate, ignoreCase = true)
                }
                if (exists) duplicateError else null
            },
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
        val duplicateError = stringResource(R.string.playlist_duplicate_name_error)
        NameInputDialog(
            title = stringResource(R.string.favorite_rename),
            hint = stringResource(R.string.playlist_new_hint),
            initialText = node.title,
            validate = if (node.isFolder) {
                { candidate ->
                    val exists = state.children.any {
                        it.isFolder && it.id != node.id && it.title.equals(candidate, ignoreCase = true)
                    }
                    if (exists) duplicateError else null
                }
            } else {
                null
            },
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
                val dlStatus = state.downloadStatusByUri[node.targetUri]
                val alreadyInDownloads = dlStatus == DownloadStatus.COMPLETED ||
                    dlStatus == DownloadStatus.QUEUED ||
                    dlStatus == DownloadStatus.DOWNLOADING
                if (alreadyInDownloads) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.downloads_action_view),
                            icon = GyroIcons.ArrowDownward,
                            onClick = {
                                actionTargetNode = null
                                onOpenDownloads()
                            },
                        ),
                    )
                } else if (viewModel.canDownload(node)) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.download_action),
                            icon = GyroIcons.ArrowDownward,
                            onClick = {
                                actionTargetNode = null
                                viewModel.download(node)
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
            offlineLocalPath = state.completedLocalPathByUri[node.targetUri],
            onDismiss = { detailTargetNode = null },
        )
    }

    pendingBatchDownload?.let { (candidates, skipped) ->
        val baseMessage = stringResource(R.string.downloads_batch_confirm_msg_fmt, candidates.size)
        val message = if (skipped > 0) {
            baseMessage + "\n" + stringResource(R.string.downloads_batch_confirm_skipped_fmt, skipped)
        } else {
            baseMessage
        }
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_batch_confirm_title),
            message = message,
            confirmText = stringResource(R.string.download_action),
            onConfirm = {
                pendingBatchDownload = null
                viewModel.downloadAll(candidates)
            },
            onDismiss = { pendingBatchDownload = null },
        )
    }
}
