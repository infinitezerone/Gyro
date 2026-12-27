package dev.gyro.feature.downloads

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.platform.formatDownloadErrorMessage
import dev.gyro.core.designsystem.component.overlay.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.ui.buildPlaybackDetailSection
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File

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
        formatDownloadErrorMessage(context, task.errorMessage)?.let {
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
