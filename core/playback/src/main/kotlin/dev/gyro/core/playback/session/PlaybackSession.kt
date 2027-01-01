package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.playback.cast.CastController
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.model.PlaybackSessionInfo
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.PlaybackTriggerSource
import dev.gyro.core.playback.model.PlaylistStep
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.engine.model.RenderBackendState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

private val DefaultNotRetryingFlow: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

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

    /** Complete snapshot of current render backend facts (the only read port): failure, fallback and actual backend all arrive in one emission. */
    val renderBackendState: StateFlow<RenderBackendState>

    val isPlaying: StateFlow<Boolean>
    val playbackState: StateFlow<PlaybackState>
    val currentUri: StateFlow<Uri?>

    /**
     * Actual local or remote media URI currently being decoded (for example `file://...` when an
     * online/remote [currentUri] resolves to a completed offline download). Falls back to
     * [currentUri] when no redirect occurred.
     */
    val resolvedMediaUri: StateFlow<Uri?> get() = currentUri
    val timePosMs: StateFlow<Long>
    val bufferedPosMs: StateFlow<Long>

    /** Reads the live position on demand when `time-pos` observation is paused (call off UI thread). */
    fun readCurrentPositionMs(): Long = timePosMs.value
    val playlist: Playlist
    val queue: QueueController
    val skip: SessionSkipController
    val cast: CastController get() = CastController.NoOp
    val render: RenderController
    val video: VideoController
    val audio: AudioController
    val tuning: TuningController
    val sessionInfo: StateFlow<PlaybackSessionInfo>
    val failureReason: StateFlow<PlaybackFailureReason?>
    /** True while an automatic playback retry is waiting or handing off to a reload. */
    val isRetrying: StateFlow<Boolean> get() = DefaultNotRetryingFlow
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
    fun frameStep(forward: Boolean) {}
    fun seekToChapter(index: Int)
    fun setSpeed(speed: Float)
    fun setAbLoopA(seconds: Double): Boolean
    fun setAbLoopB(seconds: Double): Boolean
    fun clearAbLoop()

    fun setHwdec(mode: HwdecMode)

    fun selectTrack(type: TrackType, id: Int)
    fun selectSecondarySubtitle(id: Int)
    fun extractSubtitleTrackToSrt(uri: Uri, subtitleOrdinal: Int, outSrtPath: String): Int = 0
    fun selectEdition(id: Int) {}
    val activeHttpHeaderFields: String? get() = null
    fun clearMissingSubtitleFonts() {}
    fun refreshSubtitleFonts() {}
    suspend fun addExternalSubtitle(uri: Uri, displayTitle: String? = null): Boolean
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
