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
import dev.gyro.player.external.playlistContainsUri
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

    /**
     * 单例会话是否仍在播本请求的内容。
     *
     * 外部播放器存活期间，用户可从它跳进主 App 点开别的视频——那时会话已换了主人。
     * 结束与结果回报都只能作用于"自己那份"，判据是本请求 uri 是否还在会话队列里。
     */
    private fun isCurrentRequestActive(): Boolean {
        return playlistContainsUri(session.playlist.items.value, loadedRequest?.primaryUri?.toString())
    }

    init {
        viewModelScope.launch {
            session.timePosMs.collect { pos ->
                // 别人接手会话后继续观察会把对方的位置记成本请求的进度。
                if (pos > 0L && isCurrentRequestActive()) lastObservedPositionMs = pos
            }
        }
        viewModelScope.launch {
            session.state.collect { snapshot ->
                if (snapshot.durationMs > 0L && isCurrentRequestActive()) {
                    lastObservedDurationMs = snapshot.durationMs
                }
            }
        }
    }

    /**
     * [replace] 供 `onNewIntent` 使用：singleTask 下同一实例接到连续 VIEW intent，
     * 上一轮的请求保护必须让位，否则第二个视频永远不会被加载。
     */
    fun initialize(request: ExternalPlaybackRequest, replace: Boolean = false) {
        if (loadedRequest == request) return
        if (!replace && loadedRequest != null) return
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
        val ours = isCurrentRequestActive()
        val liveDuration = session.state.value.durationMs
            .takeIf { ours && it > 0L } ?: lastObservedDurationMs
        val livePosition = session.timePosMs.value
            .takeIf { ours && it > 0L } ?: lastObservedPositionMs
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
        // 会话已被主 App 接管时保持不动：退出外部播放器不该顺带终止主 App 的播放。
        if (isCurrentRequestActive()) {
            session.endSession(SessionEndReason.USER_EXIT)
        }
    }
}
