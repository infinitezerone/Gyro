package dev.gyro.feature.downloads

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.MediaItemGridCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.ui.VideoThumbnail
import java.io.File

@Composable
internal fun DownloadsFilterRow(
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
internal fun DownloadsStorageSummary(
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
internal fun DownloadTaskRow(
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
internal fun DownloadTaskGridCard(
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
