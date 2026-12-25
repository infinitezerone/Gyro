package dev.gyro.feature.downloads

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.FavoriteFolderOption
import dev.gyro.core.designsystem.component.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import dev.gyro.core.designsystem.component.GyroFloatingSearchTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaDetailSection
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.MediaItemGridCard
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.ui.VideoThumbnail
import dev.gyro.core.ui.buildPlaybackDetailSection
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

private enum class DownloadsFilter { ALL, ACTIVE, COMPLETED }

private enum class DownloadsViewMode { LIST, GRID }

private enum class DownloadsSortField { TIME, NAME, SIZE }

private fun sortTasks(
    tasks: List<DownloadTask>,
    field: DownloadsSortField,
    ascending: Boolean,
): List<DownloadTask> {
    val comparator = when (field) {
        DownloadsSortField.TIME -> compareBy<DownloadTask> { it.createdAtMs }
        DownloadsSortField.NAME -> compareBy { it.fileName.lowercase(Locale.ROOT) }
        DownloadsSortField.SIZE -> compareBy { it.totalBytes }
    }
    return tasks.sortedWith(if (ascending) comparator else comparator.reversed())
}

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onPlay: (DownloadTask, List<DownloadTask>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var actionTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var filter by rememberSaveable { mutableStateOf(DownloadsFilter.ALL) }
    var viewMode by rememberSaveable { mutableStateOf(DownloadsViewMode.LIST) }
    var sortField by rememberSaveable { mutableStateOf(DownloadsSortField.TIME) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchQueryState = rememberTextFieldState()
    val searchQuery = searchQueryState.text.toString()
    var showMoreMenu by remember { mutableStateOf(false) }
    var showClearCompletedConfirm by remember { mutableStateOf(false) }
    var showClearWatchedConfirm by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var detailTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var favoriteTargets by remember { mutableStateOf<List<DownloadTask>?>(null) }
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()

    val query = searchQuery.trim()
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
    val availableBytes = remember {
        runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
    }
    val selectedTasks = remember(state.tasks, selectedIds) {
        state.tasks.filter { it.id in selectedIds }
    }
    val isSelectionMode = selectedTasks.isNotEmpty()
    val visibleTaskIds = remember(isSearching, searchResults, activeTasks, completedTasks) {
        if (isSearching) {
            searchResults.map { it.id }
        } else {
            (activeTasks + completedTasks).map { it.id }
        }
    }
    val canPauseSelected = selectedTasks.any {
        it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
    }
    val canResumeSelected = selectedTasks.any {
        it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
    }

    BackHandler(enabled = isSelectionMode || isSearching) {
        when {
            isSelectionMode -> selectedIds = emptySet()
            else -> {
                isSearching = false
                searchQueryState.clearText()
            }
        }
    }

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun handleTaskClick(task: DownloadTask) {
        if (isSelectionMode) {
            toggleSelection(task.id)
            return
        }
        if (task.status == DownloadStatus.COMPLETED) {
            onPlay(task, completedTasks.ifEmpty { state.completedTasks })
        } else {
            actionTarget = task
        }
    }

    fun handleTaskLongClick(task: DownloadTask) {
        if (isSelectionMode) {
            toggleSelection(task.id)
        } else {
            selectedIds = setOf(task.id)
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
    val resources = androidx.compose.ui.platform.LocalResources.current

    fun launchOpenWith(task: DownloadTask) {
        val uri = shareableFileUri(context, task)
        if (uri == null) {
            notify(fileMissingMessage)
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
            .onFailure { notify(noHandlerMessage) }
    }

    fun launchShare(task: DownloadTask) {
        val uri = shareableFileUri(context, task)
        if (uri == null) {
            notify(fileMissingMessage)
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
            .onFailure { notify(noHandlerMessage) }
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = if (viewMode == DownloadsViewMode.GRID) {
            GyroAdaptiveWidthDefaults.VideoGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            if (isSelectionMode) {
                val allVisibleSelected = visibleTaskIds.isNotEmpty() &&
                    visibleTaskIds.all { it in selectedIds }
                GyroFloatingTopBar(
                    title = stringResource(R.string.downloads_selected_fmt, selectedTasks.size),
                    onBack = { selectedIds = emptySet() },
                    backContentDescription = stringResource(R.string.action_cancel),
                    actions = {
                        GyroFloatingTopBarActionButton(
                            onClick = {
                                selectedIds = if (allVisibleSelected) emptySet() else visibleTaskIds.toSet()
                            },
                            icon = GyroIcons.Check,
                            contentDescription = stringResource(
                                if (allVisibleSelected) {
                                    R.string.downloads_select_none
                                } else {
                                    R.string.downloads_select_all
                                },
                            ),
                        )
                        if (canPauseSelected) {
                            GyroFloatingTopBarActionButton(
                                onClick = { viewModel.pauseTasks(selectedTasks.map { it.id }) },
                                icon = GyroIcons.Pause,
                                contentDescription = stringResource(R.string.downloads_action_pause),
                            )
                        }
                        if (canResumeSelected) {
                            GyroFloatingTopBarActionButton(
                                onClick = { viewModel.resumeTasks(selectedTasks.map { it.id }) },
                                icon = GyroIcons.Refresh,
                                contentDescription = stringResource(R.string.downloads_action_resume),
                            )
                        }
                        if (selectedTasks.any { it.status == DownloadStatus.COMPLETED }) {
                            GyroFloatingTopBarActionButton(
                                onClick = {
                                    favoriteTargets = selectedTasks.filter { it.status == DownloadStatus.COMPLETED }
                                },
                                icon = GyroIcons.Star,
                                contentDescription = stringResource(R.string.action_add_favorite),
                            )
                        }
                        GyroFloatingTopBarActionButton(
                            onClick = { showDeleteSelectedConfirm = true },
                            icon = GyroIcons.Delete,
                            contentDescription = stringResource(R.string.downloads_action_delete),
                        )
                    },
                )
            } else if (isSearching) {
                GyroFloatingSearchTopBar(
                    state = searchQueryState,
                    placeholder = stringResource(R.string.downloads_search_hint),
                    onBack = {
                        isSearching = false
                        searchQueryState.clearText()
                    },
                )
            } else {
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
                    GyroSortFieldOption(
                        DownloadsSortField.TIME,
                        stringResource(R.string.downloads_sort_time),
                    ),
                    GyroSortFieldOption(
                        DownloadsSortField.NAME,
                        stringResource(R.string.sort_field_name),
                    ),
                    GyroSortFieldOption(
                        DownloadsSortField.SIZE,
                        stringResource(R.string.sort_field_size),
                    ),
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
                                onClick = { isSearching = true },
                                icon = GyroIcons.Search,
                                contentDescription = stringResource(R.string.action_search),
                            )
                            Box {
                                GyroFloatingTopBarActionButton(
                                    onClick = { showMoreMenu = true },
                                    icon = GyroIcons.MoreVert,
                                    contentDescription = stringResource(R.string.cd_more_options),
                                )
                                GyroSortMenu(
                                    expanded = showMoreMenu,
                                    options = sortOptions,
                                    currentField = sortField,
                                    isAscending = sortAscending,
                                    onSelectField = { field ->
                                        sortField = field
                                        sortAscending = field == DownloadsSortField.NAME
                                    },
                                    onToggleDirection = { sortAscending = !sortAscending },
                                    onDismissRequest = { showMoreMenu = false },
                                    header = {
                                        GyroFloatingMenuViewToggleRow(
                                            options = viewOptions,
                                            selectedValue = viewMode,
                                            onSelect = { mode ->
                                                viewMode = mode
                                                showMoreMenu = false
                                            },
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
                                                onClick = {
                                                    showMoreMenu = false
                                                    viewModel.pauseAll()
                                                },
                                            )
                                        }
                                        if (state.hasResumableTasks) {
                                            GyroFloatingMenuItem(
                                                label = stringResource(R.string.downloads_action_resume_all),
                                                leadingIcon = GyroIcons.Refresh,
                                                onClick = {
                                                    showMoreMenu = false
                                                    viewModel.resumeAll()
                                                },
                                            )
                                        }
                                        if (state.hasWatchedCompleted) {
                                            GyroFloatingMenuItem(
                                                label = stringResource(R.string.downloads_action_clear_watched),
                                                leadingIcon = GyroIcons.Delete,
                                                onClick = {
                                                    showMoreMenu = false
                                                    showClearWatchedConfirm = true
                                                },
                                            )
                                        }
                                        if (state.completedTasks.isNotEmpty()) {
                                            GyroFloatingMenuItem(
                                                label = stringResource(R.string.downloads_action_clear_completed),
                                                leadingIcon = GyroIcons.Delete,
                                                isDestructive = true,
                                                onClick = {
                                                    showMoreMenu = false
                                                    showClearCompletedConfirm = true
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    },
                )
            }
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
            val layoutDirection = LocalLayoutDirection.current
            val isGrid = viewMode == DownloadsViewMode.GRID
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 7.dp),
                                )
                            }
                        }
                    } else {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            DownloadsFilterRow(
                                filter = filter,
                                activeCount = state.activeTasks.size,
                                completedCount = state.completedTasks.size,
                                onSelect = { filter = it },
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 7.dp),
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 7.dp),
                                )
                            }
                        }
                        if (activeTasks.isEmpty() && completedTasks.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                GyroEmptyState(
                                    icon = if (filter == DownloadsFilter.ACTIVE) {
                                        GyroIcons.Check
                                    } else {
                                        GyroIcons.ArrowDownward
                                    },
                                    title = stringResource(
                                        if (filter == DownloadsFilter.ACTIVE) {
                                            R.string.downloads_empty_active_title
                                        } else {
                                            R.string.downloads_empty_completed_title
                                        },
                                    ),
                                )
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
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
                                onSelect = { filter = it },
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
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
                                    onClick = { handleTaskClick(task) },
                                    onLongClick = { handleTaskLongClick(task) },
                                    onMoreClick = { actionTarget = task },
                                    showDivider = index < completedTasks.lastIndex,
                                )
                            }
                        }
                        if (activeTasks.isEmpty() && completedTasks.isEmpty()) {
                            item(key = "downloads_filtered_empty") {
                                GyroEmptyState(
                                    icon = if (filter == DownloadsFilter.ACTIVE) {
                                        GyroIcons.Check
                                    } else {
                                        GyroIcons.ArrowDownward
                                    },
                                    title = stringResource(
                                        if (filter == DownloadsFilter.ACTIVE) {
                                            R.string.downloads_empty_active_title
                                        } else {
                                            R.string.downloads_empty_completed_title
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actionTarget?.let { task ->
        val playLabel = stringResource(R.string.downloads_action_play)
        val pauseLabel = stringResource(R.string.downloads_action_pause)
        val resumeLabel = stringResource(R.string.downloads_action_resume)
        val retryLabel = stringResource(R.string.downloads_action_retry)
        val deleteLabel = stringResource(R.string.downloads_action_delete)
        val detailsLabel = stringResource(R.string.downloads_action_details)
        val openWithLabel = stringResource(R.string.downloads_action_open_with)
        val shareLabel = stringResource(R.string.downloads_action_share)
        val exportPublicLabel = stringResource(R.string.downloads_action_export_public)
        val actions = buildList {
            when (task.status) {
                DownloadStatus.COMPLETED -> {
                    add(
                        MediaActionItem(
                            label = playLabel,
                            icon = GyroIcons.Play,
                            onClick = {
                                actionTarget = null
                                onPlay(task, completedTasks.ifEmpty { state.completedTasks })
                            },
                        ),
                    )
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.action_add_favorite),
                            icon = GyroIcons.Star,
                            onClick = {
                                actionTarget = null
                                favoriteTargets = listOf(task)
                            },
                        ),
                    )
                    add(
                        MediaActionItem(
                            label = exportPublicLabel,
                            icon = GyroIcons.Save,
                            onClick = {
                                actionTarget = null
                                viewModel.exportToPublicDownloads(task.id) { result ->
                                    result.onSuccess { fileName ->
                                        notify(resources.getString(R.string.downloads_export_success_fmt, fileName))
                                    }.onFailure {
                                        notify(exportFailedMessage)
                                    }
                                }
                            },
                        ),
                    )
                    add(
                        MediaActionItem(
                            label = openWithLabel,
                            icon = GyroIcons.OpenInNew,
                            onClick = {
                                actionTarget = null
                                launchOpenWith(task)
                            },
                        ),
                    )
                    add(
                        MediaActionItem(
                            label = shareLabel,
                            icon = GyroIcons.Share,
                            onClick = {
                                actionTarget = null
                                launchShare(task)
                            },
                        ),
                    )
                }
                DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> add(
                    MediaActionItem(
                        label = pauseLabel,
                        icon = GyroIcons.Pause,
                        onClick = {
                            actionTarget = null
                            viewModel.pause(task.id)
                        },
                    ),
                )
                DownloadStatus.PAUSED -> add(
                    MediaActionItem(
                        label = resumeLabel,
                        icon = GyroIcons.Refresh,
                        onClick = {
                            actionTarget = null
                            viewModel.resume(task.id)
                        },
                    ),
                )
                DownloadStatus.FAILED -> add(
                    MediaActionItem(
                        label = retryLabel,
                        icon = GyroIcons.Refresh,
                        onClick = {
                            actionTarget = null
                            viewModel.resume(task.id)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = detailsLabel,
                    icon = GyroIcons.Info,
                    onClick = {
                        actionTarget = null
                        detailTarget = task
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = deleteLabel,
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        actionTarget = null
                        deleteTarget = task
                    },
                ),
            )
        }
        MediaActionBottomSheet(
            title = task.fileName,
            subtitle = downloadTaskSummary(task, state.speeds[task.id]),
            actions = actions,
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
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { folderId ->
                favoriteTargets = null
                viewModel.addTasksToCollection(targets, folderId) { count, folderTitle ->
                    val message = if (count == 1) {
                        resources.getString(R.string.favorite_added_to_fmt, folderTitle)
                    } else {
                        resources.getString(R.string.downloads_added_to_collection_fmt, count, folderTitle)
                    }
                    notify(message)
                    selectedIds = emptySet()
                }
            },
            onCreateNewFolder = { folderName ->
                favoriteTargets = null
                viewModel.addTasksToNewCollection(targets, folderName) { count, folderTitle ->
                    val message = if (count == 1) {
                        resources.getString(R.string.favorite_added_to_fmt, folderTitle)
                    } else {
                        resources.getString(R.string.downloads_added_to_collection_fmt, count, folderTitle)
                    }
                    notify(message)
                    selectedIds = emptySet()
                }
            },
            onDismiss = { favoriteTargets = null },
        )
    }

    if (showClearWatchedConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_clear_watched_title),
            message = stringResource(
                R.string.downloads_clear_watched_message_fmt,
                state.watchedCompletedTasks.size,
            ),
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
            message = stringResource(
                R.string.downloads_clear_completed_message_fmt,
                state.completedTasks.size,
            ),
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
            message = stringResource(
                R.string.downloads_delete_selected_message_fmt,
                selectedTasks.size,
            ),
            confirmText = stringResource(R.string.downloads_delete_confirm),
            onConfirm = {
                showDeleteSelectedConfirm = false
                val ids = selectedTasks.map { it.id }
                viewModel.removeTasks(ids)
                selectedIds = emptySet()
            },
            onDismiss = { showDeleteSelectedConfirm = false },
            isDestructive = true,
        )
    }

    detailTarget?.let { task ->
        val sizeBytes = task.totalBytes.takeIf { it > 0L } ?: task.downloadedBytes
        val percent = task.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
        val progressText = if (task.totalBytes > 0L && percent != null) {
            stringResource(
                R.string.downloads_progress_fmt,
                Formatter.formatShortFileSize(context, task.downloadedBytes.coerceAtLeast(0L)),
                Formatter.formatShortFileSize(context, task.totalBytes),
                percent,
            )
        } else {
            stringResource(
                R.string.downloads_progress_unknown_fmt,
                Formatter.formatShortFileSize(context, task.downloadedBytes.coerceAtLeast(0L)),
            )
        }
        val taskRows = buildList {
            add(MediaDetailRow(stringResource(R.string.video_details_filename), task.fileName, copyable = true))
            add(
                MediaDetailRow(
                    stringResource(R.string.media_details_source),
                    downloadSourceLabel(task.sourceKind),
                ),
            )
            add(
                MediaDetailRow(
                    stringResource(R.string.downloads_detail_status),
                    stringResource(downloadStatusRes(task.status)),
                ),
            )
            add(
                MediaDetailRow(
                    stringResource(R.string.video_details_size),
                    Formatter.formatShortFileSize(context, sizeBytes.coerceAtLeast(0L)),
                ),
            )
            add(MediaDetailRow(stringResource(R.string.downloads_detail_progress), progressText))
            task.localPath?.takeIf { it.isNotBlank() }?.let {
                add(MediaDetailRow(stringResource(R.string.downloads_detail_saved_path), it, copyable = true))
            }
            if (task.sourceKind == DownloadSourceKind.HTTP_URL) {
                add(MediaDetailRow(stringResource(R.string.media_details_link), task.path, copyable = true))
            } else {
                add(MediaDetailRow(stringResource(R.string.media_details_path), task.path, copyable = true))
            }
            formatMediaDateTime(task.createdAtMs)?.let {
                add(MediaDetailRow(stringResource(R.string.media_details_created_time), it))
            }
            task.completedAtMs?.let { formatMediaDateTime(it) }?.let {
                add(MediaDetailRow(stringResource(R.string.downloads_detail_completed_time), it))
            }
            task.errorMessage?.takeIf { it.isNotBlank() }?.let {
                add(MediaDetailRow(stringResource(R.string.downloads_detail_error), it))
            }
        }
        val completedPath = task.localPath
        val probeUri = if (task.status == DownloadStatus.COMPLETED && !completedPath.isNullOrBlank()) {
            remember(completedPath) { Uri.fromFile(File(completedPath)).toString() }
        } else {
            null
        }
        val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(probeUri)
        val streamSections = buildStreamDetailSections(streamInfo = streamInfo)
        val playbackSection = buildPlaybackDetailSection(state.progressByTaskId[task.id])
        GyroMediaDetailsDialog(
            title = stringResource(R.string.video_details_title),
            sections = buildList {
                add(MediaDetailSection(stringResource(R.string.media_details_section_task), taskRows))
                addAll(streamSections)
                playbackSection?.let(::add)
            },
            isLoadingExtra = isProbing,
            onDismiss = { detailTarget = null },
        )
    }
}

private fun downloadStatusRes(status: DownloadStatus): Int = when (status) {
    DownloadStatus.QUEUED -> R.string.downloads_status_queued
    DownloadStatus.DOWNLOADING -> R.string.downloads_status_downloading
    DownloadStatus.PAUSED -> R.string.downloads_status_paused
    DownloadStatus.COMPLETED -> R.string.downloads_status_completed
    DownloadStatus.FAILED -> R.string.downloads_status_failed
}

@Composable
private fun DownloadsFilterRow(
    filter: DownloadsFilter,
    activeCount: Int,
    completedCount: Int,
    onSelect: (DownloadsFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GyroChip(
            label = stringResource(R.string.downloads_filter_all),
            selected = filter == DownloadsFilter.ALL,
            onClick = { onSelect(DownloadsFilter.ALL) },
        )
        GyroChip(
            label = stringResource(R.string.downloads_filter_active_fmt, activeCount),
            selected = filter == DownloadsFilter.ACTIVE,
            onClick = { onSelect(DownloadsFilter.ACTIVE) },
        )
        GyroChip(
            label = stringResource(R.string.downloads_filter_completed_fmt, completedCount),
            selected = filter == DownloadsFilter.COMPLETED,
            onClick = { onSelect(DownloadsFilter.COMPLETED) },
        )
    }
}

@Composable
private fun DownloadsStorageSummary(
    completedCount: Int,
    usedBytes: Long,
    availableBytes: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Text(
        text = stringResource(
            R.string.downloads_storage_summary_fmt,
            completedCount,
            Formatter.formatShortFileSize(context, usedBytes.coerceAtLeast(0L)),
            Formatter.formatShortFileSize(context, availableBytes.coerceAtLeast(0L)),
        ),
        style = GyroTypography.Caption,
        color = GyroColors.TextMuted,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTask,
    speed: DownloadSpeed?,
    watchProgress: PlaybackProgress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit,
    showDivider: Boolean,
) {
    val context = LocalContext.current
    val percent = task.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val showDownloadProgress = task.status == DownloadStatus.DOWNLOADING ||
        task.status == DownloadStatus.PAUSED ||
        task.status == DownloadStatus.QUEUED
    val isWatched = task.status == DownloadStatus.COMPLETED && watchProgress?.isCompleted == true
    val badge = when (task.status) {
        DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED -> percent?.let { "$it%" }
        else -> null
    }
    val effectiveProgress = when {
        showDownloadProgress -> task.progressFraction
        task.status == DownloadStatus.COMPLETED && watchProgress != null && !watchProgress.isCompleted &&
            watchProgress.progressFraction > 0f -> watchProgress.progressFraction
        else -> null
    }

    val localPath = task.localPath
    MediaItemCard(
        title = task.fileName,
        subtitle = downloadTaskSummary(task, speed, context),
        onClick = onClick,
        onMoreClick = if (selectionMode) null else onMoreClick,
        onLongClick = onLongClick,
        modifier = if (selected) {
            Modifier.background(GyroColors.Primary.copy(alpha = 0.10f))
        } else {
            Modifier
        },
        accentBadge = if (isWatched) stringResource(R.string.downloads_badge_watched) else null,
        durationBadge = badge,
        progressFraction = effectiveProgress,
        isCompleted = isWatched,
        showDivider = showDivider,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            DownloadThumbnailOrIcon(task = task, localPath = localPath)
            if (selectionMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) {
                                GyroColors.Primary
                            } else {
                                Color.Black.copy(alpha = 0.45f)
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = GyroIcons.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskGridCard(
    task: DownloadTask,
    speed: DownloadSpeed?,
    watchProgress: PlaybackProgress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val percent = task.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val isWatched = task.status == DownloadStatus.COMPLETED && watchProgress?.isCompleted == true
    val badge = when (task.status) {
        DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED -> percent?.let { "$it%" }
        else -> null
    }
    val watchBarFraction = if (
        task.status == DownloadStatus.COMPLETED &&
        watchProgress != null &&
        !watchProgress.isCompleted &&
        watchProgress.progressFraction > 0f
    ) {
        watchProgress.progressFraction
    } else {
        null
    }
    val localPath = task.localPath
    MediaItemGridCard(
        title = task.fileName,
        subtitle = downloadTaskSummary(task, speed, context),
        accentBadge = if (isWatched) stringResource(R.string.downloads_badge_watched) else null,
        progressFraction = watchBarFraction,
        isCompleted = isWatched,
        topEndBadge = if (selectionMode) null else badge,
        onClick = onClick,
        onMoreClick = if (selectionMode) null else onMoreClick,
        onLongClick = onLongClick,
        thumbnailBackground = if (task.status == DownloadStatus.FAILED) {
            GyroColors.Error.copy(alpha = 0.12f)
        } else {
            GyroColors.Primary.copy(alpha = 0.12f)
        },
        modifier = modifier,
    ) {
        DownloadThumbnailOrIcon(task = task, localPath = localPath)
        if (selectionMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (selected) {
                            GyroColors.Primary.copy(alpha = 0.22f)
                        } else {
                            Color.Black.copy(alpha = 0.12f)
                        },
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            GyroColors.Primary
                        } else {
                            Color.Black.copy(alpha = 0.45f)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = GyroIcons.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        val showProgress = task.status == DownloadStatus.DOWNLOADING ||
            task.status == DownloadStatus.PAUSED
        if (showProgress) {
            val fraction = task.progressFraction
            val progressModifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .align(Alignment.BottomCenter)
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = progressModifier,
                    color = GyroColors.Primary,
                    trackColor = Color.White.copy(alpha = 0.22f),
                )
            } else if (task.status == DownloadStatus.DOWNLOADING) {
                LinearProgressIndicator(
                    modifier = progressModifier,
                    color = GyroColors.Primary,
                    trackColor = Color.White.copy(alpha = 0.22f),
                )
            }
        }
    }
}

@Composable
private fun DownloadThumbnailOrIcon(
    task: DownloadTask,
    localPath: String?,
) {
    if (task.status == DownloadStatus.COMPLETED && !localPath.isNullOrBlank()) {
        VideoThumbnail(
            uri = remember(localPath) { Uri.fromFile(File(localPath)) },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when (task.status) {
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> GyroIcons.ArrowDownward
                    DownloadStatus.PAUSED -> GyroIcons.Pause
                    DownloadStatus.FAILED -> GyroIcons.Info
                    DownloadStatus.COMPLETED -> GyroIcons.Play
                },
                contentDescription = null,
                tint = if (task.status == DownloadStatus.FAILED) GyroColors.Error else GyroColors.Primary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
private fun downloadTaskSummary(
    task: DownloadTask,
    speed: DownloadSpeed?,
    context: Context = LocalContext.current,
): String {
    val sourceLabel = downloadSourceLabel(task.sourceKind)
    val detail = downloadTaskDetail(task, speed, context)
    return if (detail.isBlank()) sourceLabel else "$detail · $sourceLabel"
}

@Composable
private fun downloadSourceLabel(kind: DownloadSourceKind): String = stringResource(
    when (kind) {
        DownloadSourceKind.SMB -> R.string.remote_type_smb
        DownloadSourceKind.WEBDAV -> R.string.remote_type_webdav
        DownloadSourceKind.OPENLIST -> R.string.remote_type_openlist
        DownloadSourceKind.HTTP_URL -> R.string.downloads_source_direct
    },
)

@Composable
private fun downloadTaskDetail(task: DownloadTask, speed: DownloadSpeed?, context: Context): String {
    val downloadedLabel = remember(task.downloadedBytes) {
        Formatter.formatShortFileSize(context, task.downloadedBytes.coerceAtLeast(0L))
    }
    val totalLabel = remember(task.totalBytes) {
        task.totalBytes.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
    }
    val percent = task.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val progressLine = if (percent != null && totalLabel != null) {
        stringResource(R.string.downloads_progress_fmt, downloadedLabel, totalLabel, percent)
    } else {
        stringResource(R.string.downloads_progress_unknown_fmt, downloadedLabel)
    }
    return when (task.status) {
        DownloadStatus.QUEUED -> stringResource(R.string.downloads_status_queued)
        DownloadStatus.DOWNLOADING -> {
            val speedLabel = speed?.let {
                stringResource(
                    R.string.downloads_speed_fmt,
                    Formatter.formatShortFileSize(context, it.bytesPerSecond.coerceAtLeast(0L)),
                )
            }
            if (speedLabel != null) {
                val etaLabel = speed.etaSeconds?.let {
                    stringResource(R.string.downloads_eta_fmt, formatEta(it))
                }
                listOfNotNull(speedLabel, etaLabel, percent?.let { "$it%" }).joinToString(" · ")
            } else {
                progressLine
            }
        }
        DownloadStatus.PAUSED -> "${stringResource(R.string.downloads_status_paused)} · $progressLine"
        DownloadStatus.COMPLETED -> listOfNotNull(
            stringResource(R.string.downloads_status_completed),
            totalLabel,
        ).joinToString(" · ")
        DownloadStatus.FAILED -> listOfNotNull(
            stringResource(R.string.downloads_status_failed),
            task.errorMessage?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
}

private fun formatEta(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, secs)
    }
}

private fun localVideoMimeType(fileName: String): String =
    when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "flv" -> "video/x-flv"
        "ts", "m2ts" -> "video/mp2t"
        "3gp" -> "video/3gpp"
        else -> "video/*"
    }

private fun shareableFileUri(context: Context, task: DownloadTask): Uri? {
    val path = task.localPath ?: return null
    val file = File(path)
    if (!file.isFile) return null
    return runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}
