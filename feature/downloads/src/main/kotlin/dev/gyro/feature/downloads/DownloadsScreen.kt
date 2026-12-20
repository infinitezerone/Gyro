package dev.gyro.feature.downloads

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask

@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onBack: () -> Unit,
    onPlay: (DownloadTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }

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
                start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding() + 24.dp,
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = listPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.activeTasks.isNotEmpty()) {
                    item(key = "downloads_active_header") {
                        GyroSectionHeader(title = stringResource(R.string.downloads_section_active))
                    }
                    items(items = state.activeTasks, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            onPlay = { onPlay(task) },
                            onPause = { viewModel.pause(task.id) },
                            onResume = { viewModel.resume(task.id) },
                            onRemove = { deleteTarget = task },
                        )
                    }
                }
                if (state.completedTasks.isNotEmpty()) {
                    item(key = "downloads_completed_header") {
                        GyroSectionHeader(title = stringResource(R.string.downloads_section_completed))
                    }
                    items(items = state.completedTasks, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            onPlay = { onPlay(task) },
                            onPause = {},
                            onResume = {},
                            onRemove = { deleteTarget = task },
                        )
                    }
                }
            }
        }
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
private fun DownloadTaskCard(
    task: DownloadTask,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val downloadedLabel = remember(task.downloadedBytes) {
        Formatter.formatShortFileSize(context, task.downloadedBytes.coerceAtLeast(0L))
    }
    val totalLabel = remember(task.totalBytes) {
        task.totalBytes.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
    }
    val percent = task.progressFraction?.let { (it * 100).toInt() }
    val statusText = when (task.status) {
        DownloadStatus.QUEUED -> stringResource(R.string.downloads_status_queued)
        DownloadStatus.DOWNLOADING -> stringResource(R.string.downloads_status_downloading)
        DownloadStatus.PAUSED -> stringResource(R.string.downloads_status_paused)
        DownloadStatus.COMPLETED -> stringResource(R.string.downloads_status_completed)
        DownloadStatus.FAILED -> listOfNotNull(
            stringResource(R.string.downloads_status_failed),
            task.errorMessage?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    val statusColor = when (task.status) {
        DownloadStatus.FAILED -> GyroColors.Error
        DownloadStatus.COMPLETED -> GyroColors.AccentGreenStrong
        else -> GyroColors.TextSecondary
    }
    val showProgress = task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.PAUSED

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = GyroShapes.Card,
        color = GyroColors.PanelCard,
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, top = 10.dp, end = 4.dp, bottom = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                ) {
                    Text(
                        text = task.fileName,
                        color = GyroColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (task.status == DownloadStatus.COMPLETED && totalLabel != null) {
                            "${stringResource(R.string.downloads_status_completed)} · $totalLabel"
                        } else {
                            statusText
                        },
                        color = statusColor,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DownloadTaskActions(
                    task = task,
                    onPlay = onPlay,
                    onPause = onPause,
                    onResume = onResume,
                    onRemove = onRemove,
                )
            }
            if (showProgress) {
                Spacer(Modifier.height(8.dp))
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { task.progressFraction ?: 0f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 12.dp)
                            .height(4.dp),
                        color = GyroColors.Primary,
                        trackColor = GyroColors.PanelTrack,
                    )
                } else if (task.status == DownloadStatus.DOWNLOADING) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 12.dp)
                            .height(4.dp),
                        color = GyroColors.Primary,
                        trackColor = GyroColors.PanelTrack,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (percent != null && totalLabel != null) {
                        stringResource(R.string.downloads_progress_fmt, downloadedLabel, totalLabel, percent)
                    } else {
                        stringResource(R.string.downloads_progress_unknown_fmt, downloadedLabel)
                    },
                    color = GyroColors.TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun DownloadTaskActions(
    task: DownloadTask,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRemove: () -> Unit,
) {
    Row {
        when (task.status) {
            DownloadStatus.COMPLETED -> DownloadActionButton(
                icon = GyroIcons.Play,
                contentDescription = stringResource(R.string.downloads_action_play),
                onClick = onPlay,
            )
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> DownloadActionButton(
                icon = GyroIcons.Pause,
                contentDescription = stringResource(R.string.downloads_action_pause),
                onClick = onPause,
            )
            DownloadStatus.PAUSED, DownloadStatus.FAILED -> DownloadActionButton(
                icon = GyroIcons.Refresh,
                contentDescription = stringResource(
                    if (task.status == DownloadStatus.FAILED) {
                        R.string.downloads_action_retry
                    } else {
                        R.string.downloads_action_resume
                    },
                ),
                onClick = onResume,
            )
        }
        DownloadActionButton(
            icon = GyroIcons.Delete,
            contentDescription = stringResource(R.string.downloads_action_delete),
            onClick = onRemove,
        )
    }
}

@Composable
private fun DownloadActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = GyroColors.TextSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}
