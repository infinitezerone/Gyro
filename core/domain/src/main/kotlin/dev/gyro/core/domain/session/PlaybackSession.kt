package dev.gyro.core.domain.session

import android.net.Uri
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackSessionInfo
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.PlaybackTriggerSource
import dev.gyro.core.domain.model.PlaylistStep
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.engine.api.RenderBackendFailure
import dev.gyro.engine.api.controller.AudioController
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.api.controller.TuningController
import dev.gyro.engine.api.controller.VideoController
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Authoritative application-scoped playback session contract.
 *
 * Unifies single-stream [dev.gyro.engine.api.PlayerEngine] control, domain queue ownership
 * ([Playlist]), progress persistence, companion subtitle loading, hardware-decode auto-fallback,
 * and session-scoped sleep timing so foreground UI and background `MediaSessionService` act as
 * equal clients over the exact same session state machine.
 */
interface PlaybackSession {
    val state: StateFlow<PlaybackSnapshot>
    val diagnostics: StateFlow<PlaybackDiagnostics>

    /** 所选渲染后端创建失败时的事实（错误码 + 尝试的档位）；`null` 表示没有待处理提示。 */
    val renderBackendFailure: StateFlow<RenderBackendFailure?>

    /** 自动档回退为 gpu 时置真（仅提示，不代表失败）。 */
    val renderBackendFallback: StateFlow<Boolean>

    /** UI 处理完（切换到 gpu 或保留）后清空失败提示。 */
    fun dismissRenderBackendFailure()
    val isPlaying: StateFlow<Boolean>
    val playbackState: StateFlow<PlaybackState>
    val currentUri: StateFlow<Uri?>
    val timePosMs: StateFlow<Long>
    val bufferedPosMs: StateFlow<Long>
    val playlist: Playlist
    val queue: QueueController
    val skip: SessionSkipController
    val render: RenderController
    val video: VideoController
    val audio: AudioController
    val tuning: TuningController
    val sessionInfo: StateFlow<PlaybackSessionInfo>
    val failureReason: StateFlow<PlaybackFailureReason?>
    val events: SharedFlow<PlaybackSessionEvent>
    val sleepTimerSecondsRemaining: StateFlow<Long>
    val sleepTimerMode: StateFlow<SleepTimerMode>

    fun load(source: PlaybackSource): Job?
    fun warmUp() {}
    fun navigate(step: PlaylistStep, triggerSource: PlaybackTriggerSource? = null): Boolean
    fun handleAppBackground(isPip: Boolean): Job?
    fun handleAppForeground() {}
    fun requestOneShotBackgroundPlayback() {}
    fun handlePipDismissed()
    fun endSession(reason: SessionEndReason = SessionEndReason.USER_EXIT)
    fun setSleepTimer(minutes: Int)
    fun setSleepTimerEndOfEpisode()
    fun setPlaylistRepeatMode(mode: PlaylistRepeatMode)

    fun play()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekRelative(offsetMs: Long)
    fun seekToChapter(index: Int)
    fun setSpeed(speed: Float)
    fun setAbLoopA(seconds: Double): Boolean
    fun setAbLoopB(seconds: Double): Boolean
    fun clearAbLoop()

    fun setHwdec(mode: HwdecMode)

    fun selectTrack(type: TrackType, id: Int)
    fun selectSecondarySubtitle(id: Int)
    fun selectEdition(id: Int) {}
    suspend fun addExternalSubtitle(uri: Uri): Boolean
    suspend fun addExternalAudioTrack(uri: Uri): Boolean

    fun setShaders(paths: List<String>)
    fun toggleShader(path: String)
    fun clearShaders()
    suspend fun listCustomShaders(): List<File>
    suspend fun importCustomShaders(uris: List<Uri>): List<File>
    suspend fun deleteCustomShader(file: File): Boolean
    suspend fun shaderRequiresCopyBack(file: File): Boolean

    fun setResizeMode(mode: ResizeMode)
    fun setVideoRotation(degrees: Int)
    fun setVideoHFlip(enabled: Boolean)

    suspend fun queryMediaInfo(
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L,
    ): MediaInfo

    suspend fun captureScreenshot(
        includeSubtitles: Boolean = true,
    ): android.graphics.Bitmap? = null
}
