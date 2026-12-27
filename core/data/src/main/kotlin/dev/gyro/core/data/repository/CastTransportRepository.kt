package dev.gyro.core.data.repository

import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaTarget
import dev.gyro.core.model.CastPositionInfo
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.model.DlnaProtocolInfo
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.DlnaControlClient
import dev.gyro.core.network.cast.DlnaDiscovery
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * Facade over DLNA discovery, SOAP playback control, and the local cast relay server so
 * `:core:domain` coordinates casting without depending directly on `:core:network`.
 */
interface CastTransportRepository {
    fun discoverDevices(): Flow<List<CastDevice>>
    suspend fun setMediaAndPlay(device: CastDevice, target: CastMediaTarget)
    suspend fun play(device: CastDevice)
    suspend fun pause(device: CastDevice)
    suspend fun stop(device: CastDevice)
    suspend fun seek(device: CastDevice, positionMs: Long)
    suspend fun getPositionInfo(device: CastDevice): CastPositionInfo
    suspend fun getTransportInfo(device: CastDevice): CastTransportState
    suspend fun getSinkProtocolInfo(device: CastDevice): List<DlnaProtocolInfo>
    suspend fun getVolume(device: CastDevice): Int?
    suspend fun setVolume(device: CastDevice, volumePercent: Int)
    suspend fun getMute(device: CastDevice): Boolean?
    suspend fun setMute(device: CastDevice, muted: Boolean)
    fun stopMediaServer()
}

@Singleton
class DefaultCastTransportRepository @Inject constructor(
    private val dlnaDiscovery: DlnaDiscovery,
    private val dlnaControlClient: DlnaControlClient,
    private val castMediaServer: CastMediaServer,
) : CastTransportRepository {

    override fun discoverDevices(): Flow<List<CastDevice>> = dlnaDiscovery.discoverDevices()

    override suspend fun setMediaAndPlay(device: CastDevice, target: CastMediaTarget) {
        dlnaControlClient.setMediaAndPlay(device, target)
    }

    override suspend fun play(device: CastDevice) {
        dlnaControlClient.play(device)
    }

    override suspend fun pause(device: CastDevice) {
        dlnaControlClient.pause(device)
    }

    override suspend fun stop(device: CastDevice) {
        dlnaControlClient.stop(device)
    }

    override suspend fun seek(device: CastDevice, positionMs: Long) {
        dlnaControlClient.seek(device, positionMs)
    }

    override suspend fun getPositionInfo(device: CastDevice): CastPositionInfo =
        dlnaControlClient.getPositionInfo(device)

    override suspend fun getTransportInfo(device: CastDevice): CastTransportState =
        dlnaControlClient.getTransportInfo(device)

    override suspend fun getSinkProtocolInfo(device: CastDevice): List<DlnaProtocolInfo> =
        dlnaControlClient.getSinkProtocolInfo(device)

    override suspend fun getVolume(device: CastDevice): Int? =
        dlnaControlClient.getVolume(device)

    override suspend fun setVolume(device: CastDevice, volumePercent: Int) {
        dlnaControlClient.setVolume(device, volumePercent)
    }

    override suspend fun getMute(device: CastDevice): Boolean? =
        dlnaControlClient.getMute(device)

    override suspend fun setMute(device: CastDevice, muted: Boolean) {
        dlnaControlClient.setMute(device, muted)
    }

    override fun stopMediaServer() {
        castMediaServer.stop()
    }
}
