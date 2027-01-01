package dev.gyro.engine.model

import android.net.Uri
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.GlslShaderState
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.ToneMappingAlgorithm

/**
 * One consistent view of every slow-moving playback fact the UI renders.
 */
data class PlaybackSnapshot(
    // Playback identity & lifecycle
    val playbackState: PlaybackState = PlaybackState.IDLE,
    val isPlaying: Boolean = false,
    val currentUri: Uri? = null,
    val mediaTitle: String = "",
    val durationMs: Long = 0L,

    // Decode / configuration. Per-second telemetry lives in PlaybackDiagnostics, not here.
    /** Decoder mpv reports as active for the current file; blank until it has decoded. */
    val hwdecCurrent: String = "",
    /** Decoder mode requested last; takes effect on the next decode, so it is not [hwdecCurrent]. */
    val hwdecRequested: String = "",
    val hdrOutputMode: HdrOutputMode = HdrOutputMode.AUTO,
    val toneMappingAlgorithm: ToneMappingAlgorithm = ToneMappingAlgorithm.AUTO,
    val highQualityRendering: Boolean = false,
    val interpolation: Boolean = false,
    val audioPassthrough: Boolean = false,
    val passthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(),
    val speed: Float = 1.0f,
    /** Effective baseline speed (from `mpv.conf`, defaulting to `1.0f`) restored on session reset. */
    val speedBaseline: Float = 1.0f,

    // Video geometry
    val videoDimensions: VideoDimensions = VideoDimensions(0, 0),
    val videoAspect: Float = 0f,
    val videoFrameRate: Float = 0f,
    val geometryReady: Boolean = false,
    val firstFrameRendered: Boolean = false,
    val resizeMode: ResizeMode = ResizeMode.FIT,
    val isHdr: Boolean = false,
    val hdrFormat: String = "",
    val videoRotation: Int = 0,
    val videoHFlip: Boolean = false,

    // Tracks, chapters, editions & shaders
    val tracks: List<TrackInfo> = emptyList(),
    val chapters: List<ChapterInfo> = emptyList(),
    val editions: List<EditionInfo> = emptyList(),
    val missingSubtitleFonts: List<String> = emptyList(),
    val currentChapter: Int = -1,
    val shaderState: GlslShaderState = GlslShaderState(),
    val activeRenderBackend: RenderBackendMode = RenderBackendMode.GPU,

    // Secondary subtitle track id (dual subtitles on screen; 0 = off)
    val secondarySubId: Int = 0,

    // A-B loop (seconds; -1.0 = unset)
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,

    // Picture & audio effects
    val deband: Boolean = false,
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    /** Effective baseline values (from `mpv.conf`, defaulting to `0`) restored on session reset. */
    val brightnessBaseline: Int = 0,
    val contrastBaseline: Int = 0,
    val saturationBaseline: Int = 0,
    val nightMode: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val dialogueBoost: Boolean = false,
    val headphoneCrossfeed: Boolean = false,
    val audioChannelMode: AudioChannelMode = AudioChannelMode.STEREO,

    // A/V sync calibration
    val subtitleDelaySec: Double = 0.0,
    val secondarySubDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    /** Effective baseline delays (from `mpv.conf`, defaulting to `0.0`) restored on file/session reset. */
    val subtitleDelayBaselineSec: Double = 0.0,
    val secondarySubDelayBaselineSec: Double = 0.0,
    val audioDelayBaselineSec: Double = 0.0,
    val subtitleScale: Double = 1.0,
    val subtitlePositionPercent: Long = 100L,
    val secondarySubPositionPercent: Long = 0L,
    val subAssOverrideMode: SubAssOverrideMode = SubAssOverrideMode.RESPECT,
    val subtitleCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subtitleColor: String = SUBTITLE_COLOR_WHITE,
    val subtitleBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subtitleBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,

    // Fields owned by controllers that were not part of the original UI snapshot
    val softwareVolume: Double = 100.0,
    /** Effective baseline software volume (from `mpv.conf` clamped to `0.0..200.0`, defaulting to `100.0`). */
    val softwareVolumeBaseline: Double = 100.0,
    val equalizerGains: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val displayRefreshRate: Float = 0f,

    // Our own orchestration state, not a mirror of mpv. [error] is classified by the engine so no
    // consumer has to infer a cause from message text.
    val session: SessionPhase = SessionPhase.Idle,
    val error: PlaybackError? = null
) {
    /** Strongly typed decoder mode derived from [hwdecCurrent], defaulting to [HwdecMode.SOFTWARE]. */
    val hwdecMode: HwdecMode
        get() = HwdecMode.fromRuntimeValue(hwdecCurrent) ?: HwdecMode.SOFTWARE

    val hasColorModifications: Boolean
        get() = brightness != brightnessBaseline ||
            contrast != contrastBaseline ||
            saturation != saturationBaseline
}
