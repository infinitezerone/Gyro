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
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.overlay.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.component.media.MediaItemGridCard
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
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
    onMoreClick: (() -> Unit)? = null,
    showDivider: Boolean = false,
    isGrid: Boolean = false,
    thumbnailModifier: Modifier = Modifier,
) {
    val (cleanTitle, formatBadge) = remember(item.displayName) {
        parseLocalTitleAndFormat(item.displayName)
    }
    val hasResume = playbackProgress != null && playbackProgress.positionMs > 2000L && !playbackProgress.isCompleted
    val subtitle = item.formattedSize

    val effectiveOnMoreClick: () -> Unit
    if (onMoreClick != null) {
        effectiveOnMoreClick = onMoreClick
    } else {
        var showActionSheet by remember { mutableStateOf(false) }
        var showDetailsDialog by remember { mutableStateOf(false) }
        var showConfirmDialog by remember { mutableStateOf(false) }

        VideoItemActionOverlays(
            item = item,
            playbackProgress = playbackProgress,
            showActionSheet = showActionSheet,
            showDetailsDialog = showDetailsDialog,
            showConfirmDialog = showConfirmDialog,
            onPlayFromStart = onPlayFromStart,
            onAddFavorite = onAddFavorite,
            onDelete = onDelete,
            onOpenDetails = { showDetailsDialog = true },
            onOpenDeleteConfirm = { showConfirmDialog = true },
            onDismissActionSheet = { showActionSheet = false },
            onDismissDetails = { showDetailsDialog = false },
            onDismissConfirm = { showConfirmDialog = false },
            cachedCleanTitle = cleanTitle,
            cachedFormatBadge = formatBadge,
        )
        effectiveOnMoreClick = { showActionSheet = true }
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
            onMoreClick = effectiveOnMoreClick,
            modifier = modifier,
            thumbnailModifier = thumbnailModifier,
        ) {
            VideoThumbnail(
                uri = thumbnailUri,
                crossfade = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else {
        MediaItemCard(
            title = cleanTitle,
            subtitle = subtitle,
            onClick = onClick,
            modifier = modifier,
            onMoreClick = effectiveOnMoreClick,
            durationBadge = durationBadge,
            progressFraction = progressFraction,
            isCompleted = isCompleted,
            showDivider = showDivider,
            thumbnailModifier = thumbnailModifier,
        ) {
            VideoThumbnail(
                uri = thumbnailUri,
                crossfade = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun VideoItemActionOverlays(
    item: VideoMediaItem,
    playbackProgress: PlaybackProgress?,
    showActionSheet: Boolean,
    showDetailsDialog: Boolean,
    showConfirmDialog: Boolean,
    onPlayFromStart: () -> Unit,
    onAddFavorite: ((uri: String, title: String) -> Unit)?,
    onDelete: () -> Unit,
    onOpenDetails: () -> Unit,
    onOpenDeleteConfirm: () -> Unit,
    onDismissActionSheet: () -> Unit,
    onDismissDetails: () -> Unit,
    onDismissConfirm: () -> Unit,
    cachedCleanTitle: String? = null,
    cachedFormatBadge: String? = null,
) {
    if (!showActionSheet && !showDetailsDialog && !showConfirmDialog) return

    val parsed = remember(item.displayName, cachedCleanTitle, cachedFormatBadge) {
        if (cachedCleanTitle != null) {
            cachedCleanTitle to cachedFormatBadge
        } else {
            parseLocalTitleAndFormat(item.displayName)
        }
    }
    val cleanTitle = parsed.first
    val formatBadge = parsed.second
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
                            onDismissActionSheet()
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
                            onDismissActionSheet()
                            onAddFavorite(item.uriString, cleanTitle)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = viewDetailsLabel,
                    icon = GyroIcons.Info,
                    onClick = onOpenDetails,
                ),
            )
            add(
                MediaActionItem(
                    label = deleteLabel,
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = onOpenDeleteConfirm,
                ),
            )
        }
        MediaActionBottomSheet(
            title = cleanTitle,
            subtitle = subtitle,
            actions = actions,
            onDismiss = onDismissActionSheet,
        )
    }

    if (showDetailsDialog) {
        VideoDetailsDialog(
            item = item,
            formatBadge = formatBadge,
            playbackProgress = playbackProgress,
            onDismiss = onDismissDetails,
        )
    }

    if (showConfirmDialog) {
        GyroConfirmDialog(
            title = stringResource(R.string.home_delete_video_title),
            message = stringResource(R.string.home_delete_video_confirm_fmt, item.displayName),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = {
                onDismissConfirm()
                onDelete()
            },
            onDismiss = onDismissConfirm,
            isDestructive = true,
            messageMaxLines = 2,
        )
    }
}

@Composable
internal fun VideoDetailsDialog(
    item: VideoMediaItem,
    formatBadge: String?,
    onDismiss: () -> Unit,
    playbackProgress: PlaybackProgress? = null,
) {
    val localDisplayPath = resolveLocalDisplayPath(item)
    val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(item.uriString)

    val fileRows = listOfNotNull(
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
    val streamSections = buildStreamDetailSections(
        streamInfo = streamInfo,
        width = item.width,
        height = item.height,
        durationMs = item.durationMs,
    )
    val playbackSection = buildPlaybackDetailSection(playbackProgress)

    GyroMediaDetailsDialog(
        title = stringResource(R.string.video_details_title),
        sections = buildList {
            add(MediaDetailSection(stringResource(R.string.media_details_section_file), fileRows))
            addAll(streamSections)
            playbackSection?.let(::add)
        },
        isLoadingExtra = isProbing,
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

