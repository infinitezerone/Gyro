package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.feature.home.component.parseLocalTitleAndFormat

private fun createMockVideos(): List<VideoMediaItem> {
    val sampleUri1 = "content://media/external/video/media/1".toUri()
    val sampleUri2 = "content://media/external/video/media/2".toUri()
    val sampleUri3 = "content://media/external/video/media/3".toUri()

    return listOf(
        VideoMediaItem(
            id = 1L,
            uriString = sampleUri1.toString(),
            displayName = "【JoJo SBR】黄金回旋 铁球的轨迹 1080p 60fps.mp4",
            durationMs = 596000L,
            sizeBytes = 285000000L,
            width = 1920,
            height = 1080,
            dateModified = System.currentTimeMillis() / 1000,
            folderName = "JoJo"
        ),
        VideoMediaItem(
            id = 2L,
            uriString = sampleUri2.toString(),
            displayName = "Tears of Steel 4K HDR.mkv",
            durationMs = 734000L,
            sizeBytes = 850000000L,
            width = 3840,
            height = 2160,
            dateModified = System.currentTimeMillis() / 1000,
            folderName = "4K Demos"
        ),
        VideoMediaItem(
            id = 3L,
            uriString = sampleUri3.toString(),
            displayName = "Sintel 1080p Animated Short.webm",
            durationMs = 888000L,
            sizeBytes = 150000000L,
            width = 1920,
            height = 1080,
            dateModified = System.currentTimeMillis() / 1000,
            folderName = "Anime"
        )
    )
}

private fun createMockState(): Pair<HomeUiState, List<PlaybackProgress>> {
    val mockVideos = createMockVideos()
    val sampleUri1 = "content://media/external/video/media/1".toUri()

    val mockPlaybackMap = mapOf(
        sampleUri1.toString() to PlaybackProgress(
            uriString = sampleUri1.toString(),
            positionMs = 325000L,
            durationMs = 596000L,
            lastPlayedTimestamp = System.currentTimeMillis()
        )
    )

    val mockRecentStreams = listOf(
        PlaybackProgress(
            uriString = "https://live.stream.net/hls/live.m3u8",
            positionMs = 0L,
            durationMs = 0L,
            lastPlayedTimestamp = System.currentTimeMillis(),
            title = "CCTV-1 4K Live",
        )
    )

    val mockState = HomeUiState(
        mediaFeed = MediaFeedState.Ready(
            rawVideos = mockVideos,
            filteredVideos = mockVideos,
            folders = listOf(FolderId("JoJo"), FolderId("4K Demos"), FolderId("Anime")),
            effectiveSelectedFolder = null,
            playbackMap = mockPlaybackMap,
        ),
        hasPermission = true,
        searchQuery = "",
        isSearching = false,
    )

    return mockState to mockRecentStreams
}

@Preview(
    name = "Home Screen - Dark Mode (Zeppeli Violet & Gold)",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFF0F0E17
)
@Composable
fun HomeScreenPreview() {
    val (mockState, mockRecentStreams) = createMockState()

    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background)
        ) {
            HomeContent(
                uiState = mockState,
                history = mockRecentStreams,
                favoritesOverview = FavoritesOverview(0, 0),
                remoteSources = emptyList(),
                onOpenFolder = {},
                onOpenAllVideos = {},
                onPlayVideo = { _, _ -> },
                onOpenSettings = {},
                onRequestPermission = {},
                onRefresh = {},
                onPlayNetworkStream = {},
                onDeletePlaybackRecord = {},
            )
        }
    }
}

@Preview(
    name = "Home Screen - Light Mode (Zeppeli Violet & Gold)",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFFF8F7FC
)
@Composable
fun HomeScreenLightPreview() {
    val (mockState, mockRecentStreams) = createMockState()

    GyroTheme(darkTheme = false) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background)
        ) {
            HomeContent(
                uiState = mockState,
                history = mockRecentStreams,
                favoritesOverview = FavoritesOverview(0, 0),
                remoteSources = emptyList(),
                onOpenFolder = {},
                onOpenAllVideos = {},
                onPlayVideo = { _, _ -> },
                onOpenSettings = {},
                onRequestPermission = {},
                onRefresh = {},
                onPlayNetworkStream = {},
                onDeletePlaybackRecord = {},
            )
        }
    }
}

@Preview(
    name = "Home Folders Mode - Dark Mode",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFF0F0E17
)
@Composable
fun HomeFoldersPreview() {
    val (mockState, mockRecentStreams) = createMockState()

    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background)
        ) {
            HomeContent(
                uiState = mockState,
                history = mockRecentStreams,
                favoritesOverview = FavoritesOverview(0, 0),
                remoteSources = emptyList(),
                onOpenFolder = {},
                onOpenAllVideos = {},
                onPlayVideo = { _, _ -> },
                onOpenSettings = {},
                onRequestPermission = {},
                onRefresh = {},
                onPlayNetworkStream = {},
                onDeletePlaybackRecord = {},
            )
        }
    }
}

@Preview(
    name = "Home Folder Detail - Dark Mode",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFF0F0E17
)
@Composable
fun HomeFolderDetailPreview() {
    val (baseState, mockRecentStreams) = createMockState()
    val readyFeed = baseState.mediaFeed as MediaFeedState.Ready
    val detailState = baseState.copy(
        mediaFeed = readyFeed.copy(
            effectiveSelectedFolder = FolderId("JoJo"),
            filteredVideos = readyFeed.rawVideos.filter { it.folderName == "JoJo" },
        ),
    )

    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background)
        ) {
            HomeContent(
                uiState = detailState,
                history = mockRecentStreams,
                favoritesOverview = FavoritesOverview(0, 0),
                remoteSources = emptyList(),
                onOpenFolder = {},
                onOpenAllVideos = {},
                onPlayVideo = { _, _ -> },
                onOpenSettings = {},
                onRequestPermission = {},
                onRefresh = {},
                onPlayNetworkStream = {},
                onDeletePlaybackRecord = {},
            )
        }
    }
}

@Preview(
    name = "Media Cards - Edge Cases (360dp & 1.35x Font)",
    device = "spec:width=360dp,height=800dp",
    fontScale = 1.35f,
    showBackground = true,
    backgroundColor = 0xFF0F0E17
)
@Composable
fun MediaCardsEdgeCasesPreview() {
    GyroTheme(darkTheme = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            val (longTitle, _) = parseLocalTitleAndFormat(
                "VeryLongUnbrokenFileNameWithoutSpaces_2026_4K_HDR_10bit_Remux.mkv"
            )
            MediaItemCard(
                title = longTitle,
                subtitle = "VeryLongFolderNameCollection_Remux_2026 · 48.6 GB",
                onClick = {},
                onMoreClick = {},
                accentBadge = "4K",
                durationBadge = "02:18:45",
                showDivider = true,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Movie,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            // Missing metadata (no badges, no duration, empty folder, '--' size)
            MediaItemCard(
                title = "UntitledRecording",
                subtitle = "--",
                onClick = {},
                onMoreClick = {},
                showDivider = true,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Movie,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            // Completed video (check badge visible, no progress bar)
            MediaItemCard(
                title = "Finished Episode 12",
                subtitle = "Anime · 412.0 MB · 1080P",
                onClick = {},
                onMoreClick = {},
                durationBadge = "23:40",
                isCompleted = true,
                showDivider = true,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Movie,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            // In-progress video (progress bar + remaining time)
            MediaItemCard(
                title = "Steel Ball Run Finale",
                subtitle = "08:15 left · 1.2 GB · 2K",
                onClick = {},
                onMoreClick = {},
                durationBadge = "24:00",
                progressFraction = 0.65f,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Movie,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

@Preview(
    name = "Recent Tab - Light Mode",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFFF8F7FC
)
@Composable
fun RecentTabPreview() {
    val now = System.currentTimeMillis()
    val mockRecords = listOf(
        PlaybackProgress(
            uriString = "https://live.stream.net/hls/4k_channel.m3u8?token=xyz",
            positionMs = 0L,
            durationMs = 0L,
            lastPlayedTimestamp = now,
            title = "CCTV-1 4K Ultra HD Live Broadcast",
        ),
        PlaybackProgress(
            uriString = "https://cdn.example.com/movies/sample_vod_1080p.mp4",
            positionMs = 120_000L,
            durationMs = 300_000L,
            lastPlayedTimestamp = now - 60_000L,
            title = "Sample VOD Movie (In Progress)",
        ),
        PlaybackProgress(
            uriString = "content://media/external/video/media/1",
            positionMs = 40_000L,
            durationMs = 596_000L,
            lastPlayedTimestamp = now - 120_000L,
            title = "",
        ),
    )

    GyroTheme(darkTheme = false) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            RecentTab(
                history = mockRecords,
                onPlayItem = {},
                onPlayFromStart = {},
                onDeleteItem = {},
                contentPadding = PaddingValues(vertical = 16.dp),
            )
        }
    }
}

@Preview(
    name = "Folder Grid - Dark Mode",
    showBackground = true,
    backgroundColor = 0xFF0F1117,
    widthDp = 390,
)
@Composable
fun FolderGridDarkPreview() {
    GyroTheme(darkTheme = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(GyroColors.Background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "全部视频",
                    subtitle = "9 个视频",
                    previewUriString = "content://media/external/video/media/1",
                    countBadge = 9,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "Camera",
                    subtitle = "3 个视频 · 125.0 MB",
                    previewUriString = "content://media/external/video/media/2",
                    countBadge = 3,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "Movies",
                    subtitle = "2 个视频 · 71.2 MB",
                    previewUriString = null,
                    countBadge = 2,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "Screenshots",
                    subtitle = "1 个视频 · 14.2 MB",
                    previewUriString = "content://media/external/video/media/3",
                    countBadge = 1,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Preview(
    name = "Folder Grid - Light Mode",
    showBackground = true,
    backgroundColor = 0xFFF8F7FC,
    widthDp = 390,
)
@Composable
fun FolderGridLightPreview() {
    GyroTheme(darkTheme = false) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(GyroColors.Background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "全部视频",
                    subtitle = "9 个视频",
                    previewUriString = "content://media/external/video/media/1",
                    countBadge = 9,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
                dev.gyro.feature.home.component.FolderGridCard(
                    name = "Camera",
                    subtitle = "3 个视频 · 125.0 MB",
                    previewUriString = "content://media/external/video/media/2",
                    countBadge = 3,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
