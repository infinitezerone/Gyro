package dev.gyro.core.playback.cast

import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Session-scoped controller for DLNA/UPnP casting exposed via
 * [dev.gyro.core.playback.session.PlaybackSession.cast].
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

    object NoOp : CastController {
        override val devices: StateFlow<List<CastDevice>> = MutableStateFlow(emptyList())
        override val isScanning: StateFlow<Boolean> = MutableStateFlow(false)
        override val sessionState: StateFlow<CastSessionState> = MutableStateFlow(CastSessionState.Disconnected)
        override fun startDiscovery() = Unit
        override fun stopDiscovery() = Unit
        override fun castCurrentMedia(device: CastDevice) = Unit
        override fun castMedia(
            device: CastDevice,
            uri: String,
            title: String,
            startPositionMs: Long,
            httpHeaders: Map<String, String>,
            subtitlePath: String?,
        ) = Unit
        override fun play() = Unit
        override fun pause() = Unit
        override fun togglePlayPause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun seekRelative(offsetMs: Long) = Unit
        override fun setVolume(volumePercent: Int) = Unit
        override fun toggleMute() = Unit
        override fun disconnect(resumeLocal: Boolean) = Unit
    }
}
