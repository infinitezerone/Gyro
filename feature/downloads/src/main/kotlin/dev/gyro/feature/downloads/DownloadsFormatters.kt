package dev.gyro.feature.downloads

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.platform.formatDownloadErrorMessage
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.VideoFileTypes
import java.io.File
import java.util.Locale

internal enum class DownloadsViewMode { LIST, GRID }

internal enum class DownloadsSortField { TIME, NAME, SIZE }

internal fun sortTasks(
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

internal fun downloadStatusRes(status: DownloadStatus): Int = when (status) {
    DownloadStatus.QUEUED -> R.string.downloads_status_queued
    DownloadStatus.DOWNLOADING -> R.string.downloads_status_downloading
    DownloadStatus.PAUSED -> R.string.downloads_status_paused
    DownloadStatus.COMPLETED -> R.string.downloads_status_completed
    DownloadStatus.FAILED -> R.string.downloads_status_failed
}

@Composable
internal fun downloadTaskSummary(
    task: DownloadTask,
    speed: DownloadSpeed?,
    context: Context = LocalContext.current,
): String {
    val sourceLabel = downloadSourceLabel(task.sourceKind)
    val detail = downloadTaskDetail(task, speed, context)
    return if (detail.isBlank()) sourceLabel else "$detail · $sourceLabel"
}

/**
 * Compact subtitle for list rows (at most 2 key pieces of info to avoid truncation).
 */
@Composable
internal fun downloadCompactSubtitle(
    task: DownloadTask,
    speed: DownloadSpeed?,
    waitingForWifi: Boolean = false,
    context: Context = LocalContext.current,
): String {
    val downloadedLabel = remember(task.downloadedBytes) {
        Formatter.formatShortFileSize(context, task.downloadedBytes.coerceAtLeast(0L))
    }
    val totalLabel = remember(task.totalBytes) {
        task.totalBytes.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
    }
    val sizeProgress = if (totalLabel != null) "$downloadedLabel / $totalLabel" else downloadedLabel
    return when (task.status) {
        DownloadStatus.QUEUED -> listOf(
            stringResource(
                if (waitingForWifi) R.string.downloads_status_waiting_wifi else R.string.downloads_status_queued,
            ),
            downloadSourceLabel(task.sourceKind),
        ).joinToString(" · ")
        DownloadStatus.DOWNLOADING -> {
            val speedLabel = speed?.let {
                stringResource(
                    R.string.downloads_speed_fmt,
                    Formatter.formatShortFileSize(context, it.bytesPerSecond.coerceAtLeast(0L)),
                )
            }
            if (speedLabel != null) {
                "$sizeProgress · $speedLabel"
            } else {
                listOf(stringResource(R.string.downloads_status_downloading), sizeProgress).joinToString(" · ")
            }
        }
        DownloadStatus.PAUSED -> listOf(
            stringResource(R.string.downloads_status_paused),
            sizeProgress,
        ).joinToString(" · ")
        DownloadStatus.COMPLETED -> listOfNotNull(
            totalLabel,
            downloadSourceLabel(task.sourceKind),
        ).joinToString(" · ")
        DownloadStatus.FAILED -> formatDownloadErrorMessage(context, task.errorMessage)
            ?: stringResource(R.string.downloads_status_failed)
    }
}

@Composable
internal fun downloadSourceLabel(kind: DownloadSourceKind): String = stringResource(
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
            formatDownloadErrorMessage(context, task.errorMessage),
        ).joinToString(" · ")
    }
}

@Composable
internal fun downloadFolderSubtitle(
    folder: DownloadEntry.Folder,
    waitingForWifi: Boolean = false,
    context: Context = LocalContext.current,
): String {
    val sizeText = folder.totalBytes.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
    if (folder.activeCount > 0) {
        val progressText = stringResource(
            R.string.downloads_folder_progress_fmt,
            folder.completedCount,
            folder.tasks.size,
        )
        val statusText = when {
            waitingForWifi && folder.hasRunningTasks -> stringResource(R.string.downloads_status_waiting_wifi)
            folder.hasFailedTasks -> stringResource(R.string.downloads_status_failed)
            folder.hasRunningTasks -> folder.progressFraction?.let { "${(it * 100).toInt()}%" }
                ?: stringResource(R.string.downloads_status_downloading)
            else -> stringResource(R.string.downloads_status_paused)
        }
        return "$progressText · $statusText"
    }
    if (folder.tasks.size == 1) {
        val singleName = folder.tasks.first().fileName
        return listOfNotNull(singleName, sizeText).joinToString(" · ")
    }
    val countText = stringResource(R.string.playlist_item_count_fmt, folder.tasks.size)
    return listOfNotNull(countText, sizeText).joinToString(" · ")
}

internal fun formatEta(seconds: Long): String {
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

internal fun localVideoMimeType(fileName: String): String =
    VideoFileTypes.videoMimeTypeForFileNameOrNull(fileName) ?: "video/*"

internal fun shareableFileUri(context: Context, task: DownloadTask): Uri? {
    val path = task.localPath ?: return null
    val file = File(path)
    if (!file.isFile) return null
    return runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}
