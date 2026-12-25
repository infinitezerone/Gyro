package dev.gyro.feature.downloads

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaDetailSection
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.ui.buildPlaybackDetailSection
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File

@Composable
internal fun DownloadTaskActionSheet(
    task: DownloadTask,
    speed: DownloadSpeed?,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onExportPublic: () -> Unit,
    onOpenWith: () -> Unit,
    onShare: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDetails: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val playLabel = stringResource(R.string.downloads_action_play)
    val favoriteLabel = stringResource(R.string.action_add_favorite)
    val exportPublicLabel = stringResource(R.string.downloads_action_export_public)
    val openWithLabel = stringResource(R.string.downloads_action_open_with)
    val shareLabel = stringResource(R.string.downloads_action_share)
    val pauseLabel = stringResource(R.string.downloads_action_pause)
    val resumeLabel = stringResource(R.string.downloads_action_resume)
    val retryLabel = stringResource(R.string.downloads_action_retry)
    val detailsLabel = stringResource(R.string.downloads_action_details)
    val deleteLabel = stringResource(R.string.downloads_action_delete)

    val actions = buildList {
        when (task.status) {
            DownloadStatus.COMPLETED -> {
                add(MediaActionItem(label = playLabel, icon = GyroIcons.Play, onClick = onPlay))
                add(MediaActionItem(label = favoriteLabel, icon = GyroIcons.Star, onClick = onFavorite))
                add(MediaActionItem(label = exportPublicLabel, icon = GyroIcons.Save, onClick = onExportPublic))
                add(MediaActionItem(label = openWithLabel, icon = GyroIcons.OpenInNew, onClick = onOpenWith))
                add(MediaActionItem(label = shareLabel, icon = GyroIcons.Share, onClick = onShare))
            }
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> add(
                MediaActionItem(label = pauseLabel, icon = GyroIcons.Pause, onClick = onPause),
            )
            DownloadStatus.PAUSED -> add(
                MediaActionItem(label = resumeLabel, icon = GyroIcons.Refresh, onClick = onResume),
            )
            DownloadStatus.FAILED -> add(
                MediaActionItem(label = retryLabel, icon = GyroIcons.Refresh, onClick = onResume),
            )
        }
        add(MediaActionItem(label = detailsLabel, icon = GyroIcons.Info, onClick = onDetails))
        add(
            MediaActionItem(
                label = deleteLabel,
                icon = GyroIcons.Delete,
                isDestructive = true,
                onClick = onDelete,
            ),
        )
    }

    MediaActionBottomSheet(
        title = task.fileName,
        subtitle = downloadTaskSummary(task, speed),
        actions = actions,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun DownloadTaskDetailsDialog(
    task: DownloadTask,
    watchProgress: PlaybackProgress?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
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
        add(MediaDetailRow(stringResource(R.string.media_details_source), downloadSourceLabel(task.sourceKind)))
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
        val pathLabel = if (task.sourceKind == DownloadSourceKind.HTTP_URL) {
            R.string.media_details_link
        } else {
            R.string.media_details_path
        }
        add(MediaDetailRow(stringResource(pathLabel), task.path, copyable = true))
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
    val playbackSection = buildPlaybackDetailSection(watchProgress)
    GyroMediaDetailsDialog(
        title = stringResource(R.string.video_details_title),
        sections = buildList {
            add(MediaDetailSection(stringResource(R.string.media_details_section_task), taskRows))
            addAll(streamSections)
            playbackSection?.let(::add)
        },
        isLoadingExtra = isProbing,
        onDismiss = onDismiss,
    )
}
