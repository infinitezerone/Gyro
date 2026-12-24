package dev.gyro.core.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.MediaItemGridCard
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import java.util.Locale

@Composable
fun VideoCard(
    item: VideoMediaItem,
    playbackProgress: PlaybackProgress?,
    onClick: () -> Unit,
    onPlayFromStart: () -> Unit,
    modifier: Modifier = Modifier,
    onDelete: () -> Unit = {},
    onAddFavorite: ((uri: String, title: String) -> Unit)? = null,
    showFolderInSubtitle: Boolean = true,
    showDivider: Boolean = false,
    isGrid: Boolean = false,
) {
    var showActionSheet by remember { mutableStateOf(false) }
    var showDetailsDialog by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }

    val (cleanTitle, formatBadge) = remember(item.displayName) {
        parseLocalTitleAndFormat(item.displayName)
    }
    val hasResume = playbackProgress != null && playbackProgress.positionMs > 2000L && !playbackProgress.isCompleted
    val subtitle = item.formattedSize

    if (showActionSheet) {
        val playFromStartLabel = stringResource(R.string.action_play_from_start)
        val viewDetailsLabel = stringResource(R.string.action_view_details)
        val deleteLabel = stringResource(R.string.action_delete)
        val actions = buildList {
            if (hasResume) {
                add(
                    MediaActionItem(
                        label = playFromStartLabel,
                        icon = GyroIcons.Replay,
                        onClick = {
                            showActionSheet = false
                            onPlayFromStart()
                        },
                    ),
                )
            }
            if (onAddFavorite != null) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_add_favorite),
                        icon = GyroIcons.Star,
                        onClick = {
                            showActionSheet = false
                            onAddFavorite(item.uriString, cleanTitle)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = viewDetailsLabel,
                    icon = GyroIcons.Info,
                    onClick = { showDetailsDialog = true },
                ),
            )
            add(
                MediaActionItem(
                    label = deleteLabel,
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = { showConfirmDialog = true },
                ),
            )
        }
        MediaActionBottomSheet(
            title = cleanTitle,
            subtitle = subtitle,
            actions = actions,
            onDismiss = { showActionSheet = false },
        )
    }

    if (showDetailsDialog) {
        VideoDetailsDialog(
            item = item,
            formatBadge = formatBadge,
            onDismiss = { showDetailsDialog = false },
        )
    }

    if (showConfirmDialog) {
        GyroConfirmDialog(
            title = stringResource(R.string.home_delete_video_title),
            message = stringResource(R.string.home_delete_video_confirm_fmt, item.displayName),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = {
                showConfirmDialog = false
                onDelete()
            },
            onDismiss = { showConfirmDialog = false },
            isDestructive = true,
            messageMaxLines = 2,
        )
    }

    val thumbnailUri = remember(item.uriString) { item.uriString.toUri() }
    val durationBadge = item.formattedDuration.takeIf { item.durationMs > 0 }
    val progressFraction = if (hasResume) playbackProgress.progressFraction else null
    val isCompleted = playbackProgress?.isCompleted == true

    if (isGrid) {
        MediaItemGridCard(
            title = cleanTitle,
            subtitle = subtitle,
            durationBadge = durationBadge,
            progressFraction = progressFraction,
            isCompleted = isCompleted,
            onClick = onClick,
            onMoreClick = { showActionSheet = true },
            modifier = modifier,
        ) {
            VideoThumbnail(
                uri = thumbnailUri,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        MediaItemCard(
            title = cleanTitle,
            subtitle = subtitle,
            onClick = onClick,
            modifier = modifier,
            onMoreClick = { showActionSheet = true },
            durationBadge = durationBadge,
            progressFraction = progressFraction,
            isCompleted = isCompleted,
            showDivider = showDivider,
        ) {
            VideoThumbnail(
                uri = thumbnailUri,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun VideoDetailsDialog(
    item: VideoMediaItem,
    formatBadge: String?,
    onDismiss: () -> Unit,
) {
    val resolutionText = if (item.width > 0 && item.height > 0) {
        "${item.width} × ${item.height}"
    } else {
        "--"
    }
    val localDisplayPath = resolveLocalDisplayPath(item)

    val detailRows = listOfNotNull(
        MediaDetailRow(
            label = stringResource(R.string.video_details_filename),
            value = item.displayName,
            copyable = true,
        ),
        localDisplayPath?.let {
            MediaDetailRow(
                label = stringResource(R.string.media_details_path),
                value = it,
                copyable = true,
            )
        },
        MediaDetailRow(
            label = stringResource(R.string.video_details_resolution),
            value = resolutionText,
        ),
        item.formattedDuration.takeIf { item.durationMs > 0L }?.let {
            MediaDetailRow(
                label = stringResource(R.string.video_details_duration),
                value = it,
            )
        },
        MediaDetailRow(
            label = stringResource(R.string.video_details_size),
            value = item.formattedSize,
        ),
        formatBadge?.let {
            MediaDetailRow(
                label = stringResource(R.string.video_details_format),
                value = it,
            )
        },
        formatMediaDateTime(item.dateModified)?.let {
            MediaDetailRow(
                label = stringResource(R.string.media_details_modified_time),
                value = it,
            )
        },
    )

    GyroMediaDetailsDialog(
        title = stringResource(R.string.video_details_title),
        rows = detailRows,
        onDismiss = onDismiss,
    )
}

internal fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

@androidx.annotation.StringRes
internal fun sortOptionLabelRes(order: dev.gyro.core.domain.model.VideoSortOrder): Int = when (order) {
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_DESC -> R.string.sort_date_desc
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_ASC -> R.string.sort_date_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_ASC -> R.string.sort_name_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_DESC -> R.string.sort_name_desc
    dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC -> R.string.sort_size_desc
    dev.gyro.core.domain.model.VideoSortOrder.SIZE_ASC -> R.string.sort_field_size
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_DESC -> R.string.sort_duration_desc
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_ASC -> R.string.sort_field_duration
}

@androidx.annotation.StringRes
internal fun sortShortLabelRes(order: dev.gyro.core.domain.model.VideoSortOrder): Int = when (order) {
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_DESC -> R.string.sort_short_date_desc
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_ASC -> R.string.sort_short_date_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_ASC -> R.string.sort_short_name_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_DESC -> R.string.sort_short_name_desc
    dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC,
    dev.gyro.core.domain.model.VideoSortOrder.SIZE_ASC -> R.string.sort_short_size_desc
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_DESC,
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_ASC -> R.string.sort_short_duration_desc
}

fun resolveLocalDisplayPath(item: VideoMediaItem): String? {
    val key = item.folderKey.orEmpty()
    val folderPath = when {
        key.startsWith("ms:bucket:") -> null
        key.startsWith("ms:") -> key.removePrefix("ms:").trim('/').takeIf { it.isNotBlank() }
        key.startsWith("saf:") -> key.removePrefix("saf:").substringAfter(':', "").trim('/').takeIf { it.isNotBlank() }
        key.isNotBlank() && !key.contains("://") -> key.trim('/').takeIf { it.isNotBlank() }
        else -> null
    }
    return folderPath?.let { "/$it" } ?: item.folderName.takeIf { it.isNotBlank() }
}

