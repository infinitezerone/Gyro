package dev.gyro.feature.downloads

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.FavoriteFolderOption
import dev.gyro.core.designsystem.component.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingSearchTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onPlay: (DownloadTask, List<DownloadTask>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val availableBytes by viewModel.availableBytes.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()

    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var actionTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var detailTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var favoriteTargets by remember { mutableStateOf<List<DownloadTask>?>(null) }
    var filter by rememberSaveable { mutableStateOf(DownloadsFilter.ALL) }
    var viewMode by rememberSaveable { mutableStateOf(DownloadsViewMode.LIST) }
    var sortField by rememberSaveable { mutableStateOf(DownloadsSortField.TIME) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchQueryState = rememberTextFieldState()
    var showMoreMenu by remember { mutableStateOf(false) }
    var showClearCompletedConfirm by remember { mutableStateOf(false) }
    var showClearWatchedConfirm by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }

    val query = searchQueryState.text.toString().trim()
    val filteredActive = if (filter == DownloadsFilter.COMPLETED) emptyList() else state.activeTasks
    val filteredCompleted = if (filter == DownloadsFilter.ACTIVE) emptyList() else state.completedTasks
    val activeTasks = remember(filteredActive, sortField, sortAscending) {
        sortTasks(filteredActive, sortField, sortAscending)
    }
    val completedTasks = remember(filteredCompleted, sortField, sortAscending) {
        sortTasks(filteredCompleted, sortField, sortAscending)
    }
    val searchResults = remember(state.tasks, query, sortField, sortAscending) {
        val source = if (query.isEmpty()) {
            state.tasks
        } else {
            state.tasks.filter { it.fileName.contains(query, ignoreCase = true) }
        }
        sortTasks(source, sortField, sortAscending)
    }
    val usedBytes = remember(state.completedTasks) {
        state.completedTasks.sumOf { it.totalBytes.coerceAtLeast(0L) }
    }
    val selectedTasks = remember(state.tasks, selectedIds) {
        state.tasks.filter { it.id in selectedIds }
    }
    val isSelectionMode = selectedTasks.isNotEmpty()
    val visibleTaskIds = remember(isSearching, searchResults, activeTasks, completedTasks) {
        if (isSearching) searchResults.map { it.id } else (activeTasks + completedTasks).map { it.id }
    }

    BackHandler(enabled = isSelectionMode || isSearching) {
        if (isSelectionMode) {
            selectedIds = emptySet()
        } else {
            isSearching = false
            searchQueryState.clearText()
        }
    }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun handleTaskClick(task: DownloadTask) {
        when {
            isSelectionMode -> toggleSelection(task.id)
            task.status == DownloadStatus.COMPLETED -> onPlay(task, completedTasks.ifEmpty { state.completedTasks })
            else -> actionTarget = task
        }
    }

    fun handleTaskLongClick(task: DownloadTask) {
        selectedIds = if (isSelectionMode) selectedIds.let {
            if (task.id in it) it - task.id else it + task.id
        } else {
            setOf(task.id)
        }
    }

    fun notify(message: String) {
        scope.launch { snackbarHostState.showTransient(message) }
    }

    val fileMissingMessage = stringResource(R.string.downloads_file_missing)
    val openWithTitle = stringResource(R.string.downloads_action_open_with)
    val shareTitle = stringResource(R.string.downloads_action_share)
    val noHandlerMessage = stringResource(R.string.downloads_no_handler)
    val exportFailedMessage = stringResource(R.string.downloads_export_failed)

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = if (viewMode == DownloadsViewMode.GRID) {
            GyroAdaptiveWidthDefaults.VideoGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            DownloadsTopBar(
                state = state,
                isSelectionMode = isSelectionMode,
                isSearching = isSearching,
                selectedTasks = selectedTasks,
                selectedIds = selectedIds,
                visibleTaskIds = visibleTaskIds,
                searchQueryState = searchQueryState,
                viewMode = viewMode,
                sortField = sortField,
                sortAscending = sortAscending,
                showMoreMenu = showMoreMenu,
                onBack = onBack,
                onClearSelection = { selectedIds = emptySet() },
                onToggleSelectAll = { allSelected ->
                    selectedIds = if (allSelected) emptySet() else visibleTaskIds.toSet()
                },
                onPauseSelected = { viewModel.pauseTasks(selectedTasks.map { it.id }) },
                onResumeSelected = { viewModel.resumeTasks(selectedTasks.map { it.id }) },
                onFavoriteSelected = {
                    favoriteTargets = selectedTasks.filter { it.status == DownloadStatus.COMPLETED }
                },
                onDeleteSelected = { showDeleteSelectedConfirm = true },
                onEnterSearch = { isSearching = true },
                onExitSearch = {
                    isSearching = false
                    searchQueryState.clearText()
                },
                onShowMoreMenuChange = { showMoreMenu = it },
                onViewModeChange = {
                    viewMode = it
                    showMoreMenu = false
                },
                onSelectSortField = { field ->
                    sortField = field
                    sortAscending = field == DownloadsSortField.NAME
                },
                onToggleSortDirection = { sortAscending = !sortAscending },
                onPauseAll = {
                    showMoreMenu = false
                    viewModel.pauseAll()
                },
                onResumeAll = {
                    showMoreMenu = false
                    viewModel.resumeAll()
                },
                onRequestClearWatched = {
                    showMoreMenu = false
                    showClearWatchedConfirm = true
                },
                onRequestClearCompleted = {
                    showMoreMenu = false
                    showClearCompletedConfirm = true
                },
            )
        },
    ) { contentPadding ->
        if (state.tasks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                contentAlignment = Alignment.Center,
            ) {
                GyroEmptyState(
                    icon = GyroIcons.ArrowDownward,
                    title = stringResource(R.string.downloads_empty_title),
                    description = stringResource(R.string.downloads_empty_description),
                )
            }
        } else {
            DownloadsTaskCollection(
                contentPadding = contentPadding,
                isGrid = viewMode == DownloadsViewMode.GRID,
                isSearching = isSearching,
                filter = filter,
                state = state,
                activeTasks = activeTasks,
                completedTasks = completedTasks,
                searchResults = searchResults,
                usedBytes = usedBytes,
                availableBytes = availableBytes,
                selectedIds = selectedIds,
                isSelectionMode = isSelectionMode,
                onSelectFilter = { filter = it },
                onTaskClick = ::handleTaskClick,
                onTaskLongClick = ::handleTaskLongClick,
                onTaskMoreClick = { actionTarget = it },
            )
        }
    }

    actionTarget?.let { task ->
        DownloadTaskActionSheet(
            task = task,
            speed = state.speeds[task.id],
            onPlay = {
                actionTarget = null
                onPlay(task, completedTasks.ifEmpty { state.completedTasks })
            },
            onFavorite = {
                actionTarget = null
                favoriteTargets = listOf(task)
            },
            onExportPublic = {
                actionTarget = null
                viewModel.exportToPublicDownloads(task.id) { result ->
                    result.onSuccess { fileName ->
                        notify(resources.getString(R.string.downloads_export_success_fmt, fileName))
                    }.onFailure {
                        notify(exportFailedMessage)
                    }
                }
            },
            onOpenWith = {
                actionTarget = null
                openDownloadedTask(context, task, fileMissingMessage, openWithTitle, noHandlerMessage, ::notify)
            },
            onShare = {
                actionTarget = null
                shareDownloadedTask(context, task, fileMissingMessage, shareTitle, noHandlerMessage, ::notify)
            },
            onPause = {
                actionTarget = null
                viewModel.pause(task.id)
            },
            onResume = {
                actionTarget = null
                viewModel.resume(task.id)
            },
            onDetails = {
                actionTarget = null
                detailTarget = task
            },
            onDelete = {
                actionTarget = null
                deleteTarget = task
            },
            onDismiss = { actionTarget = null },
        )
    }

    deleteTarget?.let { task ->
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_delete_title),
            message = stringResource(R.string.downloads_delete_message_fmt, task.fileName),
            confirmText = stringResource(R.string.downloads_delete_confirm),
            onConfirm = {
                deleteTarget = null
                viewModel.remove(task.id)
            },
            onDismiss = { deleteTarget = null },
            isDestructive = true,
            messageMaxLines = 2,
        )
    }

    favoriteTargets?.let { targets ->
        val onCollectionDone: (Int, String) -> Unit = { count, folderTitle ->
            val message = if (count == 1) {
                resources.getString(R.string.favorite_added_to_fmt, folderTitle)
            } else {
                resources.getString(R.string.downloads_added_to_collection_fmt, count, folderTitle)
            }
            notify(message)
            selectedIds = emptySet()
        }
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { folderId ->
                favoriteTargets = null
                viewModel.addTasksToCollection(targets, folderId, onCollectionDone)
            },
            onCreateNewFolder = { folderName ->
                favoriteTargets = null
                viewModel.addTasksToNewCollection(targets, folderName, onCollectionDone)
            },
            onDismiss = { favoriteTargets = null },
        )
    }

    if (showClearWatchedConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_clear_watched_title),
            message = stringResource(R.string.downloads_clear_watched_message_fmt, state.watchedCompletedTasks.size),
            confirmText = stringResource(R.string.downloads_clear_completed_confirm),
            onConfirm = {
                showClearWatchedConfirm = false
                viewModel.removeWatchedCompleted()
            },
            onDismiss = { showClearWatchedConfirm = false },
            isDestructive = true,
        )
    }

    if (showClearCompletedConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_clear_completed_title),
            message = stringResource(R.string.downloads_clear_completed_message_fmt, state.completedTasks.size),
            confirmText = stringResource(R.string.downloads_clear_completed_confirm),
            onConfirm = {
                showClearCompletedConfirm = false
                viewModel.removeCompleted()
            },
            onDismiss = { showClearCompletedConfirm = false },
            isDestructive = true,
        )
    }

    if (showDeleteSelectedConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_delete_selected_title),
            message = stringResource(R.string.downloads_delete_selected_message_fmt, selectedTasks.size),
            confirmText = stringResource(R.string.downloads_delete_confirm),
            onConfirm = {
                showDeleteSelectedConfirm = false
                viewModel.removeTasks(selectedTasks.map { it.id })
                selectedIds = emptySet()
            },
            onDismiss = { showDeleteSelectedConfirm = false },
            isDestructive = true,
        )
    }

    detailTarget?.let { task ->
        DownloadTaskDetailsDialog(
            task = task,
            watchProgress = state.progressByTaskId[task.id],
            onDismiss = { detailTarget = null },
        )
    }
}

@Composable
private fun DownloadsTopBar(
    state: DownloadsUiState,
    isSelectionMode: Boolean,
    isSearching: Boolean,
    selectedTasks: List<DownloadTask>,
    selectedIds: Set<String>,
    visibleTaskIds: List<String>,
    searchQueryState: TextFieldState,
    viewMode: DownloadsViewMode,
    sortField: DownloadsSortField,
    sortAscending: Boolean,
    showMoreMenu: Boolean,
    onBack: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleSelectAll: (allVisibleSelected: Boolean) -> Unit,
    onPauseSelected: () -> Unit,
    onResumeSelected: () -> Unit,
    onFavoriteSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onEnterSearch: () -> Unit,
    onExitSearch: () -> Unit,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onViewModeChange: (DownloadsViewMode) -> Unit,
    onSelectSortField: (DownloadsSortField) -> Unit,
    onToggleSortDirection: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRequestClearWatched: () -> Unit,
    onRequestClearCompleted: () -> Unit,
) {
    when {
        isSelectionMode -> {
            val allVisibleSelected = visibleTaskIds.isNotEmpty() && visibleTaskIds.all { it in selectedIds }
            val canPauseSelected = selectedTasks.any {
                it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
            }
            val canResumeSelected = selectedTasks.any {
                it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
            }
            GyroFloatingTopBar(
                title = stringResource(R.string.downloads_selected_fmt, selectedTasks.size),
                onBack = onClearSelection,
                backContentDescription = stringResource(R.string.action_cancel),
                actions = {
                    GyroFloatingTopBarActionButton(
                        onClick = { onToggleSelectAll(allVisibleSelected) },
                        icon = GyroIcons.Check,
                        contentDescription = stringResource(
                            if (allVisibleSelected) R.string.downloads_select_none else R.string.downloads_select_all,
                        ),
                    )
                    if (canPauseSelected) {
                        GyroFloatingTopBarActionButton(
                            onClick = onPauseSelected,
                            icon = GyroIcons.Pause,
                            contentDescription = stringResource(R.string.downloads_action_pause),
                        )
                    }
                    if (canResumeSelected) {
                        GyroFloatingTopBarActionButton(
                            onClick = onResumeSelected,
                            icon = GyroIcons.Refresh,
                            contentDescription = stringResource(R.string.downloads_action_resume),
                        )
                    }
                    if (selectedTasks.any { it.status == DownloadStatus.COMPLETED }) {
                        GyroFloatingTopBarActionButton(
                            onClick = onFavoriteSelected,
                            icon = GyroIcons.Star,
                            contentDescription = stringResource(R.string.action_add_favorite),
                        )
                    }
                    GyroFloatingTopBarActionButton(
                        onClick = onDeleteSelected,
                        icon = GyroIcons.Delete,
                        contentDescription = stringResource(R.string.downloads_action_delete),
                    )
                },
            )
        }
        isSearching -> GyroFloatingSearchTopBar(
            state = searchQueryState,
            placeholder = stringResource(R.string.downloads_search_hint),
            onBack = onExitSearch,
        )
        else -> {
            val viewOptions = listOf(
                GyroFloatingMenuViewOption(
                    value = DownloadsViewMode.LIST,
                    label = stringResource(R.string.view_mode_list),
                    icon = GyroIcons.ViewList,
                ),
                GyroFloatingMenuViewOption(
                    value = DownloadsViewMode.GRID,
                    label = stringResource(R.string.view_mode_grid),
                    icon = GyroIcons.GridView,
                ),
            )
            val sortOptions = listOf(
                GyroSortFieldOption(DownloadsSortField.TIME, stringResource(R.string.downloads_sort_time)),
                GyroSortFieldOption(DownloadsSortField.NAME, stringResource(R.string.sort_field_name)),
                GyroSortFieldOption(DownloadsSortField.SIZE, stringResource(R.string.sort_field_size)),
            )
            GyroFloatingTopBar(
                title = stringResource(R.string.downloads_title),
                onBack = onBack,
                titleTrailing = if (state.tasks.isNotEmpty()) {
                    {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = state.tasks.size.toString(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.Primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.15f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                } else {
                    null
                },
                actions = {
                    if (state.tasks.isNotEmpty()) {
                        GyroFloatingTopBarActionButton(
                            onClick = onEnterSearch,
                            icon = GyroIcons.Search,
                            contentDescription = stringResource(R.string.action_search),
                        )
                        Box {
                            GyroFloatingTopBarActionButton(
                                onClick = { onShowMoreMenuChange(true) },
                                icon = GyroIcons.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options),
                            )
                            GyroSortMenu(
                                expanded = showMoreMenu,
                                options = sortOptions,
                                currentField = sortField,
                                isAscending = sortAscending,
                                onSelectField = onSelectSortField,
                                onToggleDirection = onToggleSortDirection,
                                onDismissRequest = { onShowMoreMenuChange(false) },
                                header = {
                                    GyroFloatingMenuViewToggleRow(
                                        options = viewOptions,
                                        selectedValue = viewMode,
                                        onSelect = onViewModeChange,
                                    )
                                },
                                footer = {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        thickness = 0.5.dp,
                                        color = GyroColors.PanelDivider,
                                    )
                                    if (state.hasRunningTasks) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_action_pause_all),
                                            leadingIcon = GyroIcons.Pause,
                                            onClick = onPauseAll,
                                        )
                                    }
                                    if (state.hasResumableTasks) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_action_resume_all),
                                            leadingIcon = GyroIcons.Refresh,
                                            onClick = onResumeAll,
                                        )
                                    }
                                    if (state.hasWatchedCompleted) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_action_clear_watched),
                                            leadingIcon = GyroIcons.Delete,
                                            onClick = onRequestClearWatched,
                                        )
                                    }
                                    if (state.completedTasks.isNotEmpty()) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_action_clear_completed),
                                            leadingIcon = GyroIcons.Delete,
                                            isDestructive = true,
                                            onClick = onRequestClearCompleted,
                                        )
                                    }
                                },
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun DownloadsTaskCollection(
    contentPadding: PaddingValues,
    isGrid: Boolean,
    isSearching: Boolean,
    filter: DownloadsFilter,
    state: DownloadsUiState,
    activeTasks: List<DownloadTask>,
    completedTasks: List<DownloadTask>,
    searchResults: List<DownloadTask>,
    usedBytes: Long,
    availableBytes: Long,
    selectedIds: Set<String>,
    isSelectionMode: Boolean,
    onSelectFilter: (DownloadsFilter) -> Unit,
    onTaskClick: (DownloadTask) -> Unit,
    onTaskLongClick: (DownloadTask) -> Unit,
    onTaskMoreClick: (DownloadTask) -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val contentModifier = Modifier
        .fillMaxSize()
        .then(if (isSearching) Modifier.imePadding() else Modifier)
    val listPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
        end = contentPadding.calculateEndPadding(layoutDirection) + if (isGrid) 16.dp else 0.dp,
        top = contentPadding.calculateTopPadding() + if (isGrid) 7.dp else 4.dp,
        bottom = contentPadding.calculateBottomPadding() + if (isGrid) 7.dp else 24.dp,
    )
    if (isGrid) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            modifier = contentModifier,
            contentPadding = listPadding,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (isSearching) {
                if (searchResults.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GyroEmptyState(
                            icon = GyroIcons.Search,
                            title = stringResource(R.string.downloads_empty_search_title),
                        )
                    }
                } else {
                    gridItems(searchResults, key = { it.id }) { task ->
                        DownloadTaskGridCard(
                            task = task,
                            speed = state.speeds[task.id],
                            watchProgress = state.progressByTaskId[task.id],
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        )
                    }
                }
            } else {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DownloadsFilterRow(
                        filter = filter,
                        activeCount = state.activeTasks.size,
                        completedCount = state.completedTasks.size,
                        onSelect = onSelectFilter,
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    DownloadsStorageSummary(
                        completedCount = state.completedTasks.size,
                        usedBytes = usedBytes,
                        availableBytes = availableBytes,
                    )
                }
                if (activeTasks.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_active),
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
                    gridItems(activeTasks, key = { it.id }) { task ->
                        DownloadTaskGridCard(
                            task = task,
                            speed = state.speeds[task.id],
                            watchProgress = null,
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        )
                    }
                }
                if (completedTasks.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_completed),
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
                    gridItems(completedTasks, key = { it.id }) { task ->
                        DownloadTaskGridCard(
                            task = task,
                            speed = null,
                            watchProgress = state.progressByTaskId[task.id],
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        )
                    }
                }
                if (activeTasks.isEmpty() && completedTasks.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        DownloadsFilteredEmptyState(filter)
                    }
                }
            }
        }
    } else {
        LazyColumn(
            modifier = contentModifier,
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            if (isSearching) {
                if (searchResults.isEmpty()) {
                    item(key = "downloads_search_empty") {
                        GyroEmptyState(
                            icon = GyroIcons.Search,
                            title = stringResource(R.string.downloads_empty_search_title),
                        )
                    }
                } else {
                    itemsIndexed(items = searchResults, key = { _, task -> task.id }) { index, task ->
                        DownloadTaskRow(
                            task = task,
                            speed = state.speeds[task.id],
                            watchProgress = state.progressByTaskId[task.id],
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            showDivider = index < searchResults.lastIndex,
                        )
                    }
                }
            } else {
                item(key = "downloads_filters") {
                    DownloadsFilterRow(
                        filter = filter,
                        activeCount = state.activeTasks.size,
                        completedCount = state.completedTasks.size,
                        onSelect = onSelectFilter,
                    )
                }
                item(key = "downloads_storage") {
                    DownloadsStorageSummary(
                        completedCount = state.completedTasks.size,
                        usedBytes = usedBytes,
                        availableBytes = availableBytes,
                    )
                }
                if (activeTasks.isNotEmpty()) {
                    item(key = "downloads_active_header") {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_active),
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
                    itemsIndexed(items = activeTasks, key = { _, task -> task.id }) { index, task ->
                        DownloadTaskRow(
                            task = task,
                            speed = state.speeds[task.id],
                            watchProgress = null,
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            showDivider = index < activeTasks.lastIndex,
                        )
                    }
                }
                if (completedTasks.isNotEmpty()) {
                    item(key = "downloads_completed_header") {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_completed),
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
                    itemsIndexed(items = completedTasks, key = { _, task -> task.id }) { index, task ->
                        DownloadTaskRow(
                            task = task,
                            speed = null,
                            watchProgress = state.progressByTaskId[task.id],
                            selected = task.id in selectedIds,
                            selectionMode = isSelectionMode,
                            onClick = { onTaskClick(task) },
                            onLongClick = { onTaskLongClick(task) },
                            onMoreClick = { onTaskMoreClick(task) },
                            showDivider = index < completedTasks.lastIndex,
                        )
                    }
                }
                if (activeTasks.isEmpty() && completedTasks.isEmpty()) {
                    item(key = "downloads_filtered_empty") {
                        DownloadsFilteredEmptyState(filter)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsFilteredEmptyState(filter: DownloadsFilter) {
    GyroEmptyState(
        icon = if (filter == DownloadsFilter.ACTIVE) GyroIcons.Check else GyroIcons.ArrowDownward,
        title = stringResource(
            if (filter == DownloadsFilter.ACTIVE) {
                R.string.downloads_empty_active_title
            } else {
                R.string.downloads_empty_completed_title
            },
        ),
    )
}

private fun openDownloadedTask(
    context: Context,
    task: DownloadTask,
    fileMissingMessage: String,
    openWithTitle: String,
    noHandlerMessage: String,
    onError: (String) -> Unit,
) {
    val uri = shareableFileUri(context, task)
    if (uri == null) {
        onError(fileMissingMessage)
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, localVideoMimeType(task.fileName))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(intent, openWithTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(chooser) }
        .onFailure { onError(noHandlerMessage) }
}

private fun shareDownloadedTask(
    context: Context,
    task: DownloadTask,
    fileMissingMessage: String,
    shareTitle: String,
    noHandlerMessage: String,
    onError: (String) -> Unit,
) {
    val uri = shareableFileUri(context, task)
    if (uri == null) {
        onError(fileMissingMessage)
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = localVideoMimeType(task.fileName)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(intent, shareTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(chooser) }
        .onFailure { onError(noHandlerMessage) }
}
