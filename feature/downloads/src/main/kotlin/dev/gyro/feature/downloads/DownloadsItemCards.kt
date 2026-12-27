package dev.gyro.feature.downloads

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.selection.GyroSelectionCheckBadge
import dev.gyro.core.designsystem.component.media.MediaFolderGridCard
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.component.media.MediaItemGridCard
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.ui.VideoThumbnail
import java.io.File

@Composable
internal fun DownloadsStorageSummary(
    usedBytes: Long,
    availableBytes: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val safeUsed = usedBytes.coerceAtLeast(0L)
    val safeAvailable = availableBytes.coerceAtLeast(0L)
    val total = (safeUsed + safeAvailable).coerceAtLeast(1L)
    val usedFraction = (safeUsed.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = GyroColors.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LinearProgressIndicator(
                    progress = { usedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                    color = GyroColors.Primary.copy(alpha = 0.78f),
                    trackColor = GyroColors.PanelTrack,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
        Text(
                    text = stringResource(
                        R.string.downloads_storage_footer_fmt,
                        Formatter.formatShortFileSize(context, safeUsed),
                        Formatter.formatShortFileSize(context, safeAvailable),
                    ),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextMuted,
                )
            }
        }
    }
}

@Composable
internal fun ActiveQueueSummaryCard(
    summary: ActiveQueueSummary,
    onClick: () -> Unit,
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFailedState = !summary.hasRunning && summary.allResumableFailed
    val accentTint = when {
        isFailedState -> GyroColors.Error
        summary.waitingForWifi -> GyroColors.TextSecondary
        summary.hasRunning -> GyroColors.Primary
        else -> GyroColors.TextSecondary
    }
    val title = when {
        summary.waitingForWifi -> stringResource(R.string.downloads_queue_waiting_wifi_fmt, summary.totalCount)
        summary.downloadingCount > 0 -> stringResource(R.string.downloads_queue_downloading_fmt, summary.downloadingCount)
        summary.queuedCount > 0 -> stringResource(R.string.downloads_queue_queued_fmt, summary.queuedCount)
        summary.allResumableFailed -> stringResource(R.string.downloads_queue_failed_fmt, summary.failedCount)
        else -> stringResource(R.string.downloads_queue_paused_fmt, summary.pausedCount)
    }
    val speedLabel = if (summary.bytesPerSecond > 0L && !summary.waitingForWifi) {
        stringResource(
            R.string.downloads_speed_fmt,
            Formatter.formatShortFileSize(context, summary.bytesPerSecond),
        )
    } else {
        null
    }
    val etaLabel = if (summary.etaSeconds != null && !summary.waitingForWifi) {
        stringResource(R.string.downloads_eta_fmt, formatEta(summary.etaSeconds))
    } else {
        null
    }
    val countLabel = stringResource(R.string.playlist_item_count_fmt, summary.totalCount)
    val subtitle = remember(summary, speedLabel, etaLabel, countLabel) {
        buildList {
            if (speedLabel != null) add(speedLabel)
            if (etaLabel != null) add(etaLabel)
            summary.progressFraction?.let { add("${(it * 100).toInt()}%") }
            if (isEmpty()) {
                add(countLabel)
            }
        }.joinToString(" · ")
    }
    val actionLabel = when {
        summary.hasRunning -> stringResource(R.string.downloads_action_pause_all)
        summary.allResumableFailed -> stringResource(R.string.downloads_action_retry_all)
        else -> stringResource(R.string.downloads_action_resume_all)
    }
    val progress = summary.progressFraction

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.985f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        shape = GyroShapes.Group,
        color = if (isFailedState) {
            GyroColors.Error.copy(alpha = 0.10f)
        } else {
            GyroColors.PanelCard
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (summary.downloadingCount > 0 && !summary.waitingForWifi) {
                        if (progress != null) {
                            CircularProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.size(38.dp),
                                color = GyroColors.Primary,
                                trackColor = GyroColors.PanelTrack,
                                strokeWidth = 2.5.dp,
                                strokeCap = StrokeCap.Round,
                                gapSize = 0.dp,
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(38.dp),
                                color = GyroColors.Primary,
                                trackColor = GyroColors.PanelTrack,
                                strokeWidth = 2.5.dp,
                                strokeCap = StrokeCap.Round,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isFailedState) {
                                        GyroColors.Error.copy(alpha = 0.14f)
                                    } else {
                                        GyroColors.PanelTrack
                                    },
                                ),
                        )
                    }
                    Icon(
                        imageVector = when {
                            isFailedState -> GyroIcons.Error
                            summary.waitingForWifi -> GyroIcons.Cloud
                            summary.hasRunning -> GyroIcons.Download
                            else -> GyroIcons.Pause
                        },
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = GyroTypography.CardTitle,
                        color = GyroColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                        color = if (isFailedState) GyroColors.Error else GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = actionLabel,
                    style = GyroTypography.SectionHeader,
                    color = if (isFailedState) GyroColors.Error else GyroColors.Primary,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (isFailedState) {
                                GyroColors.Error.copy(alpha = 0.14f)
                            } else {
                                GyroColors.Primary.copy(alpha = 0.12f)
                            },
                        )
                        .clickable(role = Role.Button, onClick = onPrimaryAction)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )

                Spacer(modifier = Modifier.width(4.dp))

                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (summary.downloadingCount > 0 && !summary.waitingForWifi && progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = GyroColors.Primary,
                    trackColor = GyroColors.PanelTrack,
                    strokeCap = StrokeCap.Round,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
    }
}

@Composable
internal fun DownloadFolderRow(
    folder: DownloadEntry.Folder,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    waitingForWifi: Boolean = false,
    showDivider: Boolean = false,
    iconModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val subtitle = downloadFolderSubtitle(
        folder = folder,
        waitingForWifi = waitingForWifi,
        context = context,
    )
    Column(modifier = modifier.fillMaxWidth()) {
        MediaFolderRow(
            name = folder.title,
            subtitle = subtitle,
            onClick = onClick,
            onLongClick = onLongClick,
            showDivider = false,
            showChevron = !selectionMode,
            iconModifier = iconModifier,
            trailing = when {
                selectionMode -> {
                    {
                        GyroSelectionCheckBadge(
                            selected = selected,
                            onThumbnail = false,
                        )
                    }
                }
                folder.hasFailedTasks && !folder.hasRunningTasks -> {
                    {
                        Icon(
                            imageVector = GyroIcons.Error,
                            contentDescription = null,
                            tint = GyroColors.Error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                folder.hasRunningTasks -> {
                    {
                        val progress = folder.progressFraction
                        if (progress != null && !waitingForWifi) {
                            CircularProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.size(18.dp),
                                color = GyroColors.Primary,
                                trackColor = GyroColors.PanelTrack,
                                strokeWidth = 2.dp,
                                strokeCap = StrokeCap.Round,
                                gapSize = 0.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (waitingForWifi) GyroIcons.Cloud else GyroIcons.Download,
                                contentDescription = null,
                                tint = if (waitingForWifi) GyroColors.TextSecondary else GyroColors.Primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                else -> null
            },
        )
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 82.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
        }
    }
}

@Composable
internal fun DownloadFolderGridCard(
    folder: DownloadEntry.Folder,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    waitingForWifi: Boolean = false,
    iconModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val subtitle = downloadFolderSubtitle(
        folder = folder,
        waitingForWifi = waitingForWifi,
        context = context,
    )
    val previewPath = remember(folder.tasks) {
        folder.tasks.firstNotNullOfOrNull {
            if (it.status == DownloadStatus.COMPLETED) it.localPath?.takeIf(String::isNotBlank) else null
        }
    }
    Box(modifier = modifier) {
        MediaFolderGridCard(
            name = folder.title,
            subtitle = subtitle,
            onClick = onClick,
            onLongClick = onLongClick,
            iconModifier = iconModifier,
            previewContent = previewPath?.let { path ->
                {
                    VideoThumbnail(
                        uri = remember(path) { Uri.fromFile(File(path)) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            },
        )
        if (selectionMode) {
            SelectionBadgeOverlay(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
internal fun DownloadTaskRow(
    task: DownloadTask,
    speed: DownloadSpeed?,
    watchProgress: PlaybackProgress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    waitingForWifi: Boolean = false,
    thumbnailModifier: Modifier = Modifier,
) {
    if (task.status == DownloadStatus.COMPLETED) {
        CompletedDownloadTaskRow(
            task = task,
            watchProgress = watchProgress,
            selected = selected,
            selectionMode = selectionMode,
            onClick = onClick,
            onLongClick = onLongClick,
            showDivider = showDivider,
            modifier = modifier,
            thumbnailModifier = thumbnailModifier,
        )
    } else {
        ActiveDownloadTaskRow(
            task = task,
            speed = speed,
            selected = selected,
            selectionMode = selectionMode,
            onClick = onClick,
            onLongClick = onLongClick,
            onPause = onPause,
            onResume = onResume,
            showDivider = showDivider,
            modifier = modifier,
            waitingForWifi = waitingForWifi,
        )
    }
}

@Composable
private fun CompletedDownloadTaskRow(
    task: DownloadTask,
    watchProgress: PlaybackProgress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    thumbnailModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isWatched = watchProgress?.isCompleted == true
    val watchBar = watchProgress?.takeIf { !it.isCompleted && it.progressFraction > 0f }?.progressFraction
    val localPath = task.localPath

    MediaItemCard(
        title = task.fileName,
        subtitle = downloadCompactSubtitle(task, speed = null, context = context),
        onClick = onClick,
        modifier = modifier,
        onMoreClick = null,
        onLongClick = onLongClick,
        accentBadge = if (isWatched) stringResource(R.string.downloads_badge_watched) else null,
        progressFraction = watchBar,
        showDivider = showDivider,
        thumbnailModifier = thumbnailModifier,
        trailing = if (selectionMode) {
            {
                GyroSelectionCheckBadge(
                    selected = selected,
                    onThumbnail = false,
                )
            }
        } else {
            null
        },
    ) {
        DownloadThumbnailOrIcon(task = task, localPath = localPath)
    }
}

/**
 * Dedicated task-progress row for QUEUED / DOWNLOADING / PAUSED / FAILED items.
 * Replaces the oversized 16:9 gray placeholder card and repeated `⋮` ellipsis with a compact
 * status icon, wider title block, and single trailing primary control (progress+pause / resume / retry).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActiveDownloadTaskRow(
    task: DownloadTask,
    speed: DownloadSpeed?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    waitingForWifi: Boolean = false,
) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFailed = task.status == DownloadStatus.FAILED
    val isDownloading = task.status == DownloadStatus.DOWNLOADING
    val isQueued = task.status == DownloadStatus.QUEUED
    val isPaused = task.status == DownloadStatus.PAUSED
    val fraction = task.progressFraction

    val leadingTint = if (isFailed) GyroColors.Error else GyroColors.Primary
    val leadingBg = when {
        isFailed -> GyroColors.Error.copy(alpha = 0.12f)
        isPaused -> GyroColors.SurfaceVariant
        else -> GyroColors.Primary.copy(alpha = 0.12f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(interactionSource = interactionSource, pressedScale = 0.985f)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. Compact 48dp status icon slot
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(leadingBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when (task.status) {
                        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> GyroIcons.Download
                        DownloadStatus.PAUSED -> GyroIcons.Pause
                        DownloadStatus.FAILED -> GyroIcons.Error
                        DownloadStatus.COMPLETED -> GyroIcons.Play
                    },
                    contentDescription = null,
                    tint = if (isPaused) GyroColors.TextSecondary else leadingTint,
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            // 2. Vertically centered title + compact subtitle + slim bar
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = task.fileName,
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = downloadCompactSubtitle(
                    task = task,
                    speed = speed,
                    waitingForWifi = waitingForWifi,
                    context = context,
                ),
                    style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                    color = if (isFailed) GyroColors.Error else GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isDownloading || isPaused || (isQueued && fraction != null)) {
                    val barColor = when {
                        isDownloading -> GyroColors.Primary
                        else -> GyroColors.TextMuted.copy(alpha = 0.55f)
                    }
                    val trackColor = GyroColors.PanelTrack
                    val barModifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = barModifier,
                            color = barColor,
                            trackColor = trackColor,
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                    } else if (isDownloading) {
                        LinearProgressIndicator(
                            modifier = barModifier,
                            color = barColor,
                            trackColor = trackColor,
                            strokeCap = StrokeCap.Round,
                        )
                    }
                }
            }

            // 3. Single primary action control (or selection check badge in multi-select mode)
            Spacer(modifier = Modifier.width(12.dp))
            if (selectionMode) {
                GyroSelectionCheckBadge(
                    selected = selected,
                    onThumbnail = false,
                )
            } else {
                ActiveTaskPrimaryAction(
                    status = task.status,
                    fraction = fraction,
                    onPause = onPause,
                    onResume = onResume,
                )
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
        }
    }
}

@Composable
private fun ActiveTaskPrimaryAction(
    status: DownloadStatus,
    fraction: Float?,
    onPause: () -> Unit,
    onResume: () -> Unit,
) {
    when (status) {
        DownloadStatus.DOWNLOADING -> {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onPause),
                contentAlignment = Alignment.Center,
            ) {
                if (fraction != null) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.size(34.dp),
                        color = GyroColors.Primary,
                        trackColor = GyroColors.PanelTrack,
                        strokeWidth = 2.5.dp,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        color = GyroColors.Primary,
                        trackColor = GyroColors.PanelTrack,
                        strokeWidth = 2.5.dp,
                        strokeCap = StrokeCap.Round,
                    )
                }
                Icon(
                    imageVector = GyroIcons.Pause,
                    contentDescription = stringResource(R.string.downloads_action_pause),
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        DownloadStatus.QUEUED -> {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .then(
                        if (fraction == null) {
                            Modifier.background(GyroColors.PanelTrack)
                        } else {
                            Modifier
                        },
                    )
                    .clickable(role = Role.Button, onClick = onPause),
                contentAlignment = Alignment.Center,
            ) {
                if (fraction != null) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.size(34.dp),
                        color = GyroColors.TextSecondary,
                        trackColor = GyroColors.PanelTrack,
                        strokeWidth = 2.5.dp,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                    )
                }
                Icon(
                    imageVector = GyroIcons.Pause,
                    contentDescription = stringResource(R.string.downloads_action_pause),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(if (fraction != null) 16.dp else 18.dp),
                )
            }
        }
        DownloadStatus.PAUSED -> {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Primary.copy(alpha = 0.12f))
                    .clickable(role = Role.Button, onClick = onResume),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Play,
                    contentDescription = stringResource(R.string.downloads_action_resume),
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        DownloadStatus.FAILED -> {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Error.copy(alpha = 0.12f))
                    .clickable(role = Role.Button, onClick = onResume),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Refresh,
                    contentDescription = stringResource(R.string.downloads_action_retry),
                    tint = GyroColors.Error,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        DownloadStatus.COMPLETED -> Unit
    }
}

@Composable
private fun SelectionBadgeOverlay(
    selected: Boolean,
    modifier: Modifier = Modifier,
) = GyroSelectionCheckBadge(selected = selected, modifier = modifier)

@Composable
internal fun DownloadTaskGridCard(
    task: DownloadTask,
    speed: DownloadSpeed?,
    watchProgress: PlaybackProgress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    waitingForWifi: Boolean = false,
    thumbnailModifier: Modifier = Modifier,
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
        subtitle = downloadCompactSubtitle(
            task = task,
            speed = speed,
            waitingForWifi = waitingForWifi,
            context = context,
        ),
        accentBadge = if (isWatched) stringResource(R.string.downloads_badge_watched) else null,
        progressFraction = watchBarFraction,
        topEndBadge = if (selectionMode) null else badge,
        onClick = onClick,
        onMoreClick = null,
        onLongClick = onLongClick,
        thumbnailBackground = if (task.status == DownloadStatus.FAILED) {
            GyroColors.Error.copy(alpha = 0.12f)
        } else {
            GyroColors.Primary.copy(alpha = 0.12f)
        },
        modifier = modifier,
        thumbnailModifier = thumbnailModifier,
    ) {
        DownloadThumbnailOrIcon(task = task, localPath = localPath)
        if (selectionMode) {
            SelectionBadgeOverlay(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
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
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> GyroIcons.Download
                    DownloadStatus.PAUSED -> GyroIcons.Pause
                    DownloadStatus.FAILED -> GyroIcons.Error
                    DownloadStatus.COMPLETED -> GyroIcons.Play
                },
                contentDescription = null,
                tint = if (task.status == DownloadStatus.FAILED) GyroColors.Error else GyroColors.Primary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}
