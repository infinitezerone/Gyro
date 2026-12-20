package dev.gyro.core.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.expressivePress
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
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

    if (isGrid) {
        VideoGridCard(
            item = item,
            cleanTitle = cleanTitle,
            subtitle = subtitle,
            accentBadge = accentBadge,
            durationBadge = item.formattedDuration.takeIf { item.durationMs > 0 },
            progressFraction = if (hasResume) playbackProgress.progressFraction else null,
            isCompleted = playbackProgress?.isCompleted == true,
            onClick = onClick,
            onLongClick = { showActionSheet = true },
            modifier = modifier,
        )
    } else {
        MediaItemCard(
            title = cleanTitle,
            subtitle = subtitle,
            onClick = onClick,
            modifier = modifier,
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoGridCard(
    item: VideoMediaItem,
    cleanTitle: String,
    subtitle: String,
    accentBadge: String?,
    durationBadge: String?,
    progressFraction: Float?,
    isCompleted: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val activeProgress = progressFraction?.takeIf { it > 0f && !isCompleted }
    val hasProgressBar = activeProgress != null
    val thumbnailShape = remember { RoundedCornerShape(12.dp) }
    val thumbnailUri = remember(item.uriString) { item.uriString.toUri() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.97f,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(thumbnailShape)
                .background(GyroColors.SurfaceVariant),
        ) {
            VideoThumbnail(
                uri = thumbnailUri,
                modifier = Modifier.fillMaxSize(),
            )

            if (isCompleted) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                        .padding(4.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }

            if (!durationBadge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = 6.dp,
                            bottom = if (hasProgressBar) 8.dp else 6.dp,
                        )
                        .background(Color.Black.copy(alpha = 0.76f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 5.dp, vertical = 1.5.dp),
                ) {
                    Text(
                        text = durationBadge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            if (activeProgress != null) {
                LinearProgressIndicator(
                    progress = { activeProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter),
                    color = GyroColors.Primary,
                    trackColor = Color.White.copy(alpha = 0.22f),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = cleanTitle,
            fontSize = 13.5.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!accentBadge.isNullOrBlank()) {
                Text(
                    text = accentBadge,
                    style = GyroTypography.Badge,
                    color = GyroColors.PrimaryLight,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.12f))
                        .padding(horizontal = 4.5.dp, vertical = 1.dp),
                )
            }
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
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

