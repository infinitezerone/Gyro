package dev.gyro.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.PlaybackProgress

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
