package dev.gyro.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.home.VideoThumbnail
import java.util.Locale

@Composable
internal fun VideoCard(
    item: VideoMediaItem,
    playbackProgress: PlaybackProgress?,
    onClick: () -> Unit,
    onPlayFromStart: () -> Unit,
    onDelete: () -> Unit = {},
    onAddFavorite: ((uri: String, title: String) -> Unit)? = null,
    showFolderInSubtitle: Boolean = true,
    showDivider: Boolean = false,
) {
    var showActionSheet by remember { mutableStateOf(false) }
    var showDetailsDialog by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }

    val (cleanTitle, formatBadge) = remember(item.displayName) {
        parseLocalTitleAndFormat(item.displayName)
    }
    val accentBadge = item.resolutionBadge?.takeIf { it == "4K" || it == "8K" }
    val inlineResolution = item.resolutionBadge?.takeIf { accentBadge == null }
    val hasResume = playbackProgress != null && playbackProgress.positionMs > 2000L && !playbackProgress.isCompleted
    val remainingMs = if (hasResume) (item.durationMs - playbackProgress.positionMs).coerceAtLeast(0L) else 0L
    val subtitle = if (hasResume && remainingMs > 0L) {
        listOfNotNull(
            stringResource(R.string.home_remaining_time, formatDuration(remainingMs)),
            item.formattedSize,
            inlineResolution,
        ).joinToString(" · ")
    } else {
        listOfNotNull(
            item.folderName.takeIf { showFolderInSubtitle && it.isNotBlank() },
            item.formattedSize,
            inlineResolution,
        ).joinToString(" · ")
    }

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
                        onClick = onPlayFromStart,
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
        GyroAlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text(item.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(R.string.home_delete_video_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmDialog = false
                        onDelete()
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = GyroColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
                }
            }
        )
    }

    MediaItemCard(
        title = cleanTitle,
        subtitle = subtitle,
        onClick = onClick,
        onMoreClick = { showActionSheet = true },
        accentBadge = accentBadge,
        durationBadge = item.formattedDuration.takeIf { item.durationMs > 0 },
        progressFraction = if (hasResume) playbackProgress.progressFraction else null,
        isCompleted = playbackProgress?.isCompleted == true,
        showDivider = showDivider,
    ) {
        val thumbnailUri = remember(item.uriString) { item.uriString.toUri() }
        VideoThumbnail(
            uri = thumbnailUri,
            modifier = Modifier.fillMaxSize(),
        )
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
    val detailRows = listOfNotNull(
        stringResource(R.string.video_details_filename) to item.displayName,
        item.folderName.takeIf { it.isNotBlank() }?.let { stringResource(R.string.video_details_folder) to it },
        stringResource(R.string.video_details_resolution) to resolutionText,
        (stringResource(R.string.video_details_duration) to item.formattedDuration).takeIf { item.durationMs > 0L },
        stringResource(R.string.video_details_size) to item.formattedSize,
        formatBadge?.let { stringResource(R.string.video_details_format) to it },
    )

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.video_details_title),
                style = GyroTypography.DialogTitle,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                detailRows.forEach { (label, value) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            color = GyroColors.TextSecondary,
                        )
                        Text(
                            text = value,
                            fontSize = 13.5.sp,
                            color = GyroColors.TextPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_confirm), color = GyroColors.PrimaryLight)
            }
        },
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
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_DESC -> R.string.sort_duration_desc
}

@androidx.annotation.StringRes
internal fun sortShortLabelRes(order: dev.gyro.core.domain.model.VideoSortOrder): Int = when (order) {
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_DESC -> R.string.sort_short_date_desc
    dev.gyro.core.domain.model.VideoSortOrder.DATE_MODIFIED_ASC -> R.string.sort_short_date_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_ASC -> R.string.sort_short_name_asc
    dev.gyro.core.domain.model.VideoSortOrder.NAME_DESC -> R.string.sort_short_name_desc
    dev.gyro.core.domain.model.VideoSortOrder.SIZE_DESC -> R.string.sort_short_size_desc
    dev.gyro.core.domain.model.VideoSortOrder.DURATION_DESC -> R.string.sort_short_duration_desc
}

