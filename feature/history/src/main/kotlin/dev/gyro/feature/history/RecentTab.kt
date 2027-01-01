package dev.gyro.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.formatResolutionLabel
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.time.formatDuration
import dev.gyro.core.ui.VideoThumbnail
import dev.gyro.core.ui.component.media.StreamThumbnailImage
import dev.gyro.core.ui.component.history.HistoryBucketHeader
import dev.gyro.core.ui.component.history.extractHistoryHost
import dev.gyro.core.ui.component.history.formatHistoryItemTime
import dev.gyro.core.ui.component.history.groupByHistoryBucket
import dev.gyro.core.ui.formatStreamSubtitle
import kotlinx.coroutines.launch

/** Record filter dimension of the Recent tab. */
enum class RecentFilter { ALL, LOCAL, REMOTE }

/**
 * Recent playback records: full playback history (local + remote sources + network streams) grouped by today / yesterday / earlier.
 * GyroChip filters + MediaItemCard rows + ⋮ action sheet.
 */
@Composable
fun RecentTab(
    history: List<PlaybackProgress>,
    onPlayItem: (PlaybackProgress) -> Unit,
    onPlayFromStart: (PlaybackProgress) -> Unit,
    onDeleteItem: (PlaybackProgress) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onAddFavorite: ((PlaybackProgress) -> Unit)? = null,
    canOpenFolder: (PlaybackProgress) -> Boolean = { false },
    onOpenFolder: ((PlaybackProgress) -> Unit)? = null,
    onViewDetails: ((PlaybackProgress) -> Unit)? = null,
    offlineUris: Set<String> = emptySet(),
    initialFilter: RecentFilter = RecentFilter.ALL,
    nowMs: Long = System.currentTimeMillis(),
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var filter by rememberSaveable(initialFilter) { mutableStateOf(initialFilter) }
    var actionTarget by remember { mutableStateOf<PlaybackProgress?>(null) }

    val filtered = remember(history, filter) {
        when (filter) {
            RecentFilter.ALL -> history
            RecentFilter.LOCAL -> history.filterNot { it.isRemotePlayback }
            RecentFilter.REMOTE -> history.filter { it.isRemotePlayback }
        }
    }

    val groups = remember(filtered, nowMs) {
        groupByHistoryBucket(filtered, timestampOf = { it.lastPlayedTimestamp }, nowMs = nowMs)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(key = "filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.home_recent_filter_all),
                    selected = filter == RecentFilter.ALL,
                    onClick = { filter = RecentFilter.ALL },
                )
                GyroChip(
                    label = stringResource(R.string.home_recent_filter_local),
                    selected = filter == RecentFilter.LOCAL,
                    onClick = { filter = RecentFilter.LOCAL },
                )
                GyroChip(
                    label = stringResource(R.string.home_recent_filter_remote),
                    selected = filter == RecentFilter.REMOTE,
                    onClick = { filter = RecentFilter.REMOTE },
                )
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty") {
                GyroEmptyState(
                    icon = GyroIcons.History,
                    title = stringResource(R.string.home_recent_empty),
                )
            }
        } else {
            groups.forEach { group ->
                item(key = "recent_bucket_header_${group.bucket.name}") {
                    HistoryBucketHeader(
                        bucket = group.bucket,
                        count = group.items.size,
                    )
                }
                itemsIndexed(
                    items = group.items,
                    key = { _, item -> item.uriString },
                ) { index, record ->
                    RecentRecordRow(
                        record = record,
                        isOffline = record.uriString in offlineUris || record.identity in offlineUris,
                        nowMs = nowMs,
                        onClick = { onPlayItem(record) },
                        onMoreClick = { actionTarget = record },
                        showDivider = index < group.items.lastIndex,
                    )
                }
            }
            item(key = "recent_bottom_spacer") {
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    actionTarget?.let { record ->
        val hasResume = record.positionMs > 2000L && !record.isCompleted
        val actions = buildList {
            if (hasResume) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_play_from_start),
                        icon = GyroIcons.Replay,
                        onClick = {
                            actionTarget = null
                            onPlayFromStart(record)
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
                            actionTarget = null
                            onAddFavorite(record)
                        },
                    ),
                )
            }
            if (onOpenFolder != null && canOpenFolder(record)) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_open_containing_folder),
                        icon = GyroIcons.FolderOpen,
                        onClick = {
                            actionTarget = null
                            onOpenFolder(record)
                        },
                    ),
                )
            }
            if (record.isNetworkStream && !RemoteUri.isRemoteUri(record.uriString)) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_copy_link),
                        icon = GyroIcons.ContentCopy,
                        onClick = {
                            actionTarget = null
                            coroutineScope.launch {
                                clipboard.setPlainText(record.uriString)
                            }
                        },
                    ),
                )
            }
            if (onViewDetails != null) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_view_details),
                        icon = GyroIcons.Info,
                        onClick = {
                            actionTarget = null
                            onViewDetails(record)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = stringResource(R.string.action_remove_history),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        actionTarget = null
                        onDeleteItem(record)
                    },
                ),
            )
        }
        MediaActionBottomSheet(
            title = record.title.ifBlank { record.uriString.substringAfterLast('/') },
            subtitle = recentRecordSubtitle(record, nowMs = nowMs).takeIf { it.isNotBlank() },
            actions = actions,
            onDismiss = { actionTarget = null },
        )
    }
}

@Composable
private fun RecentRecordRow(
    record: PlaybackProgress,
    isOffline: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    showDivider: Boolean,
) {
    val hasResume = record.positionMs > 2000L && !record.isCompleted
    val durationBadge = when {
        record.durationMs > 0L -> formatDuration(record.durationMs)
        record.isNetworkStream -> stringResource(R.string.network_stream_live_badge)
        else -> null
    }
    MediaItemCard(
        title = record.title.ifBlank { record.uriString.substringAfterLast('/') },
        subtitle = recentRecordSubtitle(record, nowMs = nowMs),
        onClick = onClick,
        onMoreClick = onMoreClick,
        accentBadge = if (isOffline) stringResource(R.string.downloads_badge_offline) else null,
        durationBadge = durationBadge,
        progressFraction = if (hasResume && record.durationMs > 0L) record.progressFraction else null,
        isCompleted = record.isCompleted,
        showDivider = showDivider,
    ) {
        if (record.isRemotePlayback) {
            StreamThumbnailImage(
                uriString = record.uriString,
                modifier = Modifier.fillMaxSize(),
                fallback = {
                    // Remote/network streams have no MediaStore thumbnail and no cached screenshot yet: dominant-color placeholder + source icon.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(GyroColors.Primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (RemoteUri.type(record.uriString) == RemoteSourceType.SMB) {
                                GyroIcons.FolderOpen
                            } else {
                                GyroIcons.Globe
                            },
                            contentDescription = null,
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                },
            )
        } else {
            VideoThumbnail(
                uri = remember(record.uriString) { record.uriString.toUri() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun recentRecordSubtitle(
    record: PlaybackProgress,
    nowMs: Long,
): String {
    val streamHost = remember(record.uriString) { extractHistoryHost("", record.uriString) }
    val sourceLabel = when (RemoteUri.type(record.uriString)) {
        RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
        RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
        RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
        null -> if (record.isNetworkStream) {
            streamHost.ifBlank { formatStreamSubtitle(record.uriString) }
        } else {
            null
        }
    }
    val resolutionLabel = remember(record.videoWidth, record.videoHeight) {
        formatResolutionLabel(record.videoWidth, record.videoHeight)
    }
    val timeLabel = remember(record.lastPlayedTimestamp, nowMs) {
        formatHistoryItemTime(record.lastPlayedTimestamp, nowMs = nowMs)
    }
    return listOfNotNull(
        sourceLabel?.takeIf { it.isNotBlank() },
        resolutionLabel,
        timeLabel,
    ).joinToString(" · ")
}

/** 'Continue watching' card data for remote/network stream records: no MediaStore metadata, filled from the history record itself. */
internal fun PlaybackProgress.toContinueItem(): VideoMediaItem = VideoMediaItem(
    id = uriString.hashCode().toLong(),
    uriString = uriString,
    displayName = title.ifBlank { uriString.substringAfterLast('/') },
    durationMs = durationMs,
    sizeBytes = 0,
    width = videoWidth,
    height = videoHeight,
    dateModified = lastPlayedTimestamp,
    folderName = "",
)
