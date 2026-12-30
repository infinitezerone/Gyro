package dev.gyro.feature.player.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.playback.model.NetworkErrorKind
import dev.gyro.core.playback.model.PlaybackFailureReason

@Preview(
    name = "Player Error - SSL",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun PlayerSslErrorCardPreview() {
    GyroTheme(darkTheme = true, monochrome = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            PlayerPlaybackErrorCard(
                error = RuntimeException("SSL connect error"),
                failureReason = PlaybackFailureReason.NetworkError(
                    kind = NetworkErrorKind.SSL,
                    detail = "SSL connect error",
                ),
                onRetry = {},
                onSkipNext = {},
                onOpenDiagnostics = {},
            )
        }
    }
}

@Preview(
    name = "Player Error - Demux",
    device = "spec:width=411dp,height=891dp",
    showBackground = true,
)
@Composable
fun PlayerDemuxErrorCardPreview() {
    GyroTheme(darkTheme = true, monochrome = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            PlayerPlaybackErrorCard(
                error = RuntimeException("demux failed"),
                failureReason = PlaybackFailureReason.DemuxError("demux failed"),
                onRetry = {},
                onRetryWithSoftware = {},
                onSkipNext = {},
                onOpenDiagnostics = {},
            )
        }
    }
}
