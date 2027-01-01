package dev.gyro.feature.player.surface

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.model.VideoDimensions

/**
 * Jetpack Compose wrapper for [GyroSurfaceView].
 * Communicates strictly against the `:core:engine-api` [RenderController] contract.
 */
@Composable
fun GyroPlayerSurface(
    modifier: Modifier = Modifier,
    renderController: RenderController? = null,
    isHdr: Boolean = false,
    videoDimensions: VideoDimensions = VideoDimensions(),
    videoFrameRate: Float = 0f,
    isPlaying: Boolean = true,
    firstFrameRendered: Boolean = false,
    yieldFrameRateToUi: Boolean = false,
    onAppliedBufferSizeChanged: ((IntSize) -> Unit)? = null,
    onSurfaceViewAvailable: ((GyroSurfaceView) -> Unit)? = null
) {
    val context = LocalContext.current
    val surfaceView = remember(context) { GyroSurfaceView(context) }

    // The panel's HDR ability, read once and handed over as a whole table: the engine has to know
    // which HDR types the panel understands, not merely that it understands "some HDR".
    val displayCapabilities = remember(context) { context.displayHdrCapabilities() }

    LaunchedEffect(renderController, displayCapabilities) {
        renderController?.setDisplayCapabilities(displayCapabilities)
    }

    LaunchedEffect(isHdr, displayCapabilities) {
        surfaceView.setHdrOutput(isHdr && displayCapabilities.supportsHdr)
    }

    DisposableEffect(renderController) {
        surfaceView.renderController = renderController
        onDispose {
            surfaceView.releaseSurfaceOwnership(renderController)
        }
    }

    LaunchedEffect(surfaceView) {
        snapshotFlow { IntSize(surfaceView.appliedBufferWidth, surfaceView.appliedBufferHeight) }
            .collect { onAppliedBufferSizeChanged?.invoke(it) }
    }

    LaunchedEffect(surfaceView, videoFrameRate, isPlaying) {
        val effectiveFps = resolveEffectiveContentFps(videoFrameRate, isPlaying)
        SurfaceLog.i(
            "GyroPlayerSurface",
            "LaunchedEffect(frameRate=$videoFrameRate, isPlaying=$isPlaying -> $effectiveFps), renderController=$renderController"
        )
        surfaceView.applyContentFrameRate(effectiveFps)
    }

    // First frame rendered: release the frame-rate vote held behind the gate (see GyroSurfaceView.notifyFirstVideoFrame).
    LaunchedEffect(surfaceView, firstFrameRendered) {
        if (firstFrameRendered) {
            surfaceView.notifyFirstVideoFrame()
        }
    }

    LaunchedEffect(surfaceView, yieldFrameRateToUi) {
        surfaceView.setYieldFrameRateToUi(yieldFrameRateToUi)
    }

    AndroidView(
        factory = {
            surfaceView.also { view ->
                view.renderController = renderController
                onSurfaceViewAvailable?.invoke(view)
            }
        },
        update = { view ->
            view.renderController = renderController
        },
        onRelease = { view ->
            view.renderController = null
        },
        modifier = modifier
    )
}

internal fun resolveEffectiveContentFps(videoFrameRate: Float, isPlaying: Boolean): Float =
    if (isPlaying) videoFrameRate else 0f
