package dev.gyro.core.domain.cast

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.NoOpExternalSubtitleStore
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.SessionExternalSubtitleHolder
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastMediaResolver
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.core.network.cast.CastMediaServer
import dev.gyro.core.network.cast.DlnaControlClient
import dev.gyro.core.network.cast.DlnaDiscovery
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates DLNA discovery, LAN proxy lifecycle, remote AVTransport/RenderingControl commands,
 * and background service keep-alive under [dev.gyro.core.domain.session.DefaultPlaybackSession].
 */
@Singleton
class DefaultCastController internal constructor(
    private val dlnaDiscovery: DlnaDiscovery,
    private val dlnaControlClient: DlnaControlClient,
    private val castMediaResolver: CastMediaResolver,
    private val castMediaServer: CastMediaServer,
    private val scope: CoroutineScope,
    private val serviceLauncher: PlaybackServiceLauncher = PlaybackServiceLauncher.NoOp,
    private val externalSubtitleHolder: SessionExternalSubtitleHolder = SessionExternalSubtitleHolder(),
    private val externalSubtitleStore: ExternalSubtitleStore = NoOpExternalSubtitleStore,
    private val clock: GyroClock = GyroClock.System,
) : CastController {

    internal data class LocalMediaSnapshot(
        val currentUri: Uri?,
        val mediaTitle: String,
        val timePosMs: Long,
        val durationMs: Long,
        val tracks: List<TrackInfo>,
        val httpHeaders: Map<String, String>,
    )

    internal interface LocalPlaybackHost {
        fun snapshot(): LocalMediaSnapshot
        fun pauseLocal()
        fun onCastDisconnected(mediaUri: String?, positionMs: Long, resumeLocal: Boolean)
    }

    @Inject
    constructor(
        dlnaDiscovery: DlnaDiscovery,
        dlnaControlClient: DlnaControlClient,
        castMediaResolver: CastMediaResolver,
        castMediaServer: CastMediaServer,
        serviceLauncher: PlaybackServiceLauncher,
        externalSubtitleHolder: SessionExternalSubtitleHolder,
        externalSubtitleStore: ExternalSubtitleStore,
        @ApplicationScope scope: CoroutineScope,
    ) : this(
        dlnaDiscovery = dlnaDiscovery,
        dlnaControlClient = dlnaControlClient,
        castMediaResolver = castMediaResolver,
        castMediaServer = castMediaServer,
        scope = scope,
        serviceLauncher = serviceLauncher,
        externalSubtitleHolder = externalSubtitleHolder,
        externalSubtitleStore = externalSubtitleStore,
        clock = GyroClock.System,
    )

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    override val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _sessionState = MutableStateFlow<CastSessionState>(CastSessionState.Disconnected)
    override val sessionState: StateFlow<CastSessionState> = _sessionState.asStateFlow()

    private val sessionGeneration = AtomicLong(0L)
    private var discoveryJob: Job? = null
    private var sessionJob: Job? = null
    private var pollJob: Job? = null
    private var volumeJob: Job? = null
    private var protocolInfoJob: Job? = null

    @Volatile
    private var localHost: LocalPlaybackHost? = null

    @Volatile
    private var seekSuppressionUntilMs: Long = 0L

    internal fun attachLocalHost(host: LocalPlaybackHost) {
        localHost = host
    }

    internal val isConnected: Boolean
        get() = _sessionState.value is CastSessionState.Connected

    override fun startDiscovery() {
        discoveryJob?.cancel()
        _isScanning.value = true
        discoveryJob = scope.launch {
            try {
                dlnaDiscovery.discoverDevices().collect { found ->
                    val connectedDevice = (_sessionState.value as? CastSessionState.Connected)?.device
                    _devices.value = if (connectedDevice != null && found.none { it.id == connectedDevice.id }) {
                        (found + connectedDevice).sortedBy { it.name.lowercase() }
                    } else {
                        found
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep whatever devices were discovered prior to a transient network error.
            } finally {
                _isScanning.value = false
            }
        }
    }

    override fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _isScanning.value = false
    }

    override fun castCurrentMedia(device: CastDevice) {
        val local = localHost?.snapshot() ?: return
        val currentUri = local.currentUri ?: return
        val activeConnected = _sessionState.value as? CastSessionState.Connected
        val startPosMs = if (activeConnected != null && activeConnected.mediaUri == currentUri.toString()) {
            activeConnected.positionMs
        } else {
            local.timePosMs.coerceAtLeast(0L)
        }
        val title = local.mediaTitle.ifBlank {
            currentUri.lastPathSegment ?: "Video"
        }
        val subtitlePath = resolveCompanionSubtitlePath(currentUri, local.tracks)
        castMedia(
            device = device,
            uri = currentUri.toString(),
            title = title,
            startPositionMs = startPosMs,
            httpHeaders = local.httpHeaders,
            subtitlePath = subtitlePath,
        )
    }

    override fun castMedia(
        device: CastDevice,
        uri: String,
        title: String,
        startPositionMs: Long,
        httpHeaders: Map<String, String>,
        subtitlePath: String?,
    ) {
        val gen = sessionGeneration.incrementAndGet()
        sessionJob?.cancel()
        pollJob?.cancel()
        pollJob = null
        volumeJob?.cancel()
        volumeJob = null
        protocolInfoJob?.cancel()
        protocolInfoJob = null
        localHost?.pauseLocal()
        _sessionState.value = CastSessionState.Connecting(device = device, mediaTitle = title)

        sessionJob = scope.launch {
            try {
                val target = castMediaResolver.resolveForCast(
                    uri = uri,
                    title = title,
                    httpHeaders = httpHeaders,
                    subtitlePath = subtitlePath,
                )
                if (sessionGeneration.get() != gen) {
                    if (target.isProxied) castMediaServer.stop()
                    return@launch
                }

                dlnaControlClient.setMediaAndPlay(device, target)
                if (sessionGeneration.get() != gen) {
                    if (target.isProxied) castMediaServer.stop()
                    return@launch
                }

                val initialVolume = if (device.renderingControlUrl != null) {
                    runCatching { dlnaControlClient.getVolume(device) }.getOrNull() ?: -1
                } else {
                    -1
                }
                val initialMute = if (device.renderingControlUrl != null) {
                    runCatching { dlnaControlClient.getMute(device) }.getOrNull() ?: false
                } else {
                    false
                }

                val fallbackDurationMs = localHost?.snapshot()?.durationMs?.coerceAtLeast(0L) ?: 0L
                _sessionState.value = CastSessionState.Connected(
                    device = device,
                    mediaTitle = target.title,
                    mediaUri = uri,
                    transportState = CastTransportState.TRANSITIONING,
                    positionMs = startPositionMs.coerceAtLeast(0L),
                    durationMs = fallbackDurationMs,
                    volume = initialVolume,
                    isMuted = initialMute,
                )
                serviceLauncher.start()
                startProtocolInfoQuery(device, gen)

                if (startPositionMs > INITIAL_SEEK_THRESHOLD_MS) {
                    performInitialSeek(device, startPositionMs, gen)
                }
                if (sessionGeneration.get() == gen) {
                    startPolling(device, gen)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                if (sessionGeneration.get() == gen) {
                    castMediaServer.stop()
                    _sessionState.value = CastSessionState.Error(
                        device = device,
                        message = t.message.orEmpty().ifBlank { "Cast connection failed" },
                    )
                }
            }
        }
    }

    override fun play() {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        val gen = sessionGeneration.get()
        scope.launch {
            runCatching { dlnaControlClient.play(connected.device) }.onSuccess {
                updateConnectedState(gen) { it.copy(transportState = CastTransportState.PLAYING) }
            }
        }
    }

    override fun pause() {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        val gen = sessionGeneration.get()
        scope.launch {
            runCatching { dlnaControlClient.pause(connected.device) }.onSuccess {
                updateConnectedState(gen) { it.copy(transportState = CastTransportState.PAUSED) }
            }
        }
    }

    override fun togglePlayPause() {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        when (connected.transportState) {
            CastTransportState.PLAYING, CastTransportState.TRANSITIONING -> pause()
            CastTransportState.PAUSED,
            CastTransportState.STOPPED,
            CastTransportState.IDLE,
            CastTransportState.NO_MEDIA,
            -> play()
        }
    }

    override fun seekTo(positionMs: Long) {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        val gen = sessionGeneration.get()
        val clamped = if (connected.durationMs > 0L) {
            positionMs.coerceIn(0L, connected.durationMs)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        seekSuppressionUntilMs = clock.nowEpochMs() + SEEK_SUPPRESSION_WINDOW_MS
        updateConnectedState(gen) { it.copy(positionMs = clamped) }
        scope.launch {
            runCatching { dlnaControlClient.seek(connected.device, clamped) }
        }
    }

    override fun seekRelative(offsetMs: Long) {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        seekTo(connected.positionMs + offsetMs)
    }

    override fun setVolume(volumePercent: Int) {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        if (connected.device.renderingControlUrl == null) return
        val clamped = volumePercent.coerceIn(0, 100)
        val gen = sessionGeneration.get()
        updateConnectedState(gen) { it.copy(volume = clamped, isMuted = if (clamped > 0) false else it.isMuted) }
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(VOLUME_COALESCE_MS)
            if (sessionGeneration.get() == gen) {
                runCatching { dlnaControlClient.setVolume(connected.device, clamped) }
            }
        }
    }

    override fun toggleMute() {
        val connected = _sessionState.value as? CastSessionState.Connected ?: return
        if (connected.device.renderingControlUrl == null) return
        val nextMuted = !connected.isMuted
        val gen = sessionGeneration.get()
        updateConnectedState(gen) { it.copy(isMuted = nextMuted) }
        scope.launch {
            runCatching { dlnaControlClient.setMute(connected.device, nextMuted) }
        }
    }

    override fun disconnect(resumeLocal: Boolean) {
        val previous = _sessionState.value
        sessionGeneration.incrementAndGet()
        sessionJob?.cancel()
        sessionJob = null
        pollJob?.cancel()
        pollJob = null
        volumeJob?.cancel()
        volumeJob = null
        protocolInfoJob?.cancel()
        protocolInfoJob = null
        _sessionState.value = CastSessionState.Disconnected

        val device = when (previous) {
            is CastSessionState.Connected -> previous.device
            is CastSessionState.Connecting -> previous.device
            is CastSessionState.Error -> previous.device
            CastSessionState.Disconnected -> null
        }

        scope.launch {
            if (device != null) {
                runCatching { dlnaControlClient.stop(device) }
            }
            castMediaServer.stop()
        }

        val lastMediaUri = (previous as? CastSessionState.Connected)?.mediaUri
        val lastPosMs = (previous as? CastSessionState.Connected)?.positionMs ?: 0L
        localHost?.onCastDisconnected(lastMediaUri, lastPosMs, resumeLocal)
    }

    private fun resolveCompanionSubtitlePath(uri: Uri, tracks: List<TrackInfo>): String? {
        val persisted = externalSubtitleHolder.getForUri(uri)
        if (persisted.isEmpty()) return null
        val selectedSubTitle = tracks
            .firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }
            ?.title
        val candidate = if (!selectedSubTitle.isNullOrBlank()) {
            persisted.firstOrNull {
                it.title == selectedSubTitle || it.fileName == selectedSubTitle
            } ?: persisted.last()
        } else {
            persisted.last()
        }
        return externalSubtitleStore.resolveFile(candidate)?.takeIf { it.isFile }?.absolutePath
    }

    private suspend fun performInitialSeek(device: CastDevice, targetMs: Long, gen: Long) {
        repeat(INITIAL_SEEK_WAIT_ATTEMPTS) {
            if (sessionGeneration.get() != gen) return
            val state = runCatching { dlnaControlClient.getTransportInfo(device) }.getOrNull()
            if (state == CastTransportState.PLAYING) {
                seekSuppressionUntilMs = clock.nowEpochMs() + SEEK_SUPPRESSION_WINDOW_MS
                runCatching { dlnaControlClient.seek(device, targetMs) }
                return
            }
            delay(INITIAL_SEEK_POLL_MS)
        }
        if (sessionGeneration.get() == gen) {
            seekSuppressionUntilMs = clock.nowEpochMs() + SEEK_SUPPRESSION_WINDOW_MS
            runCatching { dlnaControlClient.seek(device, targetMs) }
        }
    }

    private fun startPolling(device: CastDevice, gen: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var tick = 0
            while (isActive && sessionGeneration.get() == gen) {
                delay(POLL_INTERVAL_MS)
                if (sessionGeneration.get() != gen) break
                val posInfo = runCatching { dlnaControlClient.getPositionInfo(device) }.getOrNull()
                val transport = runCatching { dlnaControlClient.getTransportInfo(device) }.getOrNull()
                val shouldPollAudio = device.renderingControlUrl != null && tick % AUDIO_POLL_STRIDE == 0
                val volume = if (shouldPollAudio) runCatching { dlnaControlClient.getVolume(device) }.getOrNull() else null
                val muted = if (shouldPollAudio) runCatching { dlnaControlClient.getMute(device) }.getOrNull() else null
                tick++

                val now = clock.nowEpochMs()
                updateConnectedState(gen) { current ->
                    val nextPosition = if (now < seekSuppressionUntilMs || posInfo == null) {
                        current.positionMs
                    } else if (posInfo.positionMs > 0L || transport == CastTransportState.STOPPED) {
                        posInfo.positionMs
                    } else {
                        current.positionMs
                    }
                    val nextDuration = posInfo?.durationMs?.takeIf { it > 0L } ?: current.durationMs
                    current.copy(
                        transportState = transport ?: current.transportState,
                        positionMs = nextPosition,
                        durationMs = nextDuration,
                        volume = volume ?: current.volume,
                        isMuted = muted ?: current.isMuted,
                    )
                }
            }
        }
    }

    /**
     * Best-effort capability lookup: keeps the cast usable when ConnectionManager is missing,
     * times out, or returns malformed protocolInfo data.
     */
    private fun startProtocolInfoQuery(device: CastDevice, gen: Long) {
        if (device.connectionManagerControlUrl == null) return
        protocolInfoJob?.cancel()
        protocolInfoJob = scope.launch {
            val protocols = try {
                dlnaControlClient.getSinkProtocolInfo(device)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                emptyList()
            }
            updateConnectedState(gen) { it.copy(sinkProtocolInfo = protocols) }
        }
    }

    private inline fun updateConnectedState(
        expectedGen: Long,
        crossinline transform: (CastSessionState.Connected) -> CastSessionState.Connected,
    ) {
        if (sessionGeneration.get() != expectedGen) return
        _sessionState.update { current ->
            if (current is CastSessionState.Connected && sessionGeneration.get() == expectedGen) {
                transform(current)
            } else {
                current
            }
        }
    }

    private companion object {
        private const val POLL_INTERVAL_MS = 1_000L
        private const val AUDIO_POLL_STRIDE = 3
        private const val INITIAL_SEEK_THRESHOLD_MS = 2_000L
        private const val INITIAL_SEEK_WAIT_ATTEMPTS = 6
        private const val INITIAL_SEEK_POLL_MS = 400L
        private const val SEEK_SUPPRESSION_WINDOW_MS = 2_500L
        private const val VOLUME_COALESCE_MS = 120L
    }
}
