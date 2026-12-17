package dev.gyro.core.domain.cast

import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import kotlinx.coroutines.flow.StateFlow

/**
 * Authoritative application-scoped controller for DLNA/UPnP casting.
 */
interface CastController {
    val devices: StateFlow<List<CastDevice>>
    val isScanning: StateFlow<Boolean>
    val sessionState: StateFlow<CastSessionState>

    fun startDiscovery()
    fun stopDiscovery()

    fun castCurrentMedia(device: CastDevice)

    fun castMedia(
        device: CastDevice,
        uri: String,
        title: String,
        startPositionMs: Long = 0L,
        httpHeaders: Map<String, String> = emptyMap(),
        subtitlePath: String? = null,
    )

    fun play()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekRelative(offsetMs: Long)
    fun setVolume(volumePercent: Int)
    fun toggleMute()
    fun disconnect(resumeLocal: Boolean = false)
}
