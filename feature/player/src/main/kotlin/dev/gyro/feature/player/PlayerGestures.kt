package dev.gyro.feature.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.gesture.PlayerZoomState
import dev.gyro.feature.player.gesture.playerGestures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.annotation.SuppressLint

/**
 * One place for the three independent gesture gates: user master switch, screen lock, and whether
 * the player has a decoded frame. Reading all three from a single copy avoids a state where, say,
 * seek is still advertised as enabled while the gesture node ignores it as not-ready.
 */
internal fun effectiveGestureConfig(
    base: PlayerGestureConfig,
    gesturesEnabled: Boolean,
    locked: Boolean,
    playbackReadyForGestures: Boolean,
): PlayerGestureConfig = base.copy(
    isLocked = locked,
    isPlaybackReadyForGestures = playbackReadyForGestures,
    isVolumeEnabled = gesturesEnabled && playbackReadyForGestures && base.isVolumeEnabled,
    isBrightnessEnabled = gesturesEnabled && playbackReadyForGestures && base.isBrightnessEnabled,
    isSeekEnabled = gesturesEnabled && playbackReadyForGestures && base.isSeekEnabled,
    isDoubleTapSeekEnabled = gesturesEnabled && playbackReadyForGestures && base.isDoubleTapSeekEnabled,
    isDoubleTapPlayPauseEnabled = gesturesEnabled && playbackReadyForGestures && base.isDoubleTapPlayPauseEnabled,
    isLongPressSpeedEnabled = gesturesEnabled && playbackReadyForGestures && base.isLongPressSpeedEnabled,
    isZoomEnabled = gesturesEnabled && playbackReadyForGestures && base.isZoomEnabled,
)

/**
 * Builds the gesture-handling [Modifier] for the player surface and owns the zoom-animation
 * lifecycle that backs it: an in-flight zoom reset/settle coroutine must be cancelled when the
 * orientation flips or the file switches, so those two reset effects live here next to the
 * callbacks that start the animation instead of in the screen body.
 *
 * Must be called unconditionally on every recomposition - the reset effects run in PiP too,
 * even when the caller drops the returned Modifier there.
 */
// A remember-style factory, not a decoration of a receiver: the modifier it returns is built from
// its own pointerInput, so an extension on Modifier would only add a receiver it never reads.
@SuppressLint("ModifierFactoryExtensionFunction")
@Composable
internal fun rememberPlayerGestureModifier(
    context: Context,
    windowLayout: PlayerWindowLayout,
    isPipActive: Boolean = false,
    activeUri: android.net.Uri?,
    playerState: PlayerState,
    isPlaying: Boolean,
    currentPosMsProvider: () -> Long,
    durationMs: Long,
    speed: Float,
    scope: CoroutineScope,
    zoomState: PlayerZoomState,
    scrubState: PlayerScrubState,
    containerSize: IntSize,
    composeVideoBounds: Rect?,
    viewModel: PlayerViewModel,
    gestureConfig: PlayerGestureConfig,
): Modifier {
    var resetJob by remember { mutableStateOf<Job?>(null) }
    var priorSpeedBeforeBoost by remember { mutableStateOf<Float?>(null) }
    val haptic = LocalHapticFeedback.current

    // Reset zoom state on orientation change and when returning from PiP so portrait pan offsets
    // don't displace video in landscape and exited PiP returns to the default resting view.
    LaunchedEffect(windowLayout.isLandscape, isPipActive) {
        if (!isPipActive) {
            resetJob?.cancel()
            resetJob = null
            zoomState.reset()
        }
    }

    // A file switch must start from the identity transform
    LaunchedEffect(activeUri) {
        resetJob?.cancel()
        resetJob = null
        zoomState.reset()
    }

    // Restore playback speed immediately if playback pauses during an active long-press boost
    LaunchedEffect(isPlaying) {
        if (!isPlaying && priorSpeedBeforeBoost != null) {
            val restoreSpeed = priorSpeedBeforeBoost ?: 1.0f
            priorSpeedBeforeBoost = null
            viewModel.setSpeed(restoreSpeed)
            if (playerState.gestureHud.current is GestureHudState.Speed) {
                playerState.gestureHud.hide()
            }
        }
    }

    return Modifier.playerGestures(
        context = context,
        isLocked = playerState.isLocked,
        isPlaying = isPlaying,
        currentPosMs = currentPosMsProvider,
        durationMs = { durationMs },
        scrubState = scrubState,
        zoomScale = { zoomState.scale },
        onZoomChange = { zoom, pan, centroid, isPinch, rotation ->
            resetJob?.cancel()
            resetJob = null
            val vpSize = containerSize.toSize()
            zoomState.onGesture(
                zoomChange = zoom,
                panDelta = pan,
                centroid = centroid,
                viewportSize = vpSize,
                contentBounds = composeVideoBounds,
                isPinch = isPinch,
                rotationChange = rotation
            )
        },
        onResetZoom = {
            resetJob?.cancel()
            resetJob = scope.launch {
                val vpSize = containerSize.toSize()
                zoomState.animateReset(vpSize, composeVideoBounds)
            }
        },
        onSettleZoom = {
            resetJob?.cancel()
            resetJob = scope.launch {
                val vpSize = containerSize.toSize()
                zoomState.animateSettle(vpSize, composeVideoBounds)
            }
        },
        onSingleTap = {
            if (scrubState.isPreciseSeeking) {
                scrubState.exitPreciseSeeking()
                if (scrubState.wasPlayingBeforePreciseSeek) {
                    viewModel.play()
                }
            } else {
                playerState.showControls = !playerState.showControls
                if (playerState.showControls) {
                    playerState.resetControlsTimeout()
                }
            }
        },
        onDoubleTapSeek = { deltaMs ->
            viewModel.seekRelative(deltaMs)
        },
        onDoubleTapPlayPause = {
            viewModel.togglePlayPause()
        },
        onFastForwardStart = { targetSpeed ->
            if (isPlaying) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                playerState.showControls = false
                priorSpeedBeforeBoost = speed
                viewModel.setSpeed(targetSpeed)
                playerState.gestureHud.begin(GestureHudState.Speed(targetSpeed))
            }
        },
        onFastForwardEnd = {
            val restoreSpeed = priorSpeedBeforeBoost
            if (restoreSpeed != null) {
                viewModel.setSpeed(restoreSpeed)
                priorSpeedBeforeBoost = null
            }
            if (playerState.gestureHud.current is GestureHudState.Speed) {
                playerState.gestureHud.hide()
            }
        },
        hud = playerState.gestureHud,
        onSeekTo = { targetMs ->
            // Commit the gesture seek only. Control-layer visibility is owned by the
            // auto-hide timer in PlayerState, not by gesture callbacks.
            viewModel.seekTo(targetMs)
        },
        onPlayPrevious = {
            viewModel.playPrevious()
        },
        onPlayNext = {
            viewModel.playNext()
        },
        videoBounds = { composeVideoBounds },
        controlsVisible = { playerState.showControls },
        isPanningEnabled = { zoomState.isZoomedBeyondFit(containerSize.toSize(), composeVideoBounds) },
        windowLayout = windowLayout,
        config = gestureConfig
    )
}
