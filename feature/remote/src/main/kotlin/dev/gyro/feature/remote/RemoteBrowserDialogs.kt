package dev.gyro.feature.remote

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.overlay.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File
import java.util.Locale

@Composable
internal fun RemoteEntryActionSheet(
    entry: RemoteFileEntry,
    sourceName: String,
    downloadStatus: DownloadStatus?,
    onNavigateToDir: (String) -> Unit,
    onPlay: (RemoteFileEntry) -> Unit,
    onOpenDownloads: (() -> Unit)?,
    onEnqueueDownload: (RemoteFileEntry) -> Unit,
    onAddFavorite: (RemoteFileEntry) -> Unit,
    onViewDetails: (RemoteFileEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val subtitle = if (entry.isDirectory) {
        "$sourceName · ${entry.path}"
    } else {
        formattedSize(entry.sizeBytes)
    }
    MediaActionBottomSheet(
        title = if (entry.isDirectory) entry.name else entry.displayTitle,
        subtitle = subtitle,
        actions = buildList {
            if (entry.isDirectory) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.favorite_open_dir),
                        icon = GyroIcons.FolderOpen,
                        onClick = {
                            onDismiss()
                            onNavigateToDir(entry.path)
                        },
                    ),
                )
            } else if (entry.isPlayableVideo) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_play),
                        icon = GyroIcons.Play,
                        onClick = {
                            onDismiss()
                            onPlay(entry)
                        },
                    ),
                )
                val alreadyInDownloads = downloadStatus == DownloadStatus.COMPLETED ||
                    downloadStatus == DownloadStatus.QUEUED ||
                    downloadStatus == DownloadStatus.DOWNLOADING
                if (alreadyInDownloads && onOpenDownloads != null) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.downloads_action_view),
                            icon = GyroIcons.Download,
                            onClick = {
                                onDismiss()
                                onOpenDownloads()
                            },
                        ),
                    )
                } else if (!alreadyInDownloads) {
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.download_action),
                            icon = GyroIcons.Download,
                            onClick = {
                                onDismiss()
                                onEnqueueDownload(entry)
                            },
                        ),
                    )
                }
            }
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_add_favorite),
                    icon = GyroIcons.Star,
                    onClick = {
                        onDismiss()
                        onAddFavorite(entry)
                    },
                ),
            )
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_view_details),
                    icon = GyroIcons.Info,
                    onClick = {
                        onDismiss()
                        onViewDetails(entry)
                    },
                ),
            )
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun RemoteEntryDetailsDialog(
    entry: RemoteFileEntry,
    offlinePath: String?,
    onDismiss: () -> Unit,
) {
    val formatBadge = if (entry.isPlayableVideo) {
        entry.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase(Locale.US)
    } else {
        null
    }
    val fileRows = listOfNotNull(
        MediaDetailRow(
            label = stringResource(R.string.video_details_filename),
            value = entry.name,
            copyable = true,
        ),
        MediaDetailRow(
            label = stringResource(R.string.media_details_path),
            value = entry.path.ifBlank { "/" },
            copyable = true,
        ),
        offlinePath?.let {
            MediaDetailRow(
                label = stringResource(R.string.downloads_detail_status),
                value = stringResource(R.string.downloads_badge_offline),
            )
        },
        formattedSize(entry.sizeBytes).takeIf { !entry.isDirectory && entry.sizeBytes > 0L }?.let {
            MediaDetailRow(
                label = stringResource(R.string.video_details_size),
                value = it,
            )
        },
        formatBadge?.let {
            MediaDetailRow(
                label = stringResource(R.string.video_details_format),
                value = it,
            )
        },
        formatMediaDateTime(entry.lastModifiedMs)?.let {
            MediaDetailRow(
                label = stringResource(R.string.media_details_modified_time),
                value = it,
            )
        },
    )
    if (!entry.isPlayableVideo) {
        GyroMediaDetailsDialog(
            title = stringResource(R.string.media_details_title),
            rows = fileRows,
            onDismiss = onDismiss,
        )
    } else {
        val probeUri = offlinePath?.let { path ->
            remember(path) { Uri.fromFile(File(path)).toString() }
        }
        val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(probeUri)
        val streamSections = buildStreamDetailSections(streamInfo = streamInfo)
        GyroMediaDetailsDialog(
            title = stringResource(R.string.video_details_title),
            sections = buildList {
                add(MediaDetailSection(stringResource(R.string.media_details_section_file), fileRows))
                addAll(streamSections)
            },
            isLoadingExtra = isProbing,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun RemoteBatchDownloadDialog(
    candidates: List<RemoteFileEntry>,
    skipped: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val totalBytes = candidates.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val baseMessage = if (totalBytes > 0L) {
        stringResource(
            R.string.downloads_batch_confirm_msg_size_fmt,
            candidates.size,
            formattedSize(totalBytes),
        )
    } else {
        stringResource(R.string.downloads_batch_confirm_msg_fmt, candidates.size)
    }
    val message = if (skipped > 0) {
        baseMessage + "\n" + stringResource(R.string.downloads_batch_confirm_skipped_fmt, skipped)
    } else {
        baseMessage
    }
    GyroConfirmDialog(
        title = stringResource(R.string.downloads_batch_confirm_title),
        message = message,
        confirmText = stringResource(R.string.download_action),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
