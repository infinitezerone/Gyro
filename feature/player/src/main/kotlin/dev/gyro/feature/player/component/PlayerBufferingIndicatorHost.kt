package dev.gyro.feature.player.component

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

internal const val LOCAL_BUFFERING_SPINNER_DELAY_MS = 1_000L

internal fun isNetworkMediaScheme(scheme: String?): Boolean {
    val normalized = scheme?.lowercase()
    return normalized != null && normalized != "content" && normalized != "file"
}

/**
 * Delays showing [PlayerBufferingSpinner] for local media (`file` / `content`) so brief open or
 * seek hiccups do not flash a spinner, matching VLC's 1-second local buffering threshold.
 * Network sources and active retry states still appear immediately.
 */
@Composable
internal fun PlayerBufferingIndicatorHost(
    playbackState: PlaybackState,
    isRetrying: Boolean,
    activeUri: Uri?,
    diagnosticsFlow: StateFlow<PlaybackDiagnostics>,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val isNetwork = isNetworkMediaScheme(activeUri?.scheme)
    val shouldBuffer = visible && (playbackState == PlaybackState.BUFFERING || isRetrying)
    val showImmediately = isNetwork || isRetrying

    var delayedVisible by remember(activeUri, showImmediately) {
        mutableStateOf(shouldBuffer && showImmediately)
    }

    LaunchedEffect(shouldBuffer, showImmediately, activeUri) {
        if (!shouldBuffer) {
            delayedVisible = false
        } else if (showImmediately) {
            delayedVisible = true
        } else {
            delayedVisible = false
            delay(LOCAL_BUFFERING_SPINNER_DELAY_MS)
            delayedVisible = true
        }
    }

    if (delayedVisible && shouldBuffer) {
        PlayerBufferingSpinner(
            diagnosticsFlow = diagnosticsFlow,
            isNetworkSource = isNetwork,
            modifier = modifier,
        )
    }
}
