package dev.gyro.feature.downloads

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.platform.hasNotificationPermission
import dev.gyro.core.designsystem.component.platform.rememberNotificationPermissionRequester
import dev.gyro.core.designsystem.component.selection.GyroAnimatedFloatingSelectionBar
import dev.gyro.core.designsystem.component.selection.GyroSelectionActionItem
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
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
