package dev.gyro.feature.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.PlayerOverlayActions
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.surface.GyroSurfaceView

/**
 * Hoisted factory for [PlayerOverlayActions], wiring every UI control interaction callback
 * to [PlayerViewModel] and [PlayerState].
 *
 * Enforces the core invariant: every user interaction callback calls [PlayerState.resetControlsTimeout]
 * to maintain visibility and prevent premature auto-hiding during active interaction.
 */
@Composable
fun rememberPlayerScreenActions(
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    screenshotController: PlayerScreenshotController,
    activity: Activity?,
    configuration: Configuration,
    onBack: () -> Unit,
    durationMsProvider: () -> Long,
    timePosMsProvider: () -> Long,
    surfaceViewProvider: () -> GyroSurfaceView?,
    mediaTitleProvider: () -> String,
    subtitleEnabled: Boolean,
    lastSubTrackId: Int,
    hasSubtitleTracks: Boolean = true,
    danmakuEnabled: Boolean = false,
    activeUri: String = "",
    orientationPolicy: PlaybackOrientation = PlaybackOrientation.BY_VIDEO,
    onEnterPiP: () -> Unit = {},
    onCast: () -> Unit = {},
): PlayerOverlayActions {
    val durationMsProviderState = rememberUpdatedState(durationMsProvider)
    val timePosMsProviderState = rememberUpdatedState(timePosMsProvider)
    val surfaceViewProviderState = rememberUpdatedState(surfaceViewProvider)
    val mediaTitleProviderState = rememberUpdatedState(mediaTitleProvider)
    val onBackState = rememberUpdatedState(onBack)
    val onEnterPiPState = rememberUpdatedState(onEnterPiP)
    val onCastState = rememberUpdatedState(onCast)

    return remember(
        viewModel,
        playerState,
        screenshotController,
        activity,
        configuration,
        subtitleEnabled,
        lastSubTrackId,
        hasSubtitleTracks,
        danmakuEnabled,
        activeUri,
        orientationPolicy,
    ) {
        createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = activity,
            configuration = configuration,
            onBack = { onBackState.value() },
            durationMsProvider = { durationMsProviderState.value() },
            timePosMsProvider = { timePosMsProviderState.value() },
            surfaceViewProvider = { surfaceViewProviderState.value() },
            mediaTitleProvider = { mediaTitleProviderState.value() },
            subtitleEnabled = subtitleEnabled,
            lastSubTrackId = lastSubTrackId,
            hasSubtitleTracks = hasSubtitleTracks,
            danmakuEnabled = danmakuEnabled,
            activeUri = activeUri,
            orientationPolicy = orientationPolicy,
            onEnterPiP = { onEnterPiPState.value() },
            onCast = { onCastState.value() },
        )
    }
}

/**
 * Pure factory creating [PlayerOverlayActions] without Compose runtime dependency,
 * routing all playback commands through [PlayerViewModel].
 */
fun createPlayerOverlayActions(
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    screenshotController: PlayerScreenshotController,
    activity: Activity?,
    configuration: Configuration,
    onBack: () -> Unit,
    durationMsProvider: () -> Long,
    timePosMsProvider: () -> Long,
    surfaceViewProvider: () -> GyroSurfaceView?,
    mediaTitleProvider: () -> String,
    subtitleEnabled: Boolean,
    lastSubTrackId: Int,
    hasSubtitleTracks: Boolean = true,
    danmakuEnabled: Boolean = false,
    activeUri: String = "",
    orientationPolicy: PlaybackOrientation = PlaybackOrientation.BY_VIDEO,
    onEnterPiP: () -> Unit = {},
    onCast: () -> Unit = {},
    onResetControlsTimeout: () -> Unit = { playerState.resetControlsTimeout() },
): PlayerOverlayActions {
    return PlayerOverlayActions(
        onTogglePlayPause = {
            onResetControlsTimeout()
            viewModel.togglePlayPause()
        },
        onPlayNext = {
            onResetControlsTimeout()
            viewModel.playNext()
        },
        onToggleLock = {
            onResetControlsTimeout()
            playerState.isLocked = !playerState.isLocked
            playerState.showControls = true
        },
        onSeekToFraction = { fraction ->
            onResetControlsTimeout()
            val target = (fraction * durationMsProvider()).toLong()
            viewModel.seekTo(target)
        },
        onEnterPiP = {
            onEnterPiP()
        },
        onCast = {
            onResetControlsTimeout(); playerState.hideControls(); onCast()
        },
        onOpenSheetTab = { tab: PlayerSheetRoute ->
            onResetControlsTimeout()
            playerState.hideControls()
            playerState.activeSheetTab = tab
        },
        onToggleOrientation = {
            onResetControlsTimeout()
            toggleScreenOrientation(viewModel, activity, configuration, activeUri, orientationPolicy)
        },
        onBack = {
            onResetControlsTimeout()
            // The session is torn down when the player destination is disposed, i.e. after its exit
            // transition. Ending it here would remove the video surface while the screen is still
            // sliding out, which shows up as a black frame.
            onBack()
        },
        onToggleSubtitle = {
            onResetControlsTimeout()
            toggleSubtitleTrack(viewModel, playerState, subtitleEnabled, lastSubTrackId, hasSubtitleTracks)
        },
        onToggleDanmaku = {
            onResetControlsTimeout()
            viewModel.setDanmakuEnabled(!danmakuEnabled)
        },
        onSetAbLoopA = { positionMs ->
            onResetControlsTimeout()
            viewModel.setAbLoopA(positionMs / 1000.0)
        },
        onSetAbLoopB = { positionMs ->
            onResetControlsTimeout()
            viewModel.setAbLoopB(positionMs / 1000.0)
        },
        onClearAbLoop = {
            onResetControlsTimeout()
            viewModel.clearAbLoop()
        },
        onSaveSkipCalibration = { intro, outro ->
            onResetControlsTimeout()
            viewModel.saveSkipCalibration(intro, outro)
        },
        onScreenshot = {
            onResetControlsTimeout()
            screenshotController.capture(
                surfaceView = surfaceViewProvider(),
                mediaTitle = mediaTitleProvider(),
                positionMs = timePosMsProvider(),
            )
        },
        onPausePlayback = {
            onResetControlsTimeout()
            viewModel.pause()
        },
        onResumePlayback = {
            onResetControlsTimeout()
            viewModel.play()
        },
        onPreciseSeek = { targetMs, isScrubbing ->
            onResetControlsTimeout()
            playerState.scrubState.dispatchPreciseSeek(
                positionMs = targetMs,
                isScrubbing = isScrubbing,
                fallbackSeek = viewModel::seekTo,
            )
        },
        onFrameStep = { forward ->
            onResetControlsTimeout()
            viewModel.frameStep(forward)
        },
        onSelectHwdec = { mode ->
            onResetControlsTimeout()
            viewModel.setHwdec(mode)
        },
        onTopBarMenuExpandedChange = { expanded ->
            playerState.isTopBarMenuOpen = expanded
            if (!expanded) {
                onResetControlsTimeout()
            }
        },
    )
}

private fun toggleScreenOrientation(
    viewModel: PlayerViewModel,
    activity: Activity?,
    configuration: Configuration,
    activeUri: String,
    orientationPolicy: PlaybackOrientation,
) {
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val targetOrientation = if (isLandscape) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    } else {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    viewModel.setManualOrientationOverride(
        uri = activeUri,
        policy = orientationPolicy,
        requestedOrientation = targetOrientation,
    )
    activity?.requestedOrientation = targetOrientation
}

private fun toggleSubtitleTrack(
    viewModel: PlayerViewModel,
    playerState: PlayerState,
    subtitleEnabled: Boolean,
    lastSubTrackId: Int,
    hasSubtitleTracks: Boolean,
) {
    when {
        subtitleEnabled -> viewModel.selectTrack(TrackType.SUBTITLE, 0)
        !hasSubtitleTracks -> {
            playerState.hideControls()
            playerState.activeSheetTab = PlayerSheetRoute.SUBTITLES
        }
        else -> viewModel.selectTrack(TrackType.SUBTITLE, lastSubTrackId.coerceAtLeast(1))
    }
}
