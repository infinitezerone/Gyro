package dev.gyro.player

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.playback.model.PlaybackSessionInfo
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * UI state for [MainActivity], following the Now in Android architecture pattern.
 * Completely decoupled from playback engine details; all session operations go through
 * [PlaybackSession] in `:core:domain`.
 */
sealed interface MainActivityUiState {
    data object Loading : MainActivityUiState
    data class Success(val settings: UserSettings) : MainActivityUiState
}

@HiltViewModel
class MainActivityViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    private val session: PlaybackSession,
) : ViewModel() {

    val uiState: StateFlow<MainActivityUiState> = settingsRepository.settings
        .map { MainActivityUiState.Success(it) }
        .stateIn(
            scope = viewModelScope,
            initialValue = MainActivityUiState.Loading,
            started = SharingStarted.WhileSubscribed(5_000),
        )

    val sessionInfo: StateFlow<PlaybackSessionInfo> = session.sessionInfo

    fun onPlayVideo(
        item: VideoMediaItem,
        currentList: List<VideoMediaItem>,
        httpHeaders: Map<String, String> = emptyMap(),
        startPositionOverrideMs: Long? = null,
        preferOnline: Boolean = false,
    ) {
        session.load(
            PlaybackSource.FromPlaylist(
                playlist = currentList,
                targetItem = item,
                startPositionOverrideMs = startPositionOverrideMs,
                httpHeaders = httpHeaders,
                preferOnline = preferOnline,
            )
        )
    }

    fun onPlaySingleUri(
        uri: Uri,
        httpHeaders: Map<String, String> = emptyMap(),
        httpHeadersExplicit: Boolean = false,
        displayTitle: String? = null,
        startPositionOverrideMs: Long? = null,
        preferOnline: Boolean = false,
    ) {
        session.load(
            PlaybackSource.Single(
                uri = uri,
                displayTitle = displayTitle,
                startPositionOverrideMs = startPositionOverrideMs,
                httpHeaders = httpHeaders,
                httpHeadersExplicit = httpHeadersExplicit,
                preferOnline = preferOnline,
            )
        )
    }

    /**
     * Loads a playback request that arrived from outside the app (VIEW / SEND intent).
     *
     * This used to live in a separate host activity. It does not any more: without a result to
     * report, the only thing a second host bought was a second task -- and with it a duplicate
     * recents entry, a picture-in-picture window floating over the library, and Back from settings
     * landing back in the video.
     */
    fun onExternalRequest(request: dev.gyro.player.external.ExternalPlaybackRequest) {
        val source = if (request.playlist.size > 1) {
            val target = request.playlist.getOrElse(request.targetItemIndex) { request.playlist.first() }
            PlaybackSource.FromPlaylist(
                playlist = request.playlist,
                targetItem = target,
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

    fun handleAppStart() {
        session.handleAppForeground()
    }

    fun handleAppStop(isPip: Boolean) {
        session.handleAppBackground(isPip)
    }

    fun onPlayerDestinationRemoved() {
        session.endSession(SessionEndReason.USER_EXIT)
    }

    /**
     * 空闲时预热 mpv native 核心：libmpv 加载 + context 创建（约百毫秒级）挪出
     * 「首次进入播放页」的导航转场瞬间，消除该场景的掉帧。幂等，已在播放中调用为 no-op。
     */
    fun warmUpPlayerEngine() {
        session.warmUp()
    }
}
