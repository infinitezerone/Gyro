package dev.gyro.engine.api

import android.graphics.Bitmap
import android.net.Uri
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.EmbeddedSubtitleTrack
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.api.controller.AudioController
import dev.gyro.engine.api.controller.GeometryController
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.api.controller.TrackController
import dev.gyro.engine.api.controller.TuningController
import dev.gyro.engine.api.controller.VideoController
import dev.gyro.engine.api.extension.ShaderExtension
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow

/**
 * Common playback engine facade interface following Now in Android (NiA) architecture guidelines.
 *
 * Defines the public contract for single-stream media playback engines (e.g. mpv, ExoPlayer),
 * decoupling domain and session orchestration layers from C++/native libraries.
 */
interface PlayerEngine {
    val state: StateFlow<PlaybackSnapshot>

    /**
     * Per-second telemetry (fps, dropped frames, vsync ratio, bitrates).
     *
     * Separate from [state] on purpose: it changes while nothing else does, so folding it into the
     * snapshot would invalidate every consumer of playback state on every counter tick.
     */
    val diagnostics: StateFlow<PlaybackDiagnostics>

    /**
     * Everything the engine observed that needs a policy decision upstream, as one channel.
     *
     * The engine never acts on a fact itself: it reports what happened and under which decoder, and
     * the session layer decides whether that means "reload with a cheaper decoder", "report it",
     * or nothing at all. State stays in [state]; this flow only carries occurrences, so a policy
     * never has to reconstruct an input from a mix of snapshot fields and callbacks.
     */
    val facts: Flow<PlaybackFact>
        get() = emptyFlow()

    val isPlaying: StateFlow<Boolean>
    val playbackState: StateFlow<PlaybackState>
    val currentUri: StateFlow<Uri?>
    val timePosMs: StateFlow<Long>
    val bufferedPosMs: StateFlow<Long>

    /**
     * Reads the latest playback position in milliseconds. When `time-pos` observation is paused
     * (e.g. controls hidden, no A-B loop, no AI subtitles), implementations may query the core once
     * on demand; call off the UI thread when freshness matters.
     */
    fun readCurrentPositionMs(): Long = timePosMs.value
    val render: RenderController

    /** Whether media loads may submit directly to native playback while no [android.view.Surface] is attached. */
    val isBackgroundPlaybackAllowed: Boolean

    fun setBackgroundPlaybackAllowed(allowed: Boolean)

    /**
     * Statelessly preloads native shared libraries (`libgyro_engine.so`, `libmpv.so`) into memory
     * without creating or initializing an mpv instance, avoiding configuration startup races.
     */
    fun preloadLibraries() {}

    /**
     * Optional pre-warming of the native core before any media load or surface attachment
     * (libmpv load + context creation, ~100ms+ once per process). Idempotent: calling it after
     * initialization — including mid-playback — is a no-op. Default: no-op.
     */
    fun warmUp() {}

    val audio: AudioController
    val video: VideoController
    val geometry: GeometryController
    val trackManager: TrackController
    val tuning: TuningController
    val shaders: ShaderExtension
    val audioPcmExtractor: AudioPcmExtractor?
        get() = null
    val audioPcmStreamFactory: AudioPcmStreamFactory?
        get() = null
    val onDeviceSpeechRuntime: OnDeviceSpeechRuntime?
        get() = null
    val onDeviceTranslationRuntime: OnDeviceTranslationRuntime?
        get() = null
    val activeHttpHeaderFields: String?
        get() = null

    /**
     * Decodes a single representative video frame from a local file into packed RGBA8888 bytes
     * prefixed by two little-endian `Int32` dimensions `(width, height)`, or `null` if unavailable.
     */
    fun extractVideoFrame(path: String, maxWidth: Int, maxHeight: Int): ByteArray? = null

    /**
     * Decodes a video frame near [timeMs] from a local file using a cached native FFmpeg demuxer
     * session for fast repeated filmstrip seeks. Returns packed RGBA8888 bytes or `null`.
     */
    fun extractVideoFrameAt(
        path: String,
        timeMs: Long,
        maxWidth: Int,
        maxHeight: Int,
    ): ByteArray? = null

    /** Releases any cached native FFmpeg frame-extractor session held for filmstrip scrubbing. */
    fun releaseVideoFrameExtractor() {}

    /**
     * Extracts the [subtitleOrdinal]-th text subtitle stream (0-based; -1 = first text stream)
     * from the container behind [uri] into a UTF-8 SRT file at [outSrtPath].
     * Returns the number of extracted cues, or a value <= 0 on failure.
     */
    fun extractSubtitleTrackToSrt(uri: Uri, subtitleOrdinal: Int, outSrtPath: String): Int = 0

    /**
     * Probes embedded text subtitle streams from the container behind [uri].
     */
    fun listTextSubtitleTracks(uri: Uri): List<EmbeddedSubtitleTrack> = emptyList()

    fun play()
    fun pause()

    /**
     * Applies updated user `mpv.conf` options and typed GUI [settings] either pre-init or at runtime.
     */
    fun configure(
        userOptions: Map<String, String> = emptyMap(),
        settings: UserSettings = UserSettings(),
    ) {}

    /**
     * Authoritative engine stop.
     * Pauses/stops active media playback, abandons audio focus, detaches the surface, discards
     * pending loads, resets subsystems, and clears [state] back to idle.
     */
    fun stop() {
        pause()
        abandonAudioFocus()
        render.detachSurface()
    }

    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekRelative(offsetMs: Long)
    fun frameStep(forward: Boolean) {}
    fun seekToChapter(index: Int)

    fun load(item: MediaItem)
    fun load(
        uri: Uri,
        startPositionMs: Long = 0L,
        displayTitle: String? = null,
        initialDurationMs: Long = 0L,
        initialWidth: Int = 0,
        initialHeight: Int = 0,
        httpHeaders: Map<String, String> = emptyMap()
    )

    fun setSpeed(speed: Float)

    fun setAbLoopA(seconds: Double)
    fun setAbLoopB(seconds: Double)
    fun clearAbLoop()
    fun setHwdec(mode: HwdecMode)

    suspend fun queryMediaInfo(
        fallbackTitle: String = "",
        fallbackUri: String = "",
        fallbackSize: Long = 0L
    ): MediaInfo

    suspend fun captureScreenshot(
        includeSubtitles: Boolean = true,
    ): Bitmap? = null

    fun abandonAudioFocus()
    fun release()

    fun getDiagnosticLogs(): String = ""
    fun clearDiagnosticLogs() {}
    fun setVerboseLogging(enabled: Boolean) {}
    fun getGpuRendererName(): String = ""
    fun refreshSubtitleFonts() {}
    fun observeAudioPassthroughStatus(enabled: Flow<Boolean>): Flow<AudioPassthroughStatus> =
        enabled.map { AudioPassthroughStatus(enabled = it) }

    val engineCoreInfo: StateFlow<EngineCoreInfo>
        get() = DEFAULT_ENGINE_CORE_INFO

        /**
     * The only reading port for current render backend facts.
     *
     * Describes only 'the outcome of this creation', not device capability, and never changes persisted settings.
     */
    val renderBackendState: StateFlow<RenderBackendState>
        get() = DEFAULT_RENDER_BACKEND_STATE

    private companion object {
        val DEFAULT_ENGINE_CORE_INFO = MutableStateFlow(EngineCoreInfo())
        val DEFAULT_RENDER_BACKEND_STATE = MutableStateFlow(RenderBackendState())
    }
}
