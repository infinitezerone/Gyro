package dev.gyro.feature.downloads

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.ui.VideoThumbnail
import java.io.File

private enum class DownloadsFilter { ALL, ACTIVE, COMPLETED }

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onPlay: (DownloadTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var actionTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var filter by rememberSaveable { mutableStateOf(DownloadsFilter.ALL) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.MediaListMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.downloads_title),
                onBack = onBack,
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
            val layoutDirection = LocalLayoutDirection.current
            val listPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(layoutDirection),
                end = contentPadding.calculateEndPadding(layoutDirection),
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding() + 24.dp,
            )
            val activeTasks = if (filter == DownloadsFilter.COMPLETED) emptyList() else state.activeTasks
            val completedTasks = if (filter == DownloadsFilter.ACTIVE) emptyList() else state.completedTasks

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "downloads_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GyroChip(
                            label = stringResource(R.string.downloads_filter_all),
                            selected = filter == DownloadsFilter.ALL,
                            onClick = { filter = DownloadsFilter.ALL },
                        )
                        GyroChip(
                            label = stringResource(
                                R.string.downloads_filter_active_fmt,
                                state.activeTasks.size,
                            ),
                            selected = filter == DownloadsFilter.ACTIVE,
                            onClick = { filter = DownloadsFilter.ACTIVE },
                        )
                        GyroChip(
                            label = stringResource(
                                R.string.downloads_filter_completed_fmt,
                                state.completedTasks.size,
                            ),
                            selected = filter == DownloadsFilter.COMPLETED,
                            onClick = { filter = DownloadsFilter.COMPLETED },
                        )
                    }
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
                            onClick = { actionTarget = task },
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
                            onClick = { onPlay(task) },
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

    actionTarget?.let { task ->
        val playLabel = stringResource(R.string.downloads_action_play)
        val pauseLabel = stringResource(R.string.downloads_action_pause)
        val resumeLabel = stringResource(R.string.downloads_action_resume)
        val retryLabel = stringResource(R.string.downloads_action_retry)
        val deleteLabel = stringResource(R.string.downloads_action_delete)
        val actions = buildList {
            when (task.status) {
                DownloadStatus.COMPLETED -> add(
                    MediaActionItem(
                        label = playLabel,
                        icon = GyroIcons.Play,
                        onClick = {
                            actionTarget = null
                            onPlay(task)
                        },
                    ),
                )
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
            subtitle = downloadTaskSummary(task),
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
        )
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTask,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    showDivider: Boolean,
) {
    val context = LocalContext.current
    val percent = task.progressFraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val showProgress = task.status == DownloadStatus.DOWNLOADING ||
        task.status == DownloadStatus.PAUSED ||
        task.status == DownloadStatus.QUEUED
    val badge = when (task.status) {
        DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED -> percent?.let { "$it%" }
        else -> null
    }

    val localPath = task.localPath
    MediaItemCard(
        title = task.fileName,
        subtitle = downloadTaskSummary(task, context),
        onClick = onClick,
        onMoreClick = onMoreClick,
        durationBadge = badge,
        progressFraction = if (showProgress) task.progressFraction else null,
        isCompleted = task.status == DownloadStatus.COMPLETED,
        showDivider = showDivider,
    ) {
        if (task.status == DownloadStatus.COMPLETED && !localPath.isNullOrBlank()) {
            VideoThumbnail(
                uri = remember(localPath) { Uri.fromFile(File(localPath)) },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (task.status == DownloadStatus.FAILED) {
                            GyroColors.Error.copy(alpha = 0.12f)
                        } else {
                            GyroColors.Primary.copy(alpha = 0.12f)
                        },
                    ),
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
}

@Composable
private fun downloadTaskSummary(task: DownloadTask, context: Context = LocalContext.current): String {
    val sourceLabel = downloadSourceLabel(task.sourceKind)
    val detail = downloadTaskDetail(task, context)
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
private fun downloadTaskDetail(task: DownloadTask, context: Context): String {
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
        DownloadStatus.DOWNLOADING -> progressLine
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
