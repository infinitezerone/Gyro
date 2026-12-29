package dev.gyro.feature.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType

private val previewSources = listOf(
    RemoteSource(
        id = "s1",
        name = "家庭 NAS",
        type = RemoteSourceType.SMB,
        host = "192.168.1.20",
        port = 445,
        params = RemoteSourceParams.Smb(share = "movies"),
    ),
    RemoteSource(
        id = "s2",
        name = "OpenList 云盘",
        type = RemoteSourceType.OPENLIST,
        host = "pan.example.com",
        port = 443,
        params = RemoteSourceParams.OpenList(
            basePath = "/dav",
            useTls = true,
        ),
    ),
)

private val previewStatuses = mapOf(
    "s1" to RemoteConnectionStatus.Connected,
    "s2" to RemoteConnectionStatus.Connected,
)

private val previewStreams = listOf(
    PlaybackProgress(
        uriString = "https://cdn.example.com/live/cctv1/index.m3u8",
        positionMs = 0L,
        durationMs = 0L,
        lastPlayedTimestamp = 1_767_000_000_000L,
        title = "CCTV-1 综合高清",
    ),
    PlaybackProgress(
        uriString = "https://media.example.com/demo/sample_4k.mp4",
        positionMs = 120_000L,
        durationMs = 600_000L,
        lastPlayedTimestamp = 1_766_990_000_000L,
        title = "4K HDR Sample",
    ),
)

private val previewVisits = listOf(
    BrowserHistoryEntry(
        url = "https://video.example.com/watch/42",
        title = "Example Video Channel",
        host = "video.example.com",
        visitedAtMs = 1_767_000_100_000L,
    ),
    BrowserHistoryEntry(
        url = "https://stream.example.org/live",
        title = "Live Stream Directory",
        host = "stream.example.org",
        visitedAtMs = 1_766_980_000_000L,
    ),
)

@Preview(name = "Network Hub Empty Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun NetworkSourcesEmptyDarkPreview() {
    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            NetworkSourcesScreen(
                remoteSources = emptyList(),
                favoriteFolders = emptyList(),
                onOpenRemoteSource = {},
                onEditRemoteSource = {},
                onDeleteRemoteSource = {},
                onPlayNetworkStream = {},
                onAddFavorite = { _, _, _ -> },
                onAddFavoriteToNewFolder = { _, _, _ -> },
                contentPadding = PaddingValues(top = 56.dp, bottom = 96.dp),
            )
        }
    }
}

@Preview(name = "Network Hub Populated Dark", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun NetworkSourcesPopulatedDarkPreview() {
    GyroTheme(darkTheme = true) {
        NetworkSourcesPreviewContent()
    }
}

@Preview(name = "Network Hub Populated Light", showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun NetworkSourcesPopulatedLightPreview() {
    GyroTheme(darkTheme = false) {
        NetworkSourcesPreviewContent()
    }
}

@Composable
private fun NetworkSourcesPreviewContent() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GyroColors.Background),
    ) {
        NetworkSourcesScreen(
            remoteSources = previewSources,
            remoteConnectionStatuses = previewStatuses,
            recentNetworkStreams = previewStreams,
            recentBrowserHistory = previewVisits,
            favoriteFolders = emptyList(),
            onOpenRemoteSource = {},
            onEditRemoteSource = {},
            onDeleteRemoteSource = {},
            onPlayNetworkStream = {},
            onAddFavorite = { _, _, _ -> },
            onAddFavoriteToNewFolder = { _, _, _ -> },
            contentPadding = PaddingValues(top = 56.dp, bottom = 96.dp),
        )
    }
}
