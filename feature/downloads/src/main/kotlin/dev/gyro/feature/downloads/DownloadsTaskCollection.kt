package dev.gyro.feature.downloads

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask

@Composable
internal fun DownloadsTaskCollection(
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
