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
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.PlaybackProgress
import java.time.LocalDateTime
import java.time.ZoneId

private fun previewNowMs(): Long =
    LocalDateTime.of(2026, 12, 30, 15, 20, 0)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

private fun previewTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    LocalDateTime.of(year, month, day, hour, minute, 0)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

private fun previewPlaybackRecords(): List<PlaybackProgress> = listOf(
    PlaybackProgress(
        uriString = "content://media/external/video/media/101",
        positionMs = 1_420_000L,
        durationMs = 3_600_000L,
        lastPlayedTimestamp = previewTime(2026, 12, 30, 14, 35),
        title = "Interstellar.2014.UHD.BluRay.HDR.mkv",
        videoWidth = 3840,
        videoHeight = 2160,
        isHdr = true,
    ),
    PlaybackProgress(
        uriString = "https://live.example.net/hls/4k_stream.m3u8",
        positionMs = 0L,
        durationMs = 0L,
        lastPlayedTimestamp = previewTime(2026, 12, 30, 11, 10),
        title = "4K HDR Live Broadcast",
        videoWidth = 1920,
        videoHeight = 1080,
    ),
    PlaybackProgress(
        uriString = "content://media/external/video/media/202",
        positionMs = 540_000L,
        durationMs = 1_440_000L,
        lastPlayedTimestamp = previewTime(2026, 12, 29, 22, 45),
        title = "Dungeon.Meshi.S01E12.1080p.mp4",
        videoWidth = 1920,
        videoHeight = 1080,
    ),
    PlaybackProgress(
        uriString = "gyrosmb://nas-1/Movies/Dune.Part.Two.mkv",
        positionMs = 9_600_000L,
        durationMs = 9_960_000L,
        lastPlayedTimestamp = previewTime(2026, 12, 20, 20, 5),
        title = "Dune.Part.Two.2024.WEB-DL.mkv",
        videoWidth = 3840,
        videoHeight = 2160,
    ),
)

private fun previewBrowserEntries(): List<BrowserHistoryEntry> = listOf(
    BrowserHistoryEntry(
        url = "https://www.bilibili.com/video/BV1xx411c7mD",
        title = "4K Dolby Vision Demo Showcase",
        host = "www.bilibili.com",
        visitedAtMs = previewTime(2026, 12, 30, 14, 48),
    ),
    BrowserHistoryEntry(
        url = "https://vimeo.com/123456789",
        title = "Cinematic Color Grading Reel",
        host = "vimeo.com",
        visitedAtMs = previewTime(2026, 12, 30, 9, 12),
    ),
    BrowserHistoryEntry(
        url = "https://archive.org/details/sample_media",
        title = "Public Domain Film Archive",
        host = "archive.org",
        visitedAtMs = previewTime(2026, 12, 29, 21, 30),
    ),
    BrowserHistoryEntry(
        url = "https://developer.android.com/media",
        title = "Android Media & ExoPlayer Docs",
        host = "developer.android.com",
        visitedAtMs = previewTime(2026, 12, 18, 16, 4),
    ),
)

@Preview(
    name = "History Playback - Dark",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun HistoryPlaybackDarkPreview() {
    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            RecentTab(
                history = previewPlaybackRecords(),
                onPlayItem = {},
                onPlayFromStart = {},
                onDeleteItem = {},
                nowMs = previewNowMs(),
                contentPadding = PaddingValues(vertical = 12.dp),
            )
        }
    }
}

@Preview(
    name = "History Browser - Dark",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun HistoryBrowserDarkPreview() {
    GyroTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            BrowserHistoryTab(
                entries = previewBrowserEntries(),
                searchQuery = "",
                onSearchQueryChange = {},
                onOpenUrl = {},
                onDeleteItem = {},
                nowMs = previewNowMs(),
                contentPadding = PaddingValues(vertical = 12.dp),
            )
        }
    }
}

@Preview(
    name = "History Browser - Light",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun HistoryBrowserLightPreview() {
    GyroTheme(darkTheme = false) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            BrowserHistoryTab(
                entries = previewBrowserEntries(),
                searchQuery = "",
                onSearchQueryChange = {},
                onOpenUrl = {},
                onDeleteItem = {},
                nowMs = previewNowMs(),
                contentPadding = PaddingValues(vertical = 12.dp),
            )
        }
    }
}
