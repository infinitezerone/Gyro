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
    isLandscape: Boolean,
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

    // Reset zoom state on orientation change so portrait pan offsets don't displace video in landscape
    // Ignored while PiP is active so floating window dimensions or restore transitions don't discard zoom.
    LaunchedEffect(isLandscape, isPipActive) {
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
            if (playerState.gestureHudState is GestureHudState.Speed) {
                playerState.gestureHudState = GestureHudState.Idle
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
                priorSpeedBeforeBoost = speed
                viewModel.setSpeed(targetSpeed)
                playerState.gestureHudState = GestureHudState.Speed(targetSpeed)
            }
        },
        onFastForwardEnd = {
            val restoreSpeed = priorSpeedBeforeBoost
            if (restoreSpeed != null) {
                viewModel.setSpeed(restoreSpeed)
                priorSpeedBeforeBoost = null
            }
            if (playerState.gestureHudState is GestureHudState.Speed) {
                playerState.gestureHudState = GestureHudState.Idle
            }
        },
        onHudStateChange = { newState ->
            playerState.gestureHudState = newState
        },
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
        config = gestureConfig
    )
}
