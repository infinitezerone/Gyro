package dev.gyro.feature.playlist

import android.net.Uri
import android.text.format.Formatter
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.rememberNotificationPermissionRequester
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.selection.GyroAnimatedFloatingSelectionBar
import dev.gyro.core.designsystem.component.selection.GyroAnimatedSelectionSearchTopBar
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenu
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.selection.GyroSelectionActionItem
import dev.gyro.core.designsystem.component.selection.GyroSelectionCheckBadge
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.StreamUrlParser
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
    onPlayOnline: (uri: Uri, title: String) -> Unit = { uri, _ -> onOpenUri(uri) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()

    var showCreateDialog by remember { mutableStateOf(false) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    var showAddLinkDialog by remember { mutableStateOf(false) }
    var createThenMoveTarget by remember { mutableStateOf<FavoriteNode?>(null) }
    var createThenMoveIds by remember { mutableStateOf<List<String>?>(null) }
    var renameTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var actionTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var moveTargetIds by remember { mutableStateOf<List<String>?>(null) }
    var deleteTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var deleteTargetNodes by remember { mutableStateOf<List<FavoriteNode>?>(null) }
    var detailTargetNode by remember { mutableStateOf<FavoriteNode?>(null) }
    var pendingBatchDownload by remember { mutableStateOf<Pair<List<FavoriteNode>, Int>?>(null) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchQueryState = rememberTextFieldState()
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(state.children.isEmpty()) {
        if (state.children.isEmpty()) {
            isSelectionMode = false
            selectedIds = emptySet()
        }
    }

    val sortedChildren = remember(state.children, state.childCounts, sortOrder) {
        sortFavoriteNodes(state.children, state.childCounts, sortOrder)
    }
    val query = searchQueryState.text.toString().trim()
    val displayedChildren = remember(sortedChildren, isSearching, query) {
        if (isSearching && query.isNotEmpty()) {
            sortedChildren.filter { it.title.contains(query, ignoreCase = true) }
        } else {
            sortedChildren
        }
    }
    val selectedNodes = remember(state.children, selectedIds) {
        state.children.filter { it.id in selectedIds }
    }
    val showSelectionBar = isSelectionMode && selectedNodes.isNotEmpty()
    val allSelected = displayedChildren.isNotEmpty() && displayedChildren.all { it.id in selectedIds }
    val canDownloadSelected = selectedNodes.any { viewModel.canDownload(it) }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    BackHandler(enabled = isSelectionMode || isSearching) {
        if (isSelectionMode) {
            isSelectionMode = false
            selectedIds = emptySet()
        } else {
            isSearching = false
            searchQueryState.clearText()
        }
    }

    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val notificationPermissionRequester = rememberNotificationPermissionRequester()
    val downloadQueuedMessage = stringResource(R.string.download_queued_message)
    val viewDownloadsShort = stringResource(R.string.downloads_action_view_short)
    val allSkippedMessage = stringResource(R.string.downloads_batch_all_skipped)

    LaunchedEffect(viewModel, onOpenDownloads) {
        viewModel.events.collect { event ->
            when (event) {
                is CollectionDetailEvent.ShowMessage -> snackbarHostState.showTransient(event.message)
                is CollectionDetailEvent.DownloadsQueued -> {
                    notificationPermissionRequester.requestIfNeeded()
                    val msg = when {
                        event.skippedUnsupported > 0 -> resources.getString(
                            R.string.download_hls_batch_result_fmt,
                            event.count,
                            event.skippedUnsupported,
                        )
                        event.count == 1 -> downloadQueuedMessage
                        else -> resources.getString(R.string.downloads_batch_queued_fmt, event.count)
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

    Box(modifier = modifier.fillMaxSize()) {
        GyroFloatingPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBarMode = GyroTopBarMode.Immersive,
            contentMaxWidth = if (viewMode == PlaylistViewMode.GRID) {
                GyroAdaptiveWidthDefaults.VideoGridMaxWidth
            } else {
                GyroAdaptiveWidthDefaults.MediaListMaxWidth
            },
            topBar = {
                CollectionDetailTopBar(
                    title = state.title,
                    hasChildren = state.children.isNotEmpty(),
                    isSelectionMode = isSelectionMode,
                    isSearching = isSearching,
                    selectedCount = selectedNodes.size,
                    allSelected = allSelected,
                    searchQueryState = searchQueryState,
                    onBack = onBack,
                    onClearSelection = {
                        isSelectionMode = false
                        selectedIds = emptySet()
                    },
                    onToggleSelectAll = {
                        selectedIds = if (allSelected) {
                            emptySet()
                        } else {
                            displayedChildren.map { it.id }.toSet()
                        }
                    },
                    onEnterSearch = { isSearching = true },
                    onExitSearch = {
                        isSearching = false
                        searchQueryState.clearText()
                    },
                    isLocalM3u = state.isLocalM3u,
                    onCreateFolder = { showCreateDialog = true },
                    onSaveLocalM3u = { viewModel.saveLocalM3uToCollection() },
                )
            },
            floatingActionButton = {
                if (!isSelectionMode && !isSearching && !state.isLocalM3u) {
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
                        GyroFloatingMenu(
                            expanded = addMenuExpanded,
                            onDismissRequest = { addMenuExpanded = false },
                        ) {
                            GyroFloatingMenuItem(
                                label = stringResource(R.string.collection_add_files),
                                onClick = {
                                    addMenuExpanded = false
                                    addFilesLauncher.launch(arrayOf("*/*"))
                                },
                            )
                            GyroFloatingMenuItem(
                                label = stringResource(R.string.collection_add_link),
                                onClick = {
                                    addMenuExpanded = false
                                    showAddLinkDialog = true
                                },
                            )
                        }
                    }
                }
            },
            content = { contentPadding ->
                val layoutDirection = LocalLayoutDirection.current
                val gridState = rememberLazyGridState()
                val listState = rememberLazyGridState()
                val viewModeMotion = rememberViewModeMotionSpecs()

                @OptIn(ExperimentalSharedTransitionApi::class)
                SharedTransitionLayout(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (isSearching) Modifier.imePadding() else Modifier),
                ) {
                    AnimatedContent(
                        targetState = viewMode,
                        transitionSpec = { viewModeSharedContentTransform() },
                        label = "collection_detail_view_mode",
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
                            horizontalArrangement = Arrangement.spacedBy(if (targetIsGrid) 12.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(if (targetIsGrid) 14.dp else 0.dp),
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
                                displayedChildren.isEmpty() -> {
                                    item(key = "collection_search_empty", span = { GridItemSpan(maxLineSpan) }) {
                                        GyroEmptyState(
                                            icon = GyroIcons.Search,
                                            title = stringResource(R.string.collection_empty_search_title),
                                        )
                                    }
                                }
                                else -> {
                                    if (!isSearching) {
                                        item(key = "collection_sort_header", span = { GridItemSpan(maxLineSpan) }) {
                                            PlaylistSortToolbar(
                                                itemCount = sortedChildren.size,
                                                sortOrder = sortOrder,
                                                onSelectSortOrder = viewModel::setSortOrder,
                                                viewMode = viewMode,
                                                onSelectViewMode = viewModel::setViewMode,
                                                showItemCountOption = sortedChildren.any { it.isFolder },
                                                horizontalPadding = 0.dp,
                                                onEnterSelection = {
                                                    isSelectionMode = true
                                                    selectedIds = emptySet()
                                                },
                                                showControls = !isSelectionMode,
                                                modifier = headerInsetModifier.sharedElement(
                                                    sharedContentState = rememberSharedContentState(key = "collection_toolbar"),
                                                    animatedVisibilityScope = this@AnimatedContent,
                                                ),
                                            )
                                        }
                                    }
                                    items(
                                        items = displayedChildren,
                                        key = { node -> "collection:${node.id}" },
                                    ) { node ->
                                        if (targetIsGrid) {
                                            if (node.isFolder) {
                                                val childCount = state.childCounts[node.id] ?: 0
                                                val sharedIconModifier = Modifier.sharedBounds(
                                                    sharedContentState = rememberSharedContentState(
                                                        key = "collection_folder:${node.id}",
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
                                                    iconModifier = sharedIconModifier,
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
                                                        if (!isSelectionMode) {
                                                            isSelectionMode = true
                                                            selectedIds = setOf(node.id)
                                                        } else {
                                                            toggleSelection(node.id)
                                                        }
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
                                                val sharedThumbModifier = Modifier.sharedElement(
                                                    sharedContentState = rememberSharedContentState(
                                                        key = "collection_thumb:${node.id}",
                                                    ),
                                                    animatedVisibilityScope = this@AnimatedContent,
                                                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                )
                                                FavoriteItemGridCard(
                                                    node = node,
                                                    thumbnailModifier = sharedThumbModifier,
                                                    accentBadge = offlineBadge,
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
                                                                siblings = sortedChildren,
                                                            )
                                                        }
                                                    },
                                                    onLongClick = {
                                                        if (!isSelectionMode) {
                                                            isSelectionMode = true
                                                            selectedIds = setOf(node.id)
                                                        } else {
                                                            toggleSelection(node.id)
                                                        }
                                                    },
                                                    onMoreClick = { actionTargetNode = node },
                                                )
                                            }
                                        } else if (node.isFolder) {
                                            val childCount = state.childCounts[node.id] ?: 0
                                            val isSelected = node.id in selectedIds
                                            val sharedIconModifier = Modifier.sharedBounds(
                                                sharedContentState = rememberSharedContentState(
                                                    key = "collection_folder:${node.id}",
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
                                                subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
                                                onClick = {
                                                    if (isSelectionMode) {
                                                        toggleSelection(node.id)
                                                    } else {
                                                        onOpenCollection(node.id, node.title)
                                                    }
                                                },
                                                onLongClick = {
                                                    if (!isSelectionMode) {
                                                        isSelectionMode = true
                                                        selectedIds = setOf(node.id)
                                                    } else {
                                                        toggleSelection(node.id)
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
                                                trailing = if (isSelectionMode) {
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
                                            val offlineBadge = when (state.downloadStatusByUri[node.targetUri]) {
                                                dev.gyro.core.model.DownloadStatus.COMPLETED ->
                                                    stringResource(R.string.downloads_badge_offline)
                                                dev.gyro.core.model.DownloadStatus.QUEUED,
                                                dev.gyro.core.model.DownloadStatus.DOWNLOADING,
                                                -> stringResource(R.string.downloads_badge_downloading)
                                                else -> null
                                            }
                                            val sharedThumbModifier = Modifier.sharedElement(
                                                sharedContentState = rememberSharedContentState(
                                                    key = "collection_thumb:${node.id}",
                                                ),
                                                animatedVisibilityScope = this@AnimatedContent,
                                                boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                            )
                                            FavoriteItemRow(
                                                node = node,
                                                thumbnailModifier = sharedThumbModifier,
                                                accentBadge = offlineBadge,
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
                                                            siblings = sortedChildren,
                                                        )
                                                    }
                                                },
                                                onLongClick = {
                                                    if (!isSelectionMode) {
                                                        isSelectionMode = true
                                                        selectedIds = setOf(node.id)
                                                    } else {
                                                        toggleSelection(node.id)
                                                    }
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
                }
            },
        )

        val moveLabel = stringResource(R.string.favorite_move_to)
        val downloadLabel = stringResource(R.string.download_action)
        val renameLabel = stringResource(R.string.favorite_rename)
        val deleteLabel = stringResource(R.string.favorite_remove)
        val selectionActions = if (showSelectionBar) {
            buildList {
                if (!state.isLocalM3u) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.DriveFileMove,
                            label = moveLabel,
                            onClick = { moveTargetIds = selectedNodes.map { it.id } },
                        ),
                    )
                }
                if (canDownloadSelected) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Download,
                            label = downloadLabel,
                            onClick = {
                                val downloadable = selectedNodes.filter { viewModel.canDownload(it) }
                                val candidates = downloadable.filter { node ->
                                    val st = state.downloadStatusByUri[node.targetUri]
                                    st != DownloadStatus.COMPLETED &&
                                        st != DownloadStatus.QUEUED &&
                                        st != DownloadStatus.DOWNLOADING
                                }
                                val skipped = downloadable.size - candidates.size
                                when {
                                    candidates.isEmpty() -> scope.launch {
                                        snackbarHostState.showTransient(allSkippedMessage)
                                    }
                                    candidates.size == 1 -> {
                                        viewModel.downloadAll(candidates)
                                        isSelectionMode = false
                                        selectedIds = emptySet()
                                    }
                                    else -> pendingBatchDownload = candidates to skipped
                                }
                            },
                        ),
                    )
                }
                if (!state.isLocalM3u && selectedNodes.size == 1) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Edit,
                            label = renameLabel,
                            onClick = { selectedNodes.singleOrNull()?.let { renameTargetNode = it } },
                        ),
                    )
                }
                if (!state.isLocalM3u) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Delete,
                            label = deleteLabel,
                            isDestructive = true,
                            onClick = { deleteTargetNodes = selectedNodes },
                        ),
                    )
                }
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

    if (showCreateDialog || createThenMoveTarget != null || createThenMoveIds != null) {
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
                val moveIdsAfterCreate = createThenMoveIds
                createThenMoveTarget = null
                createThenMoveIds = null
                viewModel.createFolder(title) { created ->
                    moveAfterCreate?.let { viewModel.move(it.id, created.id) }
                    moveIdsAfterCreate?.let {
                        viewModel.moveNodes(it, created.id)
                        isSelectionMode = false
                        selectedIds = emptySet()
                    }
                }
            },
            onDismiss = {
                showCreateDialog = false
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
                isSelectionMode = false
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
                if (!node.isFolder && !isDirectoryShortcut(node) && dlStatus == DownloadStatus.COMPLETED) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.downloads_action_play_online),
                            icon = GyroIcons.Cloud,
                            onClick = {
                                actionTargetNode = null
                                onPlayOnline(node.targetUri.toUri(), node.title)
                            },
                        ),
                    )
                }
                if (alreadyInDownloads) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.downloads_action_view),
                            icon = GyroIcons.Download,
                            onClick = {
                                actionTargetNode = null
                                onOpenDownloads()
                            },
                        ),
                    )
                    if (dlStatus == DownloadStatus.COMPLETED && StreamUrlParser.isHlsPlaylistUrl(node.targetUri)) {
                        add(
                            MediaActionItem(
                                label = stringResource(R.string.downloads_action_change_quality),
                                icon = GyroIcons.Tune,
                                onClick = {
                                    actionTargetNode = null
                                    viewModel.redownloadHls(node)
                                },
                            ),
                        )
                    }
                } else if (viewModel.canDownload(node)) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.download_action),
                            icon = GyroIcons.Download,
                            onClick = {
                                actionTargetNode = null
                                viewModel.download(node)
                            },
                        ),
                    )
                }
                if (!state.isLocalM3u) {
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
                }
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
                if (!state.isLocalM3u) {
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
                                    viewModel.delete(node.id)
                                }
                            },
                            isDestructive = true,
                        ),
                    )
                }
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

    moveTargetIds?.let { ids ->
        val candidateFolders = viewModel.movableFoldersFor(ids, state.allFolders)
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
                        viewModel.moveNodes(ids, newParent)
                        isSelectionMode = false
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
                viewModel.deleteNodes(targets.map { it.id })
                isSelectionMode = false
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
                isSelectionMode = false
                selectedIds = emptySet()
            },
            onDismiss = { pendingBatchDownload = null },
        )
    }

    val context = LocalContext.current
    when (val picker = state.hlsPicker) {
        is HlsQualityPickerState.Probing -> {
            GyroBottomSheet(
                title = stringResource(R.string.download_hls_quality_title),
                subtitle = picker.node.title,
                onDismissRequest = viewModel::dismissHlsPicker,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        color = GyroColors.Primary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.download_hls_probing),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                    )
                }
            }
        }
        is HlsQualityPickerState.Ready -> {
            val collapsed = remember(picker.variants) { collapseHlsDownloadVariants(picker.variants) }
            val hasExtra = collapsed.size < picker.variants.size
            var showAll by remember(picker.node.targetUri) { mutableStateOf(false) }
            val visibleVariants = if (showAll || !hasExtra) picker.variants else collapsed
            val options = buildList {
                visibleVariants.forEach { resolved ->
                    add(
                        GyroOptionItem(
                            title = formatHlsVariantTitle(resolved, resources),
                            subtitle = formatHlsVariantSubtitle(resolved, context, resources),
                        ),
                    )
                }
                if (hasExtra) {
                    add(
                        GyroOptionItem(
                            title = if (showAll) {
                                resources.getString(R.string.download_hls_hide_extra_bitrates)
                            } else {
                                resources.getString(R.string.download_hls_show_all_bitrates_fmt, picker.variants.size)
                            },
                        ),
                    )
                }
            }
            GyroOptionBottomSheet(
                title = stringResource(R.string.download_hls_quality_title),
                options = options,
                dismissOnSelect = false,
                onSelect = { index ->
                    if (hasExtra && index == visibleVariants.size) {
                        showAll = !showAll
                    } else {
                        visibleVariants.getOrNull(index)?.let(viewModel::selectHlsVariant)
                    }
                },
                onDismiss = viewModel::dismissHlsPicker,
            )
        }
        null -> Unit
    }
}

private fun collapseHlsDownloadVariants(variants: List<HlsResolvedVariant>): List<HlsResolvedVariant> {
    val seen = mutableSetOf<Triple<String, Int?, String?>>()
    return buildList {
        for (item in variants) {
            val res = item.variant.resolutionLabel
            if (res == null) {
                add(item)
                continue
            }
            val fps = item.variant.frameRate?.takeIf { it > 0.0 }?.let { kotlin.math.round(it).toInt() }
            if (seen.add(Triple(res, fps, item.variant.videoCodecLabel))) {
                add(item)
            }
        }
    }
}

@Composable
private fun CollectionDetailTopBar(
    title: String,
    hasChildren: Boolean,
    isSelectionMode: Boolean,
    isSearching: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    searchQueryState: androidx.compose.foundation.text.input.TextFieldState,
    onBack: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onEnterSearch: () -> Unit,
    onExitSearch: () -> Unit,
    isLocalM3u: Boolean,
    onCreateFolder: () -> Unit,
    onSaveLocalM3u: () -> Unit,
) {
    GyroAnimatedSelectionSearchTopBar(
        isSelectionMode = isSelectionMode,
        isSearching = isSearching,
        selectedCount = selectedCount,
        allSelected = allSelected,
        searchQueryState = searchQueryState,
        searchPlaceholder = stringResource(R.string.collection_search_hint),
        onBack = onBack,
        onClearSelection = onClearSelection,
        onToggleSelectAll = onToggleSelectAll,
        onExitSearch = onExitSearch,
        normalTitleContent = {
            Text(
                text = title,
                style = GyroTypography.TopBarTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        normalTrailingContent = { progress, scale, interactive ->
            if (hasChildren) {
                GyroFloatingTopBarActionButton(
                    onClick = { if (interactive) onEnterSearch() },
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                    tint = GyroColors.TextPrimary.copy(alpha = progress),
                    elevationProgress = progress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
            GyroFloatingTopBarActionButton(
                onClick = {
                    if (interactive) {
                        if (isLocalM3u) onSaveLocalM3u() else onCreateFolder()
                    }
                },
                icon = if (isLocalM3u) GyroIcons.Add else GyroIcons.CreateNewFolder,
                contentDescription = stringResource(
                    if (isLocalM3u) R.string.playlist_save_to_collection else R.string.playlist_new
                ),
                tint = GyroColors.TextPrimary.copy(alpha = progress),
                elevationProgress = progress,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
        },
    )
}

private fun formatHlsVariantTitle(
    resolved: HlsResolvedVariant,
    resources: android.content.res.Resources,
): String {
    resolved.variant.resolutionLabel?.let { return it }
    return formatHlsBitrate(resolved.variant.effectiveBandwidth, resources) ?: "HLS"
}

private fun formatHlsVariantSubtitle(
    resolved: HlsResolvedVariant,
    context: android.content.Context,
    resources: android.content.res.Resources,
): String? {
    val parts = buildList {
        resolved.estimatedBytes?.takeIf { it > 0L }?.let { bytes ->
            add(resources.getString(R.string.download_hls_approx_size_fmt, Formatter.formatShortFileSize(context, bytes)))
        }
        formatHlsBitrate(resolved.variant.effectiveBandwidth, resources)?.let(::add)
        resolved.variant.videoCodecLabel?.let(::add)
        resolved.variant.frameRate?.takeIf { it > 0.0 }?.let { fps ->
            val label = if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(java.util.Locale.US, "%.1f", fps)
            add(resources.getString(R.string.download_hls_fps_fmt, label))
        }
        resolved.audioLabel?.takeIf { it.isNotBlank() }?.let(::add)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatHlsBitrate(
    bitsPerSec: Long,
    resources: android.content.res.Resources,
): String? {
    if (bitsPerSec <= 0L) return null
    return if (bitsPerSec >= 1_000_000L) {
        resources.getString(R.string.download_hls_bitrate_mbps_fmt, bitsPerSec / 1_000_000.0)
    } else {
        resources.getString(R.string.download_hls_bitrate_kbps_fmt, (bitsPerSec / 1_000L).toInt())
    }
}
