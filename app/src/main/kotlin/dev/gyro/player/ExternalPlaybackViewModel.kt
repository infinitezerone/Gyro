package dev.gyro.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.session.PlaybackSession
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.model.PlaybackState
import dev.gyro.player.external.ExternalPlaybackRequest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ExternalPlaybackViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    private val session: PlaybackSession,
) : ViewModel() {

    val settings: StateFlow<UserSettings> = settingsRepository.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserSettings(),
        )

    val playbackState: StateFlow<PlaybackState> get() = session.playbackState
    val canAutoAdvanceNext: Boolean get() = session.playlist.hasAutoAdvanceTarget

    private var loadedRequest: ExternalPlaybackRequest? = null
    private var sessionEnded: Boolean = false
    private var lastObservedPositionMs: Long = 0L
    private var lastObservedDurationMs: Long = 0L

    init {
        viewModelScope.launch {
            session.timePosMs.collect { pos ->
                if (pos > 0L) lastObservedPositionMs = pos
            }
        }
        viewModelScope.launch {
            session.state.collect { snapshot ->
                if (snapshot.durationMs > 0L) {
                    lastObservedDurationMs = snapshot.durationMs
                }
            }
        }
    }

    fun initialize(request: ExternalPlaybackRequest) {
        if (loadedRequest != null) return
        loadedRequest = request
        sessionEnded = false
        lastObservedPositionMs = request.startPositionMs ?: 0L
        lastObservedDurationMs = 0L

        val source = if (request.playlist.size > 1) {
            val targetItem = request.playlist.getOrElse(request.targetItemIndex) { request.playlist.first() }
            PlaybackSource.FromPlaylist(
                playlist = request.playlist,
                targetItem = targetItem,
                startPositionOverrideMs = request.startPositionMs,
                httpHeaders = request.httpHeaders,
                externalSubtitles = request.subtitles,
            )
        } else {
            PlaybackSource.Single(
                uri = request.primaryUri,
                displayTitle = request.title,
                skipIfAlreadyActive = false,
                startPositionOverrideMs = request.startPositionMs,
                httpHeaders = request.httpHeaders,
                externalSubtitles = request.subtitles,
            )
        }
        session.load(source)
    }

    fun snapshotResultTiming(completed: Boolean): Pair<Long, Long> {
        val liveDuration = session.state.value.durationMs.takeIf { it > 0L } ?: lastObservedDurationMs
        val livePosition = session.timePosMs.value.takeIf { it > 0L } ?: lastObservedPositionMs
        val finalPos = if (completed && liveDuration > 0L) {
            liveDuration
        } else {
            livePosition
        }
        return finalPos to liveDuration
    }

    fun handleAppStop(isPip: Boolean) {
        session.handleAppBackground(isPip)
    }

    fun endExternalSession() {
        if (sessionEnded) return
        sessionEnded = true
        session.endSession(SessionEndReason.USER_EXIT)
    }
}
