package dev.gyro.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.VideoDimensions

/**
 * Single owner of the player viewport's measured geometry - the state cluster that gestures,
 * PiP window params, the shutter-reveal policy and the persistent-surface transform all read.
 *
 * This cluster was the breeding ground of the 2026-11-08 "corner jump" regression: five
 * independent `remember { mutableStateOf }` slots scattered across the screen body, written from
 * three different callbacks. They now live here so the write sites are named events instead of
 * bare assignments, and every consumer reads one object.
 *
 * The holder owns only the *measured* sources; everything derived from them (content bounds,
 * cover size, sheet shift) stays keyed `remember` in the composition - that keeps recomposition
 * behavior identical to the pre-extraction code.
 */
internal class PlayerViewportState {
    /** Size of the fullscreen player Box, as reported by `onSizeChanged`. */
    var containerSize by mutableStateOf(IntSize.Zero)
        private set

    /**
     * The PiP source-rect hint describes where the video sits in the *fullscreen* window and only
     * matters for the enter transition. Sizing it from the container while already in picture in
     * picture would rebuild the params for the shrunk window, and every re-applied params set
     * makes the system run the resize again - that second pass is the flash seen on entering PiP.
     */
    var fullscreenContainerSize by mutableStateOf(IntSize.Zero)
        private set

    /** Window-space origin of the fullscreen player Box, frozen during PiP transitions. */
    var fullscreenContainerOriginInWindow by mutableStateOf(IntOffset.Zero)
        private set

    /** Position of the video container inside the screen Box, from `onGloballyPositioned`. */
    var videoContainerOrigin by mutableStateOf(Offset.Zero)
        private set

    /** Layout size of the video container (the persistent GyroPlayerSurface host). */
    var videoContainerSize by mutableStateOf(IntSize.Zero)
        private set

    /** Exact bounds of the video surface in window coordinates for seamless PiP sourceRectHint. */
    var videoBoundsInWindow by mutableStateOf<android.graphics.Rect?>(null)
        private set

    /**
     * Buffer dims actually applied by the platform, forwarded from GyroPlayerSurface's
     * `onAppliedBufferSizeChanged`. Unlike the requested lock these reflect the live BufferQueue.
     */
    var appliedBufferSize by mutableStateOf(IntSize.Zero)
        private set

    /**
     * @param freezeFullscreen true while a PiP enter/exit is in flight. The system's
     *   picture-in-picture mode callback lags the physical window resize by frames: the PiP
     *   window shrink arrives as an ordinary `onSizeChanged` while [PlayerPipState.isPipLayout]
     *   is still false, so gating on the layout flag alone poisons this rect with the PiP
     *   window size and re-fires PIP params mid-animation (mask / black-edge artifacts).
     */
    fun onContainerSized(size: IntSize, freezeFullscreen: Boolean) {
        containerSize = size
        if (!freezeFullscreen) fullscreenContainerSize = size
    }

    fun onContainerPositionedInWindow(origin: IntOffset, freezeFullscreen: Boolean) {
        if (!freezeFullscreen) fullscreenContainerOriginInWindow = origin
    }

    /** @return true when the container's layout size changed (drives the CONTAINER_LAYOUT trace). */
    fun onVideoContainerPlaced(
        origin: Offset,
        size: IntSize,
        boundsInWindow: android.graphics.Rect? = null
    ): Boolean {
        val sizeChanged = videoContainerSize != size
        videoContainerOrigin = origin
        videoContainerSize = size
        if (boundsInWindow != null) {
            videoBoundsInWindow = boundsInWindow
        }
        return sizeChanged
    }

    fun onAppliedBufferSizeChanged(size: IntSize) {
        appliedBufferSize = size
    }
}

@Composable
internal fun rememberPlayerViewportState(): PlayerViewportState = remember { PlayerViewportState() }

/**
 * Purely computes the centered resting video rectangle in container-local coordinates from
 * [containerSize], [videoAspect], and [resizeMode], decoupled from the underlying SurfaceView's
 * layout bounds.
 */
internal fun computeRestingVideoBounds(
    containerSize: IntSize,
    videoAspect: Float,
    resizeMode: ResizeMode,
): Rect? {
    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    if (cw <= 0f || ch <= 0f) return null

    val (w, h) = when (resizeMode) {
        ResizeMode.FIT -> fitSizeInBox(cw, ch, videoAspect)
        ResizeMode.ASPECT_16_9 -> fitSizeInBox(cw, ch, 16f / 9f)
        ResizeMode.ASPECT_4_3 -> fitSizeInBox(cw, ch, 4f / 3f)
        ResizeMode.CROP,
        ResizeMode.STRETCH -> cw to ch
    }
    val left = (cw - w) / 2f
    val top = (ch - h) / 2f
    return Rect(left = left, top = top, right = left + w, bottom = top + h)
}

private fun fitSizeInBox(boxW: Float, boxH: Float, aspect: Float): Pair<Float, Float> {
    if (aspect <= 0f) return boxW to boxH
    return if (boxW / boxH > aspect) {
        (boxH * aspect) to boxH
    } else {
        boxW to (boxW / aspect)
    }
}

/** Resting video rectangle in container-local coordinates plus its bottom edge in dp. */
internal data class VideoFrameBounds(
    val rect: Rect?,
    val bottomDp: Dp?,
)

/**
 * Derives the resting video rectangle from the measured viewport, for the chrome that has to sit
 * against the frame rather than the container edge.
 *
 * Still keyed `remember` in the composition, per [PlayerViewportState]'s contract: this only names
 * the derivation that used to be inlined at the screen's top level.
 */
@Composable
internal fun rememberVideoFrameBounds(
    viewport: PlayerViewportState,
    videoAspect: Float,
    videoDimensions: VideoDimensions,
    resizeMode: ResizeMode,
    videoSourceRect: android.graphics.Rect?,
): VideoFrameBounds {
    val density = LocalDensity.current
    val effectiveVideoAspect = remember(videoAspect, videoDimensions) {
        when {
            videoAspect > 0f -> videoAspect
            videoDimensions.height > 0 -> videoDimensions.width.toFloat() / videoDimensions.height
            else -> 0f
        }
    }
    val rect = remember(
        viewport.containerSize,
        effectiveVideoAspect,
        resizeMode,
        videoSourceRect,
    ) {
        computeRestingVideoBounds(
            containerSize = viewport.containerSize,
            videoAspect = effectiveVideoAspect,
            resizeMode = resizeMode,
        ) ?: videoSourceRect?.let {
            Rect(
                left = it.left.toFloat(),
                top = it.top.toFloat(),
                right = it.right.toFloat(),
                bottom = it.bottom.toFloat(),
            )
        }
    }
    val bottomDp = remember(
        rect,
        viewport.containerSize,
        viewport.videoContainerOrigin,
        viewport.videoContainerSize,
        density,
    ) {
        val bottomPx = rect?.let { bounds ->
            val maxH = viewport.containerSize.height.toFloat()
            if (maxH > 0f) bounds.bottom.coerceAtMost(maxH) else bounds.bottom
        } ?: if (viewport.videoContainerSize.height > 0) {
            viewport.videoContainerOrigin.y + viewport.videoContainerSize.height
        } else null
        bottomPx?.let { with(density) { it.toDp() } }
    }
    return VideoFrameBounds(rect = rect, bottomDp = bottomDp)
}
