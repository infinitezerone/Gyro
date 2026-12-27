package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.playback.cast.CastController
import dev.gyro.core.playback.cast.DefaultCastController
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.CastTransportState
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * Bridges optional [DefaultCastController] into [DefaultPlaybackSession] so cast state
 * projection, local-host snapshot handoff, and source-switch teardown stay isolated from
 * core session orchestration.
 */
internal class SessionCastBridge(
    private val castController: DefaultCastController?,
    private val engine: PlayerEngine,
    private val sessionStateHolder: PlaybackSessionStateHolder,
    private val scope: CoroutineScope,
) {
    val controller: CastController
        get() = castController ?: CastController.NoOp

    val isConnected: Boolean
        get() = castController?.isConnected == true

    /** Registers the local engine host so [DefaultCastController] can snapshot and resume locally. */
    fun attachLocalHost() {
        castController?.attachLocalHost(
            object : DefaultCastController.LocalPlaybackHost {
                override fun snapshot(): DefaultCastController.LocalMediaSnapshot {
                    val uri = engine.currentUri.value
                    val snap = engine.state.value
                    return DefaultCastController.LocalMediaSnapshot(
                        currentUri = uri,
                        mediaTitle = snap.mediaTitle,
                        timePosMs = engine.readCurrentPositionMs(),
                        durationMs = snap.durationMs,
                        tracks = snap.tracks,
                        httpHeaders = uri?.let { sessionStateHolder.getSessionHeaders(it.toString()) }.orEmpty(),
                    )
                }

                override fun pauseLocal() = engine.pause()

                override fun onCastDisconnected(mediaUri: String?, positionMs: Long, resumeLocal: Boolean) {
                    if (mediaUri != null && positionMs > 0L && engine.currentUri.value?.toString() == mediaUri) {
                        engine.seekTo(positionMs)
                    }
                    if (resumeLocal) {
                        engine.play()
                    }
                }
            }
        )
    }

    val state: StateFlow<PlaybackSnapshot> = projectFlow(engine.state) { snapshot, castState ->
        projectCastSnapshot(snapshot, castState)
    }

    val isPlaying: StateFlow<Boolean> = projectFlow(engine.isPlaying) { localPlaying, castState ->
        when (castState) {
            is CastSessionState.Connected -> castState.transportState == CastTransportState.PLAYING
            is CastSessionState.Connecting -> false
            else -> localPlaying
        }
    }

    val playbackState: StateFlow<PlaybackState> = projectFlow(engine.playbackState) { localState, castState ->
        when (castState) {
            is CastSessionState.Connected -> mapCastTransportToPlaybackState(castState.transportState)
            is CastSessionState.Connecting -> PlaybackState.BUFFERING
            else -> localState
        }
    }

    val timePosMs: StateFlow<Long> = run {
        val activeController = castController
        if (activeController == null) {
            engine.timePosMs
        } else {
            CastProjectedTimePosFlow(engine.timePosMs, activeController.sessionState)
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private class CastProjectedTimePosFlow(
        private val localTimePosMs: StateFlow<Long>,
        private val castSessionState: StateFlow<CastSessionState>,
    ) : StateFlow<Long> {
        override val value: Long
            get() = (castSessionState.value as? CastSessionState.Connected)?.positionMs
                ?: localTimePosMs.value

        override val replayCache: List<Long>
            get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<Long>): Nothing {
            castSessionState
                .flatMapLatest { castState ->
                    if (castState is CastSessionState.Connected) {
                        flowOf(castState.positionMs)
                    } else {
                        localTimePosMs
                    }
                }
                .distinctUntilChanged()
                .collect(collector)
            awaitCancellation()
        }
    }

    fun readCurrentPositionMs(): Long {
        val castState = castController?.sessionState?.value
        return (castState as? CastSessionState.Connected)?.positionMs
            ?: engine.readCurrentPositionMs()
    }

    /** Disconnects active cast when switching to a different target URI. */
    fun disconnectIfUriChanged(targetUri: Uri) {
        val activeController = castController ?: return
        val currentCast = activeController.sessionState.value
        val activeCastUri = (currentCast as? CastSessionState.Connected)?.mediaUri
        if (currentCast !is CastSessionState.Disconnected && activeCastUri != targetUri.toString()) {
            activeController.disconnect(resumeLocal = false)
        }
    }

    /** Disconnects any active cast session on session end and reports whether one was active. */
    fun disconnectOnSessionEnd(): Boolean {
        val activeController = castController ?: return false
        if (activeController.sessionState.value is CastSessionState.Disconnected) return false
        activeController.disconnect(resumeLocal = false)
        return true
    }

    private fun <T> projectFlow(
        localFlow: StateFlow<T>,
        transform: (T, CastSessionState) -> T,
    ): StateFlow<T> {
        val activeController = castController ?: return localFlow
        return combine(localFlow, activeController.sessionState, transform).stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = transform(localFlow.value, activeController.sessionState.value),
        )
    }

    private fun projectCastSnapshot(
        snapshot: PlaybackSnapshot,
        castState: CastSessionState,
    ): PlaybackSnapshot = when (castState) {
        is CastSessionState.Connected -> snapshot.copy(
            isPlaying = castState.transportState == CastTransportState.PLAYING,
            playbackState = mapCastTransportToPlaybackState(castState.transportState),
            durationMs = castState.durationMs.takeIf { it > 0L } ?: snapshot.durationMs,
            mediaTitle = castState.mediaTitle.ifBlank { snapshot.mediaTitle },
        )
        is CastSessionState.Connecting -> snapshot.copy(
            isPlaying = false,
            playbackState = PlaybackState.BUFFERING,
            mediaTitle = castState.mediaTitle.ifBlank { snapshot.mediaTitle },
        )
        else -> snapshot
    }

    private fun mapCastTransportToPlaybackState(transportState: CastTransportState): PlaybackState =
        when (transportState) {
            CastTransportState.TRANSITIONING,
            CastTransportState.IDLE,
            -> PlaybackState.BUFFERING
            CastTransportState.STOPPED,
            CastTransportState.NO_MEDIA,
            -> PlaybackState.ENDED
            CastTransportState.PLAYING,
            CastTransportState.PAUSED,
            -> PlaybackState.READY
        }
}
