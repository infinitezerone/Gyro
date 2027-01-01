package dev.gyro.player

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.toPlaylistMediaItem
import dev.gyro.core.playback.model.PlaybackSessionInfo
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.player.external.ExternalPlaybackIntentParser
import dev.gyro.player.external.ExternalPlaybackRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
    private val m3uImportRepository: M3uImportRepository? = null,
) : ViewModel() {

    val uiState: StateFlow<MainActivityUiState> = settingsRepository.settings
        .map { MainActivityUiState.Success(it) }
        .stateIn(
            scope = viewModelScope,
            initialValue = MainActivityUiState.Loading,
            started = SharingStarted.WhileSubscribed(5_000),
        )

    val sessionInfo: StateFlow<PlaybackSessionInfo> = session.sessionInfo

    private val _isResolvingExternalRequest = MutableStateFlow(false)
    val isResolvingExternalRequest: StateFlow<Boolean> = _isResolvingExternalRequest.asStateFlow()

    private var externalResolveJob: Job? = null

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
        thumbnailUrl: String? = null,
    ) {
        session.load(
            PlaybackSource.Single(
                uri = uri,
                displayTitle = displayTitle,
                startPositionOverrideMs = startPositionOverrideMs,
                httpHeaders = httpHeaders,
                httpHeadersExplicit = httpHeadersExplicit,
                preferOnline = preferOnline,
                thumbnailUrl = thumbnailUrl,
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
    fun onExternalRequest(
        request: ExternalPlaybackRequest,
        onResolvedUri: (Uri) -> Unit = {},
    ) {
        externalResolveJob?.cancel()
        val repo = m3uImportRepository
        if (repo != null && ExternalPlaybackIntentParser.isExternalM3uRequest(request)) {
            _isResolvingExternalRequest.value = true
            var job: Job? = null
            job = viewModelScope.launch {
                try {
                    val scheme = request.primaryUri.scheme?.lowercase()
                    val doc = runCatching {
                        if (scheme == "http" || scheme == "https") {
                            repo.loadFromUrl(request.primaryUri.toString(), request.httpHeaders)
                        } else {
                            repo.loadFromUri(request.primaryUri)
                        }
                    }.getOrNull()
                    val parsed = doc?.parsed
                    if (parsed != null && parsed.entries.isNotEmpty() && !parsed.isHlsMediaPlaylist) {
                        val items = parsed.entries.map { it.toPlaylistMediaItem() }
                        val mergedHeaders = request.httpHeaders + parsed.entries.first().httpHeaders
                        session.load(
                            PlaybackSource.FromPlaylist(
                                playlist = items,
                                targetItem = items.first(),
                                startPositionOverrideMs = request.startPositionMs,
                                httpHeaders = mergedHeaders,
                                externalSubtitles = request.subtitles,
                            )
                        )
                        onResolvedUri(items.first().uriString.toUri())
                    } else {
                        loadDirectExternalRequest(request)
                        onResolvedUri(request.primaryUri)
                    }
                } finally {
                    if (externalResolveJob === job) {
                        _isResolvingExternalRequest.value = false
                    }
                }
            }
            externalResolveJob = job
            return
        }
        _isResolvingExternalRequest.value = false
        loadDirectExternalRequest(request)
        onResolvedUri(request.primaryUri)
    }

    private fun loadDirectExternalRequest(request: ExternalPlaybackRequest) {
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
     * Warms the mpv native core while idle: libmpv loading + context creation (~100ms) moves out of
     * the navigation transition on first entry into the player, eliminating jank there. Idempotent and a no-op when playback is already active.
     */
    fun warmUpPlayerEngine() {
        session.warmUp()
    }
}
