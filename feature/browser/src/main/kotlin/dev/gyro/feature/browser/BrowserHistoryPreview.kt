package dev.gyro.feature.browser

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.BrowserHistoryEntry
import java.time.LocalDateTime
import java.time.ZoneId

private fun previewHistoryNowMs(): Long =
    LocalDateTime.of(2026, 12, 30, 15, 20, 0)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

private fun previewHistoryTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    LocalDateTime.of(year, month, day, hour, minute, 0)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

private fun previewHistoryEntries(): List<BrowserHistoryEntry> = listOf(
    BrowserHistoryEntry(
        url = "https://www.bilibili.com/video/BV1xx411c7mD",
        title = "4K Dolby Vision Demo Showcase",
        host = "www.bilibili.com",
        visitedAtMs = previewHistoryTime(2026, 12, 30, 14, 48),
    ),
    BrowserHistoryEntry(
        url = "https://vimeo.com/123456789",
        title = "Cinematic Color Grading Reel",
        host = "vimeo.com",
        visitedAtMs = previewHistoryTime(2026, 12, 30, 9, 12),
    ),
    BrowserHistoryEntry(
        url = "https://archive.org/details/sample_media",
        title = "Public Domain Film Archive",
        host = "archive.org",
        visitedAtMs = previewHistoryTime(2026, 12, 29, 21, 30),
    ),
    BrowserHistoryEntry(
        url = "https://developer.android.com/media",
        title = "Android Media & ExoPlayer Docs",
        host = "developer.android.com",
        visitedAtMs = previewHistoryTime(2026, 12, 18, 16, 4),
    ),
)

@Preview(
    name = "Browser History - Dark",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun BrowserHistoryDarkPreview() {
    GyroTheme(darkTheme = true) {
        BrowserHistoryScreen(
            entries = previewHistoryEntries(),
            searchQuery = "",
            onSearchQueryChange = {},
            onOpenUrl = {},
            onDeleteItem = {},
            onClearAll = {},
            onBack = {},
            nowMs = previewHistoryNowMs(),
        )
    }
}

@Preview(
    name = "Browser History - Light",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun BrowserHistoryLightPreview() {
    GyroTheme(darkTheme = false) {
        BrowserHistoryScreen(
            entries = previewHistoryEntries(),
            searchQuery = "",
            onSearchQueryChange = {},
            onOpenUrl = {},
            onDeleteItem = {},
            onClearAll = {},
            onBack = {},
            nowMs = previewHistoryNowMs(),
        )
    }
}

@Preview(
    name = "Browser History Empty - Dark",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun BrowserHistoryEmptyDarkPreview() {
    GyroTheme(darkTheme = true) {
        BrowserHistoryScreen(
            entries = emptyList(),
            searchQuery = "",
            onSearchQueryChange = {},
            onOpenUrl = {},
            onDeleteItem = {},
            onClearAll = {},
            onBack = {},
            nowMs = previewHistoryNowMs(),
        )
    }
}
