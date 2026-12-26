package dev.gyro.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTheme

@Preview(
    name = "Folder Grid - Dark Mode",
    showBackground = true,
    backgroundColor = 0xFF0F1117,
    widthDp = 390,
)
@Composable
fun FolderGridDarkPreview() {
    GyroTheme(darkTheme = true) {
        FolderGridPreviewContent()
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
        FolderGridPreviewContent()
    }
}

@Composable
private fun FolderGridPreviewContent() {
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
            FolderGridCard(
                name = "全部视频",
                subtitle = "9 个视频",
                previewUriString = "content://media/external/video/media/1",
                countBadge = 9,
                onClick = {},
                modifier = Modifier.weight(1f),
            )
            FolderGridCard(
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
            FolderGridCard(
                name = "Movies",
                subtitle = "2 个视频 · 71.2 MB",
                previewUriString = null,
                countBadge = 2,
                onClick = {},
                modifier = Modifier.weight(1f),
            )
            FolderGridCard(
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
                PreviewThumbnailPlaceholder()
            }

            // Missing metadata (no badges, no duration, empty folder, '--' size)
            MediaItemCard(
                title = "UntitledRecording",
                subtitle = "--",
                onClick = {},
                onMoreClick = {},
                showDivider = true,
            ) {
                PreviewThumbnailPlaceholder()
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
                PreviewThumbnailPlaceholder()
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
                PreviewThumbnailPlaceholder()
            }
        }
    }
}

@Composable
private fun PreviewThumbnailPlaceholder() {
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
