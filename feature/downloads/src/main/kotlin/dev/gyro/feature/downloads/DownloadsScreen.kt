package dev.gyro.feature.downloads

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.graphicsLayer
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.selection.GyroAnimatedFloatingSelectionBar
import dev.gyro.core.designsystem.component.selection.GyroAnimatedSelectionSearchTopBar
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.selection.GyroSelectionActionItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.hasNotificationPermission
import dev.gyro.core.designsystem.component.platform.rememberNotificationPermissionRequester
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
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
    val downloadSettings by viewModel.downloadSettings.collectAsStateWithLifecycle()
    val isMeteredNetwork by viewModel.isNetworkMetered.collectAsStateWithLifecycle()
    val availableBytes by viewModel.availableBytes.collectAsStateWithLifecycle()
    val waitingForWifi = downloadSettings.wifiOnly && isMeteredNetwork
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val notificationPermissionRequester = rememberNotificationPermissionRequester()
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationsEnabled by remember { mutableStateOf(hasNotificationPermission(context)) }
    var notificationBannerDismissed by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsEnabled = hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val showNotificationBanner = !notificationsEnabled &&
        state.hasRunningTasks &&
        !notificationBannerDismissed
    val openNotificationSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var detailTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var favoriteTargets by remember { mutableStateOf<List<DownloadTask>?>(null) }
    var viewMode by rememberSaveable { mutableStateOf(DownloadsViewMode.LIST) }
    var sortField by rememberSaveable { mutableStateOf(DownloadsSortField.TIME) }
    var sortAscending by rememberSaveable { mutableStateOf(false) }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    val searchQueryState = rememberTextFieldState()
    var showMoreMenu by remember { mutableStateOf(false) }
    var showDownloadSettings by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var activeFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showActiveQueue by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()

    LaunchedEffect(state.tasks.isEmpty()) {
        if (state.tasks.isEmpty()) {
            isSelectionMode = false
            selectedIds = emptySet()
            activeFolderKey = null
            showActiveQueue = false
        }
    }

    val query = searchQueryState.text.toString().trim()
    val activeTasks = remember(state.activeTasks, sortField, sortAscending) {
        sortTasks(state.activeTasks, sortField, sortAscending)
    }
    val queueSummary = remember(activeTasks, state.speeds, waitingForWifi) {
        summarizeActiveQueue(activeTasks, state.speeds, waitingForWifi)
    }
    val libraryEntries = remember(
        state.tasks,
        state.collectionFolderByUri,
        sortField,
        sortAscending,
    ) {
        buildDownloadEntries(
            tasks = state.tasks,
            collectionFolderByUri = state.collectionFolderByUri,
            sortField = sortField,
            sortAscending = sortAscending,
        )
    }
    val activeFolder = remember(activeFolderKey, libraryEntries) {
        activeFolderKey?.let { key ->
            libraryEntries.filterIsInstance<DownloadEntry.Folder>()
                .firstOrNull { it.key == key }
        }
    }
    val scheduleFailedMessage = stringResource(R.string.download_schedule_failed_message)
    val wifiOnlyWaitingMessage = stringResource(R.string.download_wifi_only_waiting_message)
    LaunchedEffect(viewModel) {
        viewModel.scheduleFailures.collect {
            snackbarHostState.showTransient(scheduleFailedMessage)
        }
    }

    LaunchedEffect(activeFolderKey, activeFolder) {
        if (activeFolderKey != null && activeFolder == null) {
            activeFolderKey = null
        }
    }
    LaunchedEffect(showActiveQueue, activeTasks.isEmpty()) {
        if (showActiveQueue && activeTasks.isEmpty()) {
            showActiveQueue = false
        }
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
    val showSelectionBar = isSelectionMode && selectedTasks.isNotEmpty()
    val showStorageFooter = !showSelectionBar && state.tasks.isNotEmpty() && (usedBytes > 0L || availableBytes > 0L)
    val visibleTaskIds = remember(isSearching, showActiveQueue, searchResults, activeFolder, activeTasks, state.tasks) {
        when {
            isSearching -> searchResults.map { it.id }
            showActiveQueue -> activeTasks.map { it.id }
            activeFolder != null -> activeFolder.tasks.map { it.id }
            else -> state.tasks.map { it.id }
        }
    }

    val currentSelectionMode by rememberUpdatedState(isSelectionMode)
    val currentSelectedIds by rememberUpdatedState(selectedIds)
    val currentCompletedTasks by rememberUpdatedState(state.completedTasks)
    val currentActiveFolderCompleted by rememberUpdatedState(
        activeFolder?.tasks?.filter { it.status == DownloadStatus.COMPLETED } ?: emptyList(),
    )

    BackHandler(enabled = isSelectionMode || isSearching || showActiveQueue || activeFolder != null) {
        when {
            isSelectionMode -> {
                isSelectionMode = false
                selectedIds = emptySet()
            }
            isSearching -> {
                isSearching = false
                searchQueryState.clearText()
            }
            showActiveQueue -> showActiveQueue = false
            else -> activeFolderKey = null
        }
    }

    fun toggleSelection(id: String) {
        selectedIds = if (id in currentSelectedIds) currentSelectedIds - id else currentSelectedIds + id
    }

    fun toggleFolderSelection(folder: DownloadEntry.Folder) {
        val folderIds = folder.tasks.map { it.id }
        val allInFolderSelected = folderIds.isNotEmpty() && folderIds.all { it in currentSelectedIds }
        if (!currentSelectionMode) {
            isSelectionMode = true
            selectedIds = folderIds.toSet()
        } else if (allInFolderSelected) {
            selectedIds = currentSelectedIds - folderIds.toSet()
        } else {
            selectedIds = currentSelectedIds + folderIds
        }
    }

    val handleTaskClick: (DownloadTask) -> Unit = remember {
        { task ->
            when {
                currentSelectionMode -> toggleSelection(task.id)
                task.status == DownloadStatus.COMPLETED -> {
                    val queue = currentActiveFolderCompleted.ifEmpty { currentCompletedTasks }
                    onPlay(task, queue)
                }
                else -> detailTarget = task
            }
        }
    }

    val handleTaskLongClick: (DownloadTask) -> Unit = remember {
        { task ->
            if (!currentSelectionMode) {
                isSelectionMode = true
                selectedIds = setOf(task.id)
            } else {
                toggleSelection(task.id)
            }
        }
    }

    fun notify(message: String) {
        scope.launch { snackbarHostState.showTransient(message) }
    }

    fun notifyDeleted(targets: List<DownloadTask>) {
        if (targets.isEmpty()) return
        val message = if (targets.size == 1) {
            resources.getString(R.string.downloads_deleted_single_fmt, targets.first().fileName)
        } else {
            resources.getString(R.string.downloads_deleted_count_fmt, targets.size)
        }
        notify(message)
    }

    val fileMissingMessage = stringResource(R.string.downloads_file_missing)
    val openWithTitle = stringResource(R.string.downloads_action_open_with)
    val shareTitle = stringResource(R.string.downloads_action_share)
    val noHandlerMessage = stringResource(R.string.downloads_no_handler)
    val exportFailedMessage = stringResource(R.string.downloads_export_failed)
    val pauseActionLabel = stringResource(R.string.downloads_action_pause)
    val resumeActionLabel = stringResource(R.string.downloads_action_resume)
    val retryActionLabel = stringResource(R.string.downloads_action_retry)
    val favoriteActionLabel = stringResource(R.string.action_add_favorite)
    val exportPublicActionLabel = stringResource(R.string.downloads_action_export_short)
    val openWithShortLabel = stringResource(R.string.downloads_action_open_short)
    val detailsActionLabel = stringResource(R.string.downloads_action_details)
    val deleteActionLabel = stringResource(R.string.downloads_action_delete)

    val canPauseSelected = selectedTasks.any {
        it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
    }
    val canResumeSelected = selectedTasks.any {
        it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
    }
    val allResumableFailed = selectedTasks.any { it.status == DownloadStatus.FAILED } &&
        selectedTasks.none { it.status == DownloadStatus.PAUSED }
    val hasCompletedSelected = selectedTasks.any { it.status == DownloadStatus.COMPLETED }

    Box(modifier = modifier.fillMaxSize()) {
        GyroFloatingPageScaffold(
            modifier = Modifier.fillMaxSize(),
            topBarMode = GyroTopBarMode.Immersive,
            contentMaxWidth = if (viewMode == DownloadsViewMode.GRID) {
                GyroAdaptiveWidthDefaults.VideoGridMaxWidth
            } else {
                GyroAdaptiveWidthDefaults.MediaListMaxWidth
            },
            topBar = {
                DownloadsTopBar(
                    title = when {
                        showActiveQueue -> stringResource(R.string.downloads_queue_title)
                        activeFolder != null -> activeFolder.title
                        else -> stringResource(R.string.downloads_title)
                    },
                    itemCount = when {
                        showActiveQueue -> activeTasks.size
                        activeFolder != null -> activeFolder.tasks.size
                        else -> state.tasks.size
                    },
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
                    onBack = {
                        when {
                            showActiveQueue -> showActiveQueue = false
                            activeFolder != null -> activeFolderKey = null
                            else -> onBack()
                        }
                    },
                    onClearSelection = {
                        isSelectionMode = false
                        selectedIds = emptySet()
                    },
                    onEnterSelection = {
                        showMoreMenu = false
                        isSelectionMode = true
                        selectedIds = emptySet()
                    },
                    onToggleSelectAll = { allSelected ->
                        selectedIds = if (allSelected) emptySet() else visibleTaskIds.toSet()
                    },
                    onEnterSearch = { isSearching = true },
                    onExitSearch = {
                        isSearching = false
                        searchQueryState.clearText()
                    },
                    onShowMoreMenuChange = { showMoreMenu = it },
                    onOpenSettings = { showDownloadSettings = true },
                    onViewModeChange = {
                        viewMode = it
                        showMoreMenu = false
                    },
                    onSelectSortField = { field ->
                        sortField = field
                        sortAscending = field == DownloadsSortField.NAME
                    },
                    onToggleSortDirection = { sortAscending = !sortAscending },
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
                        icon = GyroIcons.Download,
                        title = stringResource(R.string.downloads_empty_title),
                        description = stringResource(R.string.downloads_empty_description),
                    )
                }
            } else {
                DownloadsTaskCollection(
                    contentPadding = contentPadding,
                    viewMode = viewMode,
                    listState = listState,
                    gridState = gridState,
                    isSearching = isSearching,
                    showActiveQueue = showActiveQueue,
                    activeFolder = activeFolder,
                    state = state,
                    queueSummary = queueSummary,
                    activeTasks = activeTasks,
                    libraryEntries = libraryEntries,
                    searchResults = searchResults,
                    selectedIds = selectedIds,
                    isSelectionMode = isSelectionMode,
                    hasBottomFooter = showStorageFooter || showSelectionBar,
                    showNotificationBanner = showNotificationBanner,
                    waitingForWifi = waitingForWifi,
                    onEnableNotifications = openNotificationSettings,
                    onDismissNotificationBanner = { notificationBannerDismissed = true },
                    onOpenQueue = { showActiveQueue = true },
                    onPauseAll = { viewModel.pauseAll() },
                    onResumeAll = {
                        notificationPermissionRequester.requestIfNeeded()
                        if (waitingForWifi) {
                            notify(wifiOnlyWaitingMessage)
                        } else {
                            viewModel.resumeAll()
                        }
                    },
                    onPauseFolder = { folder ->
                        val ids = folder.tasks.filter {
                            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
                        }.map { it.id }
                        if (ids.isNotEmpty()) viewModel.pauseTasks(ids)
                    },
                    onResumeFolder = { folder ->
                        notificationPermissionRequester.requestIfNeeded()
                        if (waitingForWifi) {
                            notify(wifiOnlyWaitingMessage)
                        } else {
                            val ids = folder.tasks.filter {
                                it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
                            }.map { it.id }
                            if (ids.isNotEmpty()) viewModel.resumeTasks(ids)
                        }
                    },
                    onOpenFolder = { folder -> activeFolderKey = folder.key },
                    onFolderLongClick = ::toggleFolderSelection,
                    onTaskClick = handleTaskClick,
                    onTaskLongClick = handleTaskLongClick,
                    onTaskPause = { viewModel.pause(it.id) },
                    onTaskResume = {
                        notificationPermissionRequester.requestIfNeeded()
                        if (waitingForWifi) {
                            notify(wifiOnlyWaitingMessage)
                        } else {
                            viewModel.resume(it.id)
                        }
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = showStorageFooter,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            DownloadsStorageSummary(
                usedBytes = usedBytes,
                availableBytes = availableBytes,
            )
        }

        val selectionActions = if (showSelectionBar) {
            buildList {
                if (canPauseSelected) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Pause,
                            label = pauseActionLabel,
                            onClick = { viewModel.pauseTasks(selectedTasks.map { it.id }) },
                        ),
                    )
                }
                if (canResumeSelected) {
                    add(
                        GyroSelectionActionItem(
                            icon = if (allResumableFailed) GyroIcons.Refresh else GyroIcons.Play,
                            label = if (allResumableFailed) retryActionLabel else resumeActionLabel,
                            onClick = { viewModel.resumeTasks(selectedTasks.map { it.id }) },
                        ),
                    )
                }
                if (hasCompletedSelected) {
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Star,
                            label = favoriteActionLabel,
                            onClick = {
                                favoriteTargets = selectedTasks.filter { it.status == DownloadStatus.COMPLETED }
                            },
                        ),
                    )
                }
                val singleTask = selectedTasks.singleOrNull()
                if (singleTask != null) {
                    if (singleTask.status == DownloadStatus.COMPLETED) {
                        add(
                            GyroSelectionActionItem(
                                icon = GyroIcons.FileSave,
                                label = exportPublicActionLabel,
                                onClick = {
                                    viewModel.exportToPublicDownloads(singleTask.id) { result ->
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
                            GyroSelectionActionItem(
                                icon = GyroIcons.Share,
                                label = shareTitle,
                                onClick = {
                                    shareDownloadedTask(
                                        context,
                                        singleTask,
                                        fileMissingMessage,
                                        shareTitle,
                                        noHandlerMessage,
                                        ::notify,
                                    )
                                },
                            ),
                        )
                        add(
                            GyroSelectionActionItem(
                                icon = GyroIcons.OpenInNew,
                                label = openWithShortLabel,
                                onClick = {
                                    openDownloadedTask(
                                        context,
                                        singleTask,
                                        fileMissingMessage,
                                        openWithTitle,
                                        noHandlerMessage,
                                        ::notify,
                                    )
                                },
                            ),
                        )
                    }
                    add(
                        GyroSelectionActionItem(
                            icon = GyroIcons.Info,
                            label = detailsActionLabel,
                            onClick = { detailTarget = singleTask },
                        ),
                    )
                }
                add(
                    GyroSelectionActionItem(
                        icon = GyroIcons.Delete,
                        label = deleteActionLabel,
                        isDestructive = true,
                        onClick = { showDeleteSelectedConfirm = true },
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

    deleteTarget?.let { task ->
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_delete_title),
            message = stringResource(R.string.downloads_delete_message_fmt, task.fileName),
            confirmText = stringResource(R.string.downloads_delete_confirm),
            onConfirm = {
                deleteTarget = null
                viewModel.remove(task.id)
                notifyDeleted(listOf(task))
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

    if (showDeleteSelectedConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_delete_selected_title),
            message = stringResource(R.string.downloads_delete_selected_message_fmt, selectedTasks.size),
            confirmText = stringResource(R.string.downloads_delete_confirm),
            onConfirm = {
                showDeleteSelectedConfirm = false
                val targets = selectedTasks
                viewModel.removeTasks(targets.map { it.id })
                isSelectionMode = false
                selectedIds = emptySet()
                notifyDeleted(targets)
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

    if (showDownloadSettings) {
        DownloadSettingsSheet(
            wifiOnly = downloadSettings.wifiOnly,
            autoResume = downloadSettings.autoResume,
            maxConcurrentTasks = downloadSettings.maxConcurrentTasks,
            speedLimitKbps = downloadSettings.speedLimitKbps,
            isMeteredNetwork = isMeteredNetwork,
            onWifiOnlyChange = viewModel::setDownloadWifiOnly,
            onAutoResumeChange = viewModel::setDownloadAutoResume,
            onMaxConcurrentChange = viewModel::setDownloadMaxConcurrentTasks,
            onSpeedLimitChange = viewModel::setDownloadSpeedLimitKbps,
            onDismiss = { showDownloadSettings = false },
        )
    }
}

@Composable
private fun DownloadsTopBar(
    title: String,
    itemCount: Int,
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
    onEnterSelection: () -> Unit,
    onToggleSelectAll: (allVisibleSelected: Boolean) -> Unit,
    onEnterSearch: () -> Unit,
    onExitSearch: () -> Unit,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onViewModeChange: (DownloadsViewMode) -> Unit,
    onSelectSortField: (DownloadsSortField) -> Unit,
    onToggleSortDirection: () -> Unit,
) {
    val allVisibleSelected = visibleTaskIds.isNotEmpty() && visibleTaskIds.all { it in selectedIds }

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

    GyroAnimatedSelectionSearchTopBar(
        isSelectionMode = isSelectionMode,
        isSearching = isSearching,
        selectedCount = selectedTasks.size,
        allSelected = allVisibleSelected,
        searchQueryState = searchQueryState,
        searchPlaceholder = stringResource(R.string.downloads_search_hint),
        onBack = onBack,
        onClearSelection = onClearSelection,
        onToggleSelectAll = { onToggleSelectAll(allVisibleSelected) },
        onExitSearch = onExitSearch,
        normalTitleContent = {
            Text(
                text = title,
                style = GyroTypography.TopBarTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (itemCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = itemCount.toString(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.Primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.15f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        },
        normalTrailingContent = { progress, scale, interactive ->
            GyroFloatingTopBarActionButton(
                onClick = { if (interactive) onOpenSettings() },
                icon = GyroIcons.Settings,
                contentDescription = stringResource(R.string.downloads_settings_title),
                tint = GyroColors.TextPrimary.copy(alpha = progress),
                elevationProgress = progress,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
            if (state.tasks.isNotEmpty()) {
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
                Box {
                    GyroFloatingTopBarActionButton(
                        onClick = { if (interactive) onShowMoreMenuChange(true) },
                        icon = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextPrimary.copy(alpha = progress),
                        elevationProgress = progress,
                        modifier = Modifier.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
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
                            GyroFloatingMenuItem(
                                label = stringResource(R.string.action_select),
                                onClick = onEnterSelection,
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = GyroColors.PanelDivider,
                            )
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun DownloadsTaskCollection(
    contentPadding: PaddingValues,
    viewMode: DownloadsViewMode,
    listState: LazyListState,
    gridState: LazyGridState,
    isSearching: Boolean,
    showActiveQueue: Boolean,
    activeFolder: DownloadEntry.Folder?,
    state: DownloadsUiState,
    queueSummary: ActiveQueueSummary?,
    activeTasks: List<DownloadTask>,
    libraryEntries: List<DownloadEntry>,
    searchResults: List<DownloadTask>,
    selectedIds: Set<String>,
    isSelectionMode: Boolean,
    hasBottomFooter: Boolean,
    showNotificationBanner: Boolean,
    waitingForWifi: Boolean,
    onEnableNotifications: () -> Unit,
    onDismissNotificationBanner: () -> Unit,
    onOpenQueue: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onPauseFolder: (DownloadEntry.Folder) -> Unit,
    onResumeFolder: (DownloadEntry.Folder) -> Unit,
    onOpenFolder: (DownloadEntry.Folder) -> Unit,
    onFolderLongClick: (DownloadEntry.Folder) -> Unit,
    onTaskClick: (DownloadTask) -> Unit,
    onTaskLongClick: (DownloadTask) -> Unit,
    onTaskPause: (DownloadTask) -> Unit,
    onTaskResume: (DownloadTask) -> Unit,
) {
    val activeActionLabel = when {
        queueSummary?.hasRunning == true -> stringResource(R.string.downloads_action_pause_all)
        queueSummary?.allResumableFailed == true -> stringResource(R.string.downloads_action_retry_all)
        queueSummary?.hasResumable == true -> stringResource(R.string.downloads_action_resume_all)
        else -> null
    }
    val onActiveAction: (() -> Unit)? = when {
        queueSummary?.hasRunning == true -> onPauseAll
        queueSummary?.hasResumable == true -> onResumeAll
        else -> null
    }
    val layoutDirection = LocalLayoutDirection.current
    val contentModifier = Modifier
        .fillMaxSize()
        .then(if (isSearching) Modifier.imePadding() else Modifier)
    val viewModeMotion = rememberViewModeMotionSpecs()

    @OptIn(ExperimentalSharedTransitionApi::class)
    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = viewMode,
            transitionSpec = { viewModeSharedContentTransform() },
            label = "downloads_view_mode",
        ) { targetMode ->
            val targetIsGrid = targetMode == DownloadsViewMode.GRID
            val listPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection) + if (targetIsGrid) 16.dp else 0.dp,
                end = contentPadding.calculateEndPadding(layoutDirection) + if (targetIsGrid) 16.dp else 0.dp,
                top = contentPadding.calculateTopPadding() + if (targetIsGrid) 7.dp else 4.dp,
                bottom = contentPadding.calculateBottomPadding() + when {
                    hasBottomFooter -> 96.dp
                    targetIsGrid -> 7.dp
                    else -> 24.dp
                },
            )
            val folderIconModifier: @Composable (String) -> Modifier = { key ->
                Modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = key),
                    animatedVisibilityScope = this@AnimatedContent,
                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.Center,
                    ),
                )
            }
            val taskThumbnailModifier: @Composable (String) -> Modifier = { key ->
                Modifier.sharedElement(
                    sharedContentState = rememberSharedContentState(key = key),
                    animatedVisibilityScope = this@AnimatedContent,
                    boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                )
            }
            if (targetIsGrid) {
                DownloadsGridCollection(
                    modifier = contentModifier,
                    gridState = gridState,
                    listPadding = listPadding,
                    isSearching = isSearching,
                    showActiveQueue = showActiveQueue,
                    activeFolder = activeFolder,
                    state = state,
                    queueSummary = queueSummary,
                    activeTasks = activeTasks,
                    libraryEntries = libraryEntries,
                    searchResults = searchResults,
                    selectedIds = selectedIds,
                    isSelectionMode = isSelectionMode,
                    activeActionLabel = activeActionLabel,
                    showNotificationBanner = showNotificationBanner,
                    waitingForWifi = waitingForWifi,
                    onEnableNotifications = onEnableNotifications,
                    onDismissNotificationBanner = onDismissNotificationBanner,
                    onOpenQueue = onOpenQueue,
                    onActiveAction = onActiveAction,
                    onPauseFolder = onPauseFolder,
                    onResumeFolder = onResumeFolder,
                    onOpenFolder = onOpenFolder,
                    onFolderLongClick = onFolderLongClick,
                    onTaskClick = onTaskClick,
                    onTaskLongClick = onTaskLongClick,
                    folderIconModifier = folderIconModifier,
                    taskThumbnailModifier = taskThumbnailModifier,
                )
            } else {
                DownloadsListCollection(
                    modifier = contentModifier,
                    listState = listState,
                    listPadding = listPadding,
                    isSearching = isSearching,
                    showActiveQueue = showActiveQueue,
                    activeFolder = activeFolder,
                    state = state,
                    queueSummary = queueSummary,
                    activeTasks = activeTasks,
                    libraryEntries = libraryEntries,
                    searchResults = searchResults,
                    selectedIds = selectedIds,
                    isSelectionMode = isSelectionMode,
                    activeActionLabel = activeActionLabel,
                    showNotificationBanner = showNotificationBanner,
                    waitingForWifi = waitingForWifi,
                    onEnableNotifications = onEnableNotifications,
                    onDismissNotificationBanner = onDismissNotificationBanner,
                    onOpenQueue = onOpenQueue,
                    onActiveAction = onActiveAction,
                    onPauseFolder = onPauseFolder,
                    onResumeFolder = onResumeFolder,
                    onOpenFolder = onOpenFolder,
                    onFolderLongClick = onFolderLongClick,
                    onTaskClick = onTaskClick,
                    onTaskLongClick = onTaskLongClick,
                    onTaskPause = onTaskPause,
                    onTaskResume = onTaskResume,
                    folderIconModifier = folderIconModifier,
                    taskThumbnailModifier = taskThumbnailModifier,
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun DownloadsGridCollection(
    modifier: Modifier = Modifier,
    gridState: LazyGridState,
    listPadding: PaddingValues,
    isSearching: Boolean,
    showActiveQueue: Boolean,
    activeFolder: DownloadEntry.Folder?,
    state: DownloadsUiState,
    queueSummary: ActiveQueueSummary?,
    activeTasks: List<DownloadTask>,
    libraryEntries: List<DownloadEntry>,
    searchResults: List<DownloadTask>,
    selectedIds: Set<String>,
    isSelectionMode: Boolean,
    activeActionLabel: String?,
    showNotificationBanner: Boolean,
    waitingForWifi: Boolean,
    onEnableNotifications: () -> Unit,
    onDismissNotificationBanner: () -> Unit,
    onOpenQueue: () -> Unit,
    onActiveAction: (() -> Unit)?,
    onPauseFolder: (DownloadEntry.Folder) -> Unit,
    onResumeFolder: (DownloadEntry.Folder) -> Unit,
    onOpenFolder: (DownloadEntry.Folder) -> Unit,
    onFolderLongClick: (DownloadEntry.Folder) -> Unit,
    onTaskClick: (DownloadTask) -> Unit,
    onTaskLongClick: (DownloadTask) -> Unit,
    folderIconModifier: @Composable (String) -> Modifier = { Modifier },
    taskThumbnailModifier: @Composable (String) -> Modifier = { Modifier },
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 152.dp),
        state = gridState,
        modifier = modifier,
        contentPadding = listPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        when {
            isSearching -> {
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
                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                            waitingForWifi = waitingForWifi,
                            thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                                taskThumbnailModifier("download_thumb:${task.id}")
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
            showActiveQueue -> {
                if (activeActionLabel != null && onActiveAction != null) {
                    item(key = "downloads_queue_header", span = { GridItemSpan(maxLineSpan) }) {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_active),
                            actionLabel = activeActionLabel,
                            onActionClick = onActiveAction,
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalPadding = 0.dp,
                        )
                    }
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
                        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        waitingForWifi = waitingForWifi,
                    )
                }
            }
            activeFolder != null -> {
                if (activeFolder.activeCount > 0) {
                    item(key = "downloads_folder_header", span = { GridItemSpan(maxLineSpan) }) {
                        GyroSectionHeader(
                            title = stringResource(
                                R.string.downloads_folder_progress_fmt,
                                activeFolder.completedCount,
                                activeFolder.tasks.size,
                            ),
                            actionLabel = stringResource(
                                if (activeFolder.hasRunningTasks) {
                                    R.string.downloads_action_pause_all
                                } else {
                                    R.string.downloads_action_resume_all
                                },
                            ),
                            onActionClick = {
                                if (activeFolder.hasRunningTasks) {
                                    onPauseFolder(activeFolder)
                                } else {
                                    onResumeFolder(activeFolder)
                                }
                            },
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalPadding = 0.dp,
                        )
                    }
                }
                gridItems(activeFolder.tasks, key = { it.id }) { task ->
                    DownloadTaskGridCard(
                        task = task,
                        speed = state.speeds[task.id],
                        watchProgress = state.progressByTaskId[task.id],
                        selected = task.id in selectedIds,
                        selectionMode = isSelectionMode,
                        onClick = { onTaskClick(task) },
                        onLongClick = { onTaskLongClick(task) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        waitingForWifi = waitingForWifi,
                        thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                            taskThumbnailModifier("download_thumb:${task.id}")
                        } else {
                            Modifier
                        },
                    )
                }
            }
            else -> {
                if (showNotificationBanner) {
                    item(key = "downloads_notification_banner", span = { GridItemSpan(maxLineSpan) }) {
                        DownloadNotificationBanner(
                            onEnable = onEnableNotifications,
                            onDismiss = onDismissNotificationBanner,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
                        )
                    }
                }
                if (queueSummary != null && onActiveAction != null) {
                    item(key = "downloads_queue_summary", span = { GridItemSpan(maxLineSpan) }) {
                        ActiveQueueSummaryCard(
                            summary = queueSummary,
                            onClick = onOpenQueue,
                            onPrimaryAction = onActiveAction,
                            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                        )
                    }
                }
                gridItems(
                    items = libraryEntries,
                    key = { entry ->
                        when (entry) {
                            is DownloadEntry.Folder -> "folder:${entry.key}"
                            is DownloadEntry.Single -> entry.task.id
                        }
                    },
                ) { entry ->
                    when (entry) {
                        is DownloadEntry.Folder -> {
                            val folderSelected = entry.tasks.all { it.id in selectedIds }
                            DownloadFolderGridCard(
                                folder = entry,
                                selected = folderSelected,
                                selectionMode = isSelectionMode,
                                onClick = {
                                    if (isSelectionMode) {
                                        onFolderLongClick(entry)
                                    } else {
                                        onOpenFolder(entry)
                                    }
                                },
                                onLongClick = { onFolderLongClick(entry) },
                                waitingForWifi = waitingForWifi,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                iconModifier = folderIconModifier("download_folder:${entry.key}"),
                            )
                        }
                        is DownloadEntry.Single -> {
                            val task = entry.task
                            DownloadTaskGridCard(
                                task = task,
                                speed = state.speeds[task.id],
                                watchProgress = state.progressByTaskId[task.id],
                                selected = task.id in selectedIds,
                                selectionMode = isSelectionMode,
                                onClick = { onTaskClick(task) },
                                onLongClick = { onTaskLongClick(task) },
                                waitingForWifi = waitingForWifi,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                                    taskThumbnailModifier("download_thumb:${task.id}")
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun DownloadsListCollection(
    modifier: Modifier = Modifier,
    listState: LazyListState,
    listPadding: PaddingValues,
    isSearching: Boolean,
    showActiveQueue: Boolean,
    activeFolder: DownloadEntry.Folder?,
    state: DownloadsUiState,
    queueSummary: ActiveQueueSummary?,
    activeTasks: List<DownloadTask>,
    libraryEntries: List<DownloadEntry>,
    searchResults: List<DownloadTask>,
    selectedIds: Set<String>,
    isSelectionMode: Boolean,
    activeActionLabel: String?,
    showNotificationBanner: Boolean,
    waitingForWifi: Boolean,
    onEnableNotifications: () -> Unit,
    onDismissNotificationBanner: () -> Unit,
    onOpenQueue: () -> Unit,
    onActiveAction: (() -> Unit)?,
    onPauseFolder: (DownloadEntry.Folder) -> Unit,
    onResumeFolder: (DownloadEntry.Folder) -> Unit,
    onOpenFolder: (DownloadEntry.Folder) -> Unit,
    onFolderLongClick: (DownloadEntry.Folder) -> Unit,
    onTaskClick: (DownloadTask) -> Unit,
    onTaskLongClick: (DownloadTask) -> Unit,
    onTaskPause: (DownloadTask) -> Unit,
    onTaskResume: (DownloadTask) -> Unit,
    folderIconModifier: @Composable (String) -> Modifier = { Modifier },
    taskThumbnailModifier: @Composable (String) -> Modifier = { Modifier },
) {
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = listPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        when {
            isSearching -> {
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
                            onPause = { onTaskPause(task) },
                            onResume = { onTaskResume(task) },
                            waitingForWifi = waitingForWifi,
                            showDivider = index < searchResults.lastIndex,
                            thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                                taskThumbnailModifier("download_thumb:${task.id}")
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
            showActiveQueue -> {
                if (activeActionLabel != null && onActiveAction != null) {
                    item(key = "downloads_queue_header") {
                        GyroSectionHeader(
                            title = stringResource(R.string.downloads_section_active),
                            actionLabel = activeActionLabel,
                            onActionClick = onActiveAction,
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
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
                        onPause = { onTaskPause(task) },
                        onResume = { onTaskResume(task) },
                        waitingForWifi = waitingForWifi,
                        showDivider = index < activeTasks.lastIndex,
                    )
                }
            }
            activeFolder != null -> {
                if (activeFolder.activeCount > 0) {
                    item(key = "downloads_folder_header") {
                        GyroSectionHeader(
                            title = stringResource(
                                R.string.downloads_folder_progress_fmt,
                                activeFolder.completedCount,
                                activeFolder.tasks.size,
                            ),
                            actionLabel = stringResource(
                                if (activeFolder.hasRunningTasks) {
                                    R.string.downloads_action_pause_all
                                } else {
                                    R.string.downloads_action_resume_all
                                },
                            ),
                            onActionClick = {
                                if (activeFolder.hasRunningTasks) {
                                    onPauseFolder(activeFolder)
                                } else {
                                    onResumeFolder(activeFolder)
                                }
                            },
                            modifier = Modifier.padding(top = 4.dp),
                            horizontalPadding = 16.dp,
                        )
                    }
                }
                itemsIndexed(items = activeFolder.tasks, key = { _, task -> task.id }) { index, task ->
                    DownloadTaskRow(
                        task = task,
                        speed = state.speeds[task.id],
                        watchProgress = state.progressByTaskId[task.id],
                        selected = task.id in selectedIds,
                        selectionMode = isSelectionMode,
                        onClick = { onTaskClick(task) },
                        onLongClick = { onTaskLongClick(task) },
                        onPause = { onTaskPause(task) },
                        onResume = { onTaskResume(task) },
                        waitingForWifi = waitingForWifi,
                        showDivider = index < activeFolder.tasks.lastIndex,
                        thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                            taskThumbnailModifier("download_thumb:${task.id}")
                        } else {
                            Modifier
                        },
                    )
                }
            }
            else -> {
                if (showNotificationBanner) {
                    item(key = "downloads_notification_banner") {
                        DownloadNotificationBanner(
                            onEnable = onEnableNotifications,
                            onDismiss = onDismissNotificationBanner,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
                if (queueSummary != null && onActiveAction != null) {
                    item(key = "downloads_queue_summary") {
                        ActiveQueueSummaryCard(
                            summary = queueSummary,
                            onClick = onOpenQueue,
                            onPrimaryAction = onActiveAction,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                itemsIndexed(
                    items = libraryEntries,
                    key = { _, entry ->
                        when (entry) {
                            is DownloadEntry.Folder -> "folder:${entry.key}"
                            is DownloadEntry.Single -> entry.task.id
                        }
                    },
                ) { index, entry ->
                    when (entry) {
                        is DownloadEntry.Folder -> {
                            val folderSelected = entry.tasks.all { it.id in selectedIds }
                            DownloadFolderRow(
                                folder = entry,
                                selected = folderSelected,
                                selectionMode = isSelectionMode,
                                onClick = {
                                    if (isSelectionMode) {
                                        onFolderLongClick(entry)
                                    } else {
                                        onOpenFolder(entry)
                                    }
                                },
                                onLongClick = { onFolderLongClick(entry) },
                                waitingForWifi = waitingForWifi,
                                showDivider = index < libraryEntries.lastIndex,
                                iconModifier = folderIconModifier("download_folder:${entry.key}"),
                            )
                        }
                        is DownloadEntry.Single -> {
                            val task = entry.task
                            DownloadTaskRow(
                                task = task,
                                speed = state.speeds[task.id],
                                watchProgress = state.progressByTaskId[task.id],
                                selected = task.id in selectedIds,
                                selectionMode = isSelectionMode,
                                onClick = { onTaskClick(task) },
                                onLongClick = { onTaskLongClick(task) },
                                onPause = { onTaskPause(task) },
                                onResume = { onTaskResume(task) },
                                waitingForWifi = waitingForWifi,
                                showDivider = index < libraryEntries.lastIndex,
                                thumbnailModifier = if (task.status == DownloadStatus.COMPLETED) {
                                    taskThumbnailModifier("download_thumb:${task.id}")
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                }
            }
        }
    }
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

@Composable
private fun DownloadNotificationBanner(
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = GyroShapes.Group,
        color = GyroColors.PanelCard,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Info,
                contentDescription = null,
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.downloads_notification_banner_text),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.downloads_notification_banner_action),
                style = GyroTypography.SectionHeader,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onEnable)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
