package dev.gyro.feature.home.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.home.VideoThumbnail

@Composable
fun ContinueWatchingRow(
    inProgressVideos: List<Pair<VideoMediaItem, PlaybackProgress>>,
    onPlayVideo: (VideoMediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (inProgressVideos.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.home_continue_watching),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(inProgressVideos, key = { it.first.uriString }) { (videoItem, progress) ->
                val thumbnailUri = remember(videoItem.uriString) { videoItem.uriString.toUri() }
                val cleanTitle = remember(videoItem.displayName) {
                    parseLocalTitleAndFormat(videoItem.displayName).first
                }
                val remainingMs = (videoItem.durationMs - progress.positionMs).coerceAtLeast(0L)
                val remainingText = if (remainingMs > 0L) {
                    stringResource(R.string.home_remaining_time, formatDuration(remainingMs))
                } else {
                    videoItem.formattedDuration
                }

                GyroCard(
                    onClick = { onPlayVideo(videoItem) },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.width(168.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .background(GyroColors.SurfaceVariant),
                    ) {
                        if (progress.isRemotePlayback) {
                            // 远程/网络流没有 MediaStore 缩略图：主色占位 + 来源图标。
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(GyroColors.Primary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = if (videoItem.uriString.startsWith("gyrosmb://", ignoreCase = true)) {
                                        GyroIcons.FolderOpen
                                    } else {
                                        GyroIcons.Globe
                                    },
                                    contentDescription = null,
                                    tint = GyroColors.Primary,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        } else {
                            VideoThumbnail(
                                uri = thumbnailUri,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        // 剩余时长标签（贴底进度条存在时向上错开 7dp 避免贴近）
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = 4.dp,
                                    bottom = if (progress.durationMs > 0L) 7.dp else 4.dp,
                                )
                                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = remainingText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
                            )
                        }

                        // 进度条（贴底回旋翠绿）
                        if (progress.durationMs > 0L) {
                            LinearProgressIndicator(
                                progress = { progress.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .align(Alignment.BottomCenter),
                                color = GyroColors.Primary,
                                trackColor = Color.White.copy(alpha = 0.2f),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = cleanTitle,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (videoItem.folderName.isNotBlank()) {
                            Text(
                                text = videoItem.folderName,
                                fontSize = 11.sp,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
