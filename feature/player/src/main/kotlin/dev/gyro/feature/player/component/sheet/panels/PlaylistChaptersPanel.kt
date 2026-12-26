package dev.gyro.feature.player.component.sheet.panels

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoader
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.player.isDownloadablePlaybackItem
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerChaptersPanelUiState
import dev.gyro.feature.player.PlayerPlaylistPanelUiState
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.icon.GyroIcons

/**
 * 播放列表选集 (PlaylistPanel)
 */
@Composable
internal fun PlaylistPanelContent(
    state: PlayerPlaylistPanelUiState,
    callbacks: PlayerSheetCallbacks,
    modifier: Modifier = Modifier,
    isEditing: Boolean = false,
) {
    if (state.playlist.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp, horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.playlist_empty),
                color = GyroColors.TextSecondary,
                fontSize = 14.sp
            )
        }
    } else {
        val listState = rememberLazyListState()
        LaunchedEffect(state.currentPlaylistIndex) {
            if (state.currentPlaylistIndex in state.playlist.indices) {
                listState.animateScrollToItem(state.currentPlaylistIndex)
            }
        }

        val context = LocalContext.current
        val localThumbnailLoader = remember(context) { VideoThumbnailLoader.get(context) }
        val remoteThumbnailLoader = remember(context) { RemoteThumbnailLoader.get(context) }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = modifier.fillMaxWidth(),
        ) {
            itemsIndexed(
                items = state.playlist,
                key = { index, item -> "${item.uriString}_$index" },
            ) { index, item ->
                val isCurrent = index == state.currentPlaylistIndex
                val rowShape = RoundedCornerShape(12.dp)
                val thumbShape = RoundedCornerShape(8.dp)
                val isLocalUri = item.uriString.startsWith("content://", ignoreCase = true) ||
                    item.uriString.startsWith("file://", ignoreCase = true)
                val remoteThumb = item.thumbnailUrl?.takeIf { it.isNotBlank() }
                val history = state.playlistProgress[item.uriString]
                val effectiveDurationMs = if (isCurrent) {
                    state.durationMs.takeIf { it > 0L }
                        ?: item.durationMs.takeIf { it > 0L }
                        ?: history?.durationMs
                        ?: 0L
                } else {
                    item.durationMs.takeIf { it > 0L } ?: history?.durationMs ?: 0L
                }
                val effectivePositionMs = if (isCurrent) {
                    state.currentTimePosMs
                } else {
                    history?.positionMs ?: 0L
                }
                val progressFraction = when {
                    effectiveDurationMs <= 0L -> 0f
                    isCurrent -> (effectivePositionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                    history?.isCompleted == true -> 1f
                    effectivePositionMs > 2_000L ->
                        (effectivePositionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                    else -> 0f
                }
                val subtitleText = when {
                    effectiveDurationMs > 0L && (isCurrent || effectivePositionMs > 2_000L) ->
                        "${formatDuration(effectivePositionMs.coerceAtMost(effectiveDurationMs))} / ${formatDuration(effectiveDurationMs)}"
                    effectiveDurationMs > 0L -> formatDuration(effectiveDurationMs)
                    else -> ""
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rowShape)
                        .background(
                            if (isCurrent) GyroColors.Primary.copy(alpha = 0.14f) else Color.Transparent,
                        )
                        .let { base ->
                            if (isEditing || isCurrent) base else base.clickable { callbacks.onSelectPlaylistItem(index) }
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 96.dp, height = 54.dp)
                            .clip(thumbShape)
                            .background(GyroColors.PanelTrack)
                            .then(
                                if (isCurrent) {
                                    Modifier.border(1.5.dp, GyroColors.Primary, thumbShape)
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!isCurrent) {
                            Icon(
                                imageVector = GyroIcons.Movie,
                                contentDescription = null,
                                tint = GyroColors.TextMuted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        when {
                            remoteThumb != null -> {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(remoteThumb)
                                        .size(192, 108)
                                        .crossfade(true)
                                        .build(),
                                    imageLoader = remoteThumbnailLoader,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            isLocalUri -> {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(item.uriString.toUri())
                                        .size(192, 108)
                                        .crossfade(true)
                                        .build(),
                                    imageLoader = localThumbnailLoader,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        if (isCurrent) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.36f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = GyroIcons.Play,
                                    contentDescription = stringResource(R.string.playlist_current_playing),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        if (effectiveDurationMs > 0L) {
                            Text(
                                text = formatDuration(effectiveDurationMs),
                                fontSize = 10.sp,
                                color = Color.White,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontFeatureSettings = "tnum",
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(
                                        start = 4.dp,
                                        end = 4.dp,
                                        bottom = if (progressFraction > 0f) 5.dp else 4.dp,
                                    )
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.72f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                        if (progressFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .height(2.5.dp)
                                    .background(Color.White.copy(alpha = 0.28f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progressFraction)
                                        .height(2.5.dp)
                                        .background(GyroColors.Primary),
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.displayName,
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isCurrent) GyroColors.Primary else GyroColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitleText.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = subtitleText,
                                fontSize = 11.sp,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontFeatureSettings = "tnum",
                                ),
                            )
                        }
                    }
                    if (isEditing) {
                        val canMoveUp = index > 0
                        val canMoveDown = index < state.playlist.lastIndex
                        val canRemove = !isCurrent
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { callbacks.onMovePlaylistItem(index, index - 1) },
                                enabled = canMoveUp,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = GyroIcons.ArrowUpward,
                                    contentDescription = stringResource(R.string.playlist_move_up),
                                    tint = if (canMoveUp) {
                                        GyroColors.TextSecondary
                                    } else {
                                        GyroColors.TextSecondary.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { callbacks.onMovePlaylistItem(index, index + 1) },
                                enabled = canMoveDown,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = GyroIcons.ArrowDownward,
                                    contentDescription = stringResource(R.string.playlist_move_down),
                                    tint = if (canMoveDown) {
                                        GyroColors.TextSecondary
                                    } else {
                                        GyroColors.TextSecondary.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { callbacks.onRemovePlaylistItem(index) },
                                enabled = canRemove,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = GyroIcons.Delete,
                                    contentDescription = stringResource(R.string.playlist_remove_item),
                                    tint = if (canRemove) {
                                        GyroColors.Error
                                    } else {
                                        GyroColors.TextSecondary.copy(alpha = 0.35f)
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    val downloadPlaylistItem = callbacks.onDownloadPlaylistItem
                    if (!isEditing && downloadPlaylistItem != null && isDownloadablePlaybackItem(item)) {
                        IconButton(
                            onClick = {
                                downloadPlaylistItem(index)
                                Toast.makeText(
                                    context,
                                    R.string.download_queued_message,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                imageVector = GyroIcons.ArrowDownward,
                                contentDescription = stringResource(R.string.download_action),
                                tint = GyroColors.TextSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 章节列表 (ChaptersPanel)
 */
@Composable
internal fun ChaptersPanelContent(
    state: PlayerChaptersPanelUiState,
    callbacks: PlayerSheetCallbacks,
    modifier: Modifier = Modifier
) {
    if (state.chapters.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chapter_empty),
                color = GyroColors.TextSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    } else {
        val activeIndex = if (state.currentChapterIndex in state.chapters.indices) {
            state.currentChapterIndex
        } else {
            state.chapters.indexOfLast { it.timeMs <= state.currentTimePosMs }.coerceAtLeast(0)
        }

        val listState = rememberLazyListState()
        LaunchedEffect(activeIndex) {
            if (activeIndex in state.chapters.indices) {
                listState.animateScrollToItem(activeIndex)
            }
        }

        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxWidth()
        ) {
            itemsIndexed(
                items = state.chapters,
                key = { index, ch -> "${ch.timeMs}_$index" },
            ) { index, chapter ->
                val isCurrent = index == activeIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { callbacks.onSelectChapter(index) }
                        .background(
                            if (isCurrent) GyroColors.Primary.copy(alpha = 0.12f)
                            else Color.Transparent
                        )
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCurrent) {
                        Icon(
                            imageVector = GyroIcons.Play,
                            contentDescription = stringResource(R.string.chapter_current_badge),
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.width(24.dp),
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = chapter.title.ifBlank { "Chapter ${index + 1}" },
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCurrent) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = chapter.formattedTime,
                            fontSize = 12.sp,
                            color = if (isCurrent) GyroColors.PrimaryLight.copy(alpha = 0.8f) else GyroColors.TextSecondary,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }

                    if (isCurrent) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = GyroColors.Primary.copy(alpha = 0.15f),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.chapter_current_badge),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GyroColors.PrimaryLight,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
