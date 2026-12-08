package dev.gyro.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.feature.library.LocalLibraryUiState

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

private fun createMockState(): Pair<LocalLibraryUiState, List<PlaybackProgress>> {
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

    val mockState = LocalLibraryUiState(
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

@Composable
private fun HomeContentPreviewFrame(darkTheme: Boolean, content: @Composable () -> Unit) {
    GyroTheme(darkTheme = darkTheme) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background)
        ) {
            content()
        }
    }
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

    HomeContentPreviewFrame(darkTheme = true) {
        HomeContent(
            uiState = mockState,
            history = mockRecentStreams,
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

@Preview(
    name = "Home Screen - Light Mode (Zeppeli Violet & Gold)",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFFF8F7FC
)
@Composable
fun HomeScreenLightPreview() {
    val (mockState, mockRecentStreams) = createMockState()

    HomeContentPreviewFrame(darkTheme = false) {
        HomeContent(
            uiState = mockState,
            history = mockRecentStreams,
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

@Preview(
    name = "Home Folders Mode - Dark Mode",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
    backgroundColor = 0xFF0F0E17
)
@Composable
fun HomeFoldersPreview() {
    val (mockState, mockRecentStreams) = createMockState()

    HomeContentPreviewFrame(darkTheme = true) {
        HomeContent(
            uiState = mockState,
            history = mockRecentStreams,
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

    HomeContentPreviewFrame(darkTheme = true) {
        HomeContent(
            uiState = detailState,
            history = mockRecentStreams,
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
