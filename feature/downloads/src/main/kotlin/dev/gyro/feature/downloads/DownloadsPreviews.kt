package dev.gyro.feature.downloads

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import dev.gyro.core.designsystem.component.selection.GyroFloatingSelectionBar
import dev.gyro.core.designsystem.component.selection.GyroSelectionActionItem
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.PlaybackProgress

private fun previewTasks(): List<DownloadTask> = listOf(
    DownloadTask(
        id = "downloading-1",
        sourceId = "nas",
        sourceKind = DownloadSourceKind.SMB,
        path = "/Anime/Frieren/Frieren.E01.2160p.HEVC.mkv",
        totalBytes = 2_400_000_000L,
        downloadedBytes = 1_488_000_000L,
        status = DownloadStatus.DOWNLOADING,
        localPath = null,
        errorMessage = null,
        createdAtMs = 1_000L,
        updatedAtMs = 2_000L,
        completedAtMs = null,
    ),
    DownloadTask(
        id = "paused-1",
        sourceId = "nas",
        sourceKind = DownloadSourceKind.WEBDAV,
        path = "/Anime/Frieren/Frieren.E02.2160p.HEVC.mkv",
        totalBytes = 2_100_000_000L,
        downloadedBytes = 798_000_000L,
        status = DownloadStatus.PAUSED,
        localPath = null,
        errorMessage = null,
        createdAtMs = 1_100L,
        updatedAtMs = 2_100L,
        completedAtMs = null,
    ),
    DownloadTask(
        id = "failed-1",
        sourceId = "",
        sourceKind = DownloadSourceKind.HTTP_URL,
        path = "https://cdn.example.com/live/episode03.m3u8",
        totalBytes = -1L,
        downloadedBytes = 0L,
        status = DownloadStatus.FAILED,
        localPath = null,
        errorMessage = "HTTP 403 Forbidden",
        createdAtMs = 1_200L,
        updatedAtMs = 2_200L,
        completedAtMs = null,
        displayName = "第 3 话：过期失效链接示例.m3u8",
    ),
    DownloadTask(
        id = "completed-1",
        sourceId = "nas",
        sourceKind = DownloadSourceKind.SMB,
        path = "/Movies/Blade.Runner.2049.4K.HDR.mkv",
        totalBytes = 4_800_000_000L,
        downloadedBytes = 4_800_000_000L,
        status = DownloadStatus.COMPLETED,
        localPath = "/data/user/0/dev.gyro.player/files/downloads/completed-1.mp4",
        errorMessage = null,
        createdAtMs = 900L,
        updatedAtMs = 1_900L,
        completedAtMs = 1_900L,
    ),
)

private fun previewFolder(tasks: List<DownloadTask>): DownloadEntry.Folder =
    DownloadEntry.Folder(
        key = "collection:anime-1",
        title = "葬送的芙莉莲 第一季",
        tasks = List(12) { idx ->
            tasks[3].copy(id = "folder-ep-$idx", totalBytes = 400_000_000L)
        },
        totalBytes = 4_800_000_000L,
        downloadedBytes = 4_800_000_000L,
        completedCount = 12,
        activeCount = 0,
        hasRunningTasks = false,
        hasFailedTasks = false,
        latestActivityAtMs = 3_000L,
    )

@Preview(
    name = "Light",
    showBackground = true,
    widthDp = 412,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
)
@Preview(
    name = "Dark",
    showBackground = true,
    widthDp = 412,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun DownloadsListStatesPreview() {
    val tasks = previewTasks()
    val folder = previewFolder(tasks)
    val watchedProgress = PlaybackProgress(
        uriString = tasks[3].remoteUri,
        positionMs = 1_450_000L,
        durationMs = 1_500_000L,
        lastPlayedTimestamp = 5_000L,
    )
    GyroTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(GyroColors.Background),
        ) {
            DownloadTaskRow(
                task = tasks[0],
                speed = DownloadSpeed(bytesPerSecond = 14_200_000L, etaSeconds = 64L),
                watchProgress = null,
                selected = false,
                selectionMode = false,
                onClick = {},
                onLongClick = {},
                onPause = {},
                onResume = {},
                showDivider = true,
            )
            DownloadTaskRow(
                task = tasks[1],
                speed = null,
                watchProgress = null,
                selected = false,
                selectionMode = false,
                onClick = {},
                onLongClick = {},
                onPause = {},
                onResume = {},
                showDivider = true,
            )
            DownloadTaskRow(
                task = tasks[2],
                speed = null,
                watchProgress = null,
                selected = false,
                selectionMode = false,
                onClick = {},
                onLongClick = {},
                onPause = {},
                onResume = {},
                showDivider = true,
            )
            DownloadFolderRow(
                folder = folder,
                selected = false,
                selectionMode = false,
                onClick = {},
                onLongClick = {},
                showDivider = true,
            )
            DownloadTaskRow(
                task = tasks[3],
                speed = null,
                watchProgress = watchedProgress,
                selected = false,
                selectionMode = false,
                onClick = {},
                onLongClick = {},
                onPause = {},
                onResume = {},
                showDivider = false,
            )
            DownloadsStorageSummary(
                usedBytes = 4_800_000_000L,
                availableBytes = 64_000_000_000L,
            )
        }
    }
}

@Preview(
    name = "Light",
    showBackground = true,
    widthDp = 412,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
)
@Preview(
    name = "Dark",
    showBackground = true,
    widthDp = 412,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun DownloadsSelectionModePreview() {
    val tasks = previewTasks()
    val folder = previewFolder(tasks)
    val actions = listOf(
        GyroSelectionActionItem(icon = GyroIcons.Play, label = "继续", onClick = {}),
        GyroSelectionActionItem(icon = GyroIcons.Star, label = "收藏", onClick = {}),
        GyroSelectionActionItem(icon = GyroIcons.FileSave, label = "保存", onClick = {}),
        GyroSelectionActionItem(icon = GyroIcons.Share, label = "分享", onClick = {}),
        GyroSelectionActionItem(icon = GyroIcons.Info, label = "详情", onClick = {}),
        GyroSelectionActionItem(icon = GyroIcons.Delete, label = "删除", isDestructive = true, onClick = {}),
    )
    GyroTheme {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(GyroColors.Background),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                DownloadFolderRow(
                    folder = folder,
                    selected = true,
                    selectionMode = true,
                    onClick = {},
                    onLongClick = {},
                    showDivider = true,
                )
                DownloadTaskRow(
                    task = tasks[0],
                    speed = DownloadSpeed(bytesPerSecond = 8_500_000L, etaSeconds = 90L),
                    watchProgress = null,
                    selected = false,
                    selectionMode = true,
                    onClick = {},
                    onLongClick = {},
                    onPause = {},
                    onResume = {},
                    showDivider = true,
                )
                DownloadTaskRow(
                    task = tasks[3],
                    speed = null,
                    watchProgress = null,
                    selected = true,
                    selectionMode = true,
                    onClick = {},
                    onLongClick = {},
                    onPause = {},
                    onResume = {},
                    showDivider = false,
                )
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    GyroFloatingSelectionBar(actions = actions)
                }
            }
        }
    }
}
