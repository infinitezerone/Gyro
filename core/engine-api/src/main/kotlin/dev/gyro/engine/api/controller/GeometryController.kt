package dev.gyro.engine.api.controller

import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.VideoScale
import dev.gyro.engine.model.HdrDisplayCapabilities
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.VideoDimensions
import kotlinx.coroutines.flow.StateFlow

/**
 * Controller interface for video dimensions, aspect ratio, frame rate, HDR display, and zoom/pan.
 */
interface GeometryController {
    val videoDimensions: StateFlow<VideoDimensions>
    val videoAspect: StateFlow<Float>
    val videoFrameRate: StateFlow<Float>
    val resizeMode: StateFlow<ResizeMode>
    val isHdr: StateFlow<Boolean>
    val hdrFormat: StateFlow<String>
    val geometryReady: StateFlow<Boolean>
    val firstFrameRendered: StateFlow<Boolean>
    val videoRotation: StateFlow<Int>
    val videoHFlip: StateFlow<Boolean>

    /** Whole-panel capability table; see [RenderController.setDisplayCapabilities]. */
    fun setDisplayCapabilities(capabilities: HdrDisplayCapabilities) {}
    fun updateDisplayRefreshRate(rate: Float)
    fun setResizeMode(mode: ResizeMode)
    fun setHdrOutputMode(mode: HdrOutputMode)
    fun setToneMappingAlgorithm(algorithm: ToneMappingAlgorithm)
    fun setVideoScale(scale: VideoScale)
    fun setInterpolation(enabled: Boolean)
    fun setVideoRotation(degrees: Int)
    fun setVideoHFlip(enabled: Boolean)
    fun resetZoomAndPan()
}
