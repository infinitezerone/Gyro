package dev.gyro.feature.player.component

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.gyro.feature.player.PipBroadcastReceiver
import dev.gyro.feature.player.PlayerState
import dev.gyro.feature.player.gesture.PlayerZoomState

/**
 * Manages Picture-in-Picture (PiP) lifecycle side effects:
 * - BroadcastReceiver registration for notification play/pause toggles
 * - Sensor orientation memory across PiP transitions
 * - Screen lock release on PiP entry
 * - Reset zoom/pan/rotation to identity when entering or exiting PiP
 */
@Composable
internal fun PlayerPipLifecycleEffects(
    activity: Activity?,
    playerState: PlayerState,
    zoomState: PlayerZoomState,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    isLandscape: Boolean,
    onTogglePlayPause: () -> Unit,
    onRewind: () -> Unit = {},
    onForward: () -> Unit = {},
    showControlsAfterPipDismiss: Boolean = false,
    onConsumeShowControlsAfterPipDismiss: () -> Unit = {},
) {
    // Picture-in-Picture (PiP) Broadcast Receiver
    PipBroadcastReceiver(
        onTogglePlayPause = onTogglePlayPause,
        onRewind = onRewind,
        onForward = onForward,
    )

    var orientationBeforePip by rememberSaveable {
        mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
    }

    // In normal playback, record user-requested orientation only if explicitly requested
    if (!isPipLayout && !hideChrome && activity != null) {
        orientationBeforePip = activity.requestedOrientation
    }

    var wasInPipLayout by remember { mutableStateOf(false) }
    LaunchedEffect(isPipLayout) {
        if (isPipLayout) {
            // Unlock screen controls in PiP mode
            playerState.isLocked = false
            onConsumeShowControlsAfterPipDismiss()
        } else if (wasInPipLayout && !isPipLayout) {
            // Restore previous screen orientation when exiting PiP back to full screen
            if (orientationBeforePip != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED &&
                activity?.requestedOrientation != orientationBeforePip
            ) {
                activity?.requestedOrientation = orientationBeforePip
            }
            if (!showControlsAfterPipDismiss) {
                playerState.showControls = false
            }
        }
        wasInPipLayout = isPipLayout
    }

    LaunchedEffect(showControlsAfterPipDismiss, isPipLayout, hideChrome) {
        if (showControlsAfterPipDismiss && !isPipLayout && !hideChrome) {
            playerState.showControls = true
            playerState.resetControlsTimeout()
            onConsumeShowControlsAfterPipDismiss()
        }
    }

    // PiP Zoom lifecycle: reset to identity on enter so small floating window shows full video context,
    // and stay reset when returning to full screen.
    LaunchedEffect(hideChrome, isPipLayout) {
        val inPip = hideChrome || isPipLayout
        if (inPip && zoomState.isTransformed) {
            zoomState.reset()
        }
    }
}
