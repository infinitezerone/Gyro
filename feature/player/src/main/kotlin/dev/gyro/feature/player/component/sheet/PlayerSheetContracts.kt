package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Stable
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.GlslShaderState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceStatus
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.AudioPassthroughStatus
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.DanmakuUiState
import dev.gyro.feature.player.GalleryRangeMode
import java.io.File

@Stable
data class OnlineSubtitleUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<OnlineSubtitleItem> = emptyList(),
    val sourceStatuses: List<OnlineSubtitleSourceStatus> = emptyList(),
    val hasSearched: Boolean = false,
    val usedKeywordSearch: Boolean = true,
    val noEnabledSources: Boolean = false,
    val downloadingId: String? = null,
    val loadedId: String? = null,
    val errorMessage: String? = null,
    val downloadFailed: Boolean = false,
)

/**
 * Sheet 的只读显示状态快照 (PlayerSheetUiState)。
 * 由 PlayerScreen 每次进入 sheet 时构建，panels 统一以此读取，替代原先 ~60 个散落参数。
 */
@Stable
data class PlayerSheetUiState(
    val playlist: List<VideoMediaItem> = emptyList(),
    val currentPlaylistIndex: Int = -1,
    val playlistRepeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    val playlistProgress: Map<String, PlaybackProgress> = emptyMap(),
    val chapters: List<ChapterInfo> = emptyList(),
    val currentChapterIndex: Int = -1,
    val editions: List<EditionInfo> = emptyList(),
    val currentTimePosMs: Long = 0L,
    val durationMs: Long = 0L,
    val tracks: List<TrackInfo> = emptyList(),
    val secondarySubId: Int = 0,
    val statsOverlayEnabled: Boolean = false,
    val backgroundAudio: Boolean = false,
    val screenshotIncludeSubtitles: Boolean = true,
    val currentResizeMode: ResizeMode = ResizeMode.FIT,
    val currentSpeed: Float = 1.0f,
    val subDelaySec: Double = 0.0,
    val secondarySubDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    /** Per-band gains in dB, always [EQUALIZER_BANDS] entries (the engine normalizes to [EQUALIZER_BANDS]). */
    val eqGainsDb: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val subScale: Double = 1.0,
    val subPos: Long = 100L,
    val secondarySubPos: Long = 0L,
    val hwdec: String = "",
    val hwdecMode: HwdecMode = HwdecMode.SOFTWARE,
    val activeRenderBackend: RenderBackendMode = RenderBackendMode.GPU,
    val mpvVersion: String = "",
    val fps: Double = 0.0,
    val droppedFrames: Long = 0L,
    val decoderDroppedFrames: Long = 0L,
    val voDroppedFrames: Long = 0L,
    val avSyncSec: Double = 0.0,
    val displayFps: Double = 0.0,
    val estimatedDisplayFps: Double = 0.0,
    val containerFps: Double = 0.0,
    val videoBitrate: Long = 0L,
    val bitrateHistory: List<Long> = emptyList(),
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val mediaInfo: MediaInfo? = null,
    val shaderState: GlslShaderState = GlslShaderState(),
    val customShaders: List<File> = emptyList(),
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val softwareVolume: Double = 100.0,
    val nightMode: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val isHdr: Boolean = false,
    val hdrFormat: String = "",
    val audioPassthrough: Boolean = false,
    val passthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(),
    val sleepTimerSecondsRemaining: Long = 0L,
    val sleepTimerMode: SleepTimerMode = SleepTimerMode.Off,
    val subAssOverrideMode: SubAssOverrideMode = SubAssOverrideMode.RESPECT,
    val subCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subColor: String = SUBTITLE_COLOR_WHITE,
    val subBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val subtitleStylePresets: List<SubtitleStylePreset> = emptyList(),
    val subtitleFonts: List<dev.gyro.core.model.SubtitleFont> = emptyList(),
    val missingSubtitleFonts: List<String> = emptyList(),
    val subtitleFontFamily: String = "",
    val videoHFlip: Boolean = false,
    val isSubtitleFolderCovered: Boolean = true,
    val onlineSubtitleState: OnlineSubtitleUiState = OnlineSubtitleUiState(),
    val skipIntroSeconds: Int = 0,
    val skipOutroSeconds: Int = 0,
    val autoSkipIntroOutro: Boolean = false,
    /** 当前媒体的生效标定；null 表示还没标过，回落到章节/全局。 */
    val skipProfile: SkipProfile? = null,
    /** 能否保存标定：识别不到所在文件夹时只能当场手动跳过，不能落库。 */
    val skipCalibrationAvailable: Boolean = true,
    val isCasting: Boolean = false,
    val danmakuEnabled: Boolean = false,
    val danmakuConfig: DanmakuConfig = DanmakuConfig(),
    val danmakuDisplay: DanmakuDisplaySettings = DanmakuDisplaySettings(),
    val danmakuState: DanmakuUiState = DanmakuUiState(),
) {
    val audioTracks: List<TrackInfo> by lazy { tracks.filter { it.type == TrackType.AUDIO } }
    val subtitleTracks: List<TrackInfo> by lazy { tracks.filter { it.type == TrackType.SUBTITLE } }

    /**
     * 可展示的次字幕 id：必须有主字幕、不能与主字幕同轨、且轨道仍存在；
     * 任一条件不满足就降级为 0，避免 UI 显示一个不会渲染或会重复渲染的次字幕。
     */
    val effectiveSecondarySubId: Int
        get() {
            if (secondarySubId <= 0) return 0
            val primary = subtitleTracks.firstOrNull { it.isSelected } ?: return 0
            return secondarySubId.takeIf { id ->
                id != primary.id && subtitleTracks.any { it.id == id }
            } ?: 0
        }

    /** Kind of the selected primary subtitle track; TEXT_PLAIN when none is selected. */
    val selectedSubtitleKind: SubtitleTrackKind
        get() = subtitleTracks.firstOrNull { it.isSelected }?.subtitleKind ?: SubtitleTrackKind.TEXT_PLAIN
}

/**
 * Sheet 的全部回调 (PlayerSheetCallbacks)。
 * 与 [PlayerSheetUiState] 配对，由 PlayerScreen 构建，panels 统一以此回传意图。
 */
@Stable
class PlayerSheetCallbacks(
    val onSelectPlaylistItem: (Int) -> Unit = {},
    val onMovePlaylistItem: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    val onRemovePlaylistItem: (index: Int) -> Unit = {},
    val onSelectChapter: (Int) -> Unit = {},
    val onToggleCustomShaderFile: (File) -> Unit = {},
    val onClearShaders: () -> Unit = {},
    val onDeleteCustomShaderFile: (File) -> Unit = {},
    val onImportCustomShader: () -> Unit = {},
    val onSetDebandStrength: (DebandStrength) -> Unit = {},
    val onSetDeinterlace: (Boolean) -> Unit = {},
    val onSetBrightness: (Int) -> Unit = {},
    val onSetContrast: (Int) -> Unit = {},
    val onSetSaturation: (Int) -> Unit = {},
    val onResetColors: () -> Unit = {},
    val onSetSoftwareVolume: (Double) -> Unit = {},
    val onSetNightMode: (Boolean) -> Unit = {},
    val onSetEqualizerGains: (List<Double>) -> Unit = {},
    val onPreviewEqualizerGains: (List<Double>) -> Unit = onSetEqualizerGains,
    val onSetStereoDownmix: (Boolean) -> Unit = {},
    val onSetAudioNormalizeDownmix: (Boolean) -> Unit = {},
    val onSelectTrack: (type: TrackType, id: Int) -> Unit = { _, _ -> },
    val onSelectResizeMode: (ResizeMode) -> Unit = {},
    val onSelectSpeed: (Float) -> Unit = {},
    val onSetSubDelay: (Double) -> Unit = {},
    val onSetAudioDelay: (Double) -> Unit = {},
    val onSetSubScale: (Double) -> Unit = {},
    val onPreviewSubScale: (Double) -> Unit = onSetSubScale,
    val onSetSubPos: (Long) -> Unit = {},
    val onPreviewSubPos: (Long) -> Unit = onSetSubPos,
    val onSetHwdec: (HwdecMode) -> Unit = {},
    val onSelectEdition: (Int) -> Unit = {},
    val onToggleStatsOverlay: (Boolean) -> Unit = {},
    val onToggleBackgroundAudio: (Boolean) -> Unit = {},
    val onToggleScreenshotIncludeSubtitles: (Boolean) -> Unit = {},
    val onAddExternalSubtitle: () -> Unit = {},
    val onImportSubtitleFonts: () -> Unit = {},
    val onGrantSubtitleFolder: () -> Unit = {},
    val onToggleAudioPassthrough: (Boolean) -> Unit = {},
    val onOpenFullSettings: () -> Unit = {},
    val onOpenOnlineSubtitleSources: () -> Unit = {},
    val onEnterPip: () -> Unit = {},
    val onEnterBackgroundPlayback: () -> Unit = {},
    val onCast: () -> Unit = {},
    val onAddToCollection: () -> Unit = {},
    val onSelectSecondarySubtitle: (Int) -> Unit = {},
    val onSetSecondarySubDelay: (Double) -> Unit = {},
    val onPreviewSecondarySubPos: (Long) -> Unit = {},
    val onSetSecondarySubPos: (Long) -> Unit = {},
    val onSetSubAssOverride: (SubAssOverrideMode) -> Unit = {},
    val onSetSubCodepage: (String) -> Unit = {},
    val onSetSubtitleFontFamily: (String) -> Unit = {},
    val onSetSubColor: (String) -> Unit = {},
    val onSetSubBorderSize: (Double) -> Unit = {},
    val onPreviewSubBorderSize: (Double) -> Unit = onSetSubBorderSize,
    val onSetSubBackColor: (String) -> Unit = {},
    val onApplySubtitleStylePreset: (SubtitleStylePreset) -> Unit = {},
    val onSaveSubtitleStylePreset: (SubtitleStylePreset) -> Unit = {},
    val onDeleteSubtitleStylePreset: (String) -> Unit = {},
    val onSetSleepTimer: (Int) -> Unit = {},
    val onSetSleepTimerEndOfEpisode: () -> Unit = {},
    val onOpenCustomSleepTimer: () -> Unit = {},
    val onSetPlaylistRepeatMode: (PlaylistRepeatMode) -> Unit = {},
    /** 一级入口直接打开逐帧画廊，并预选对应区间类型。 */
    val onOpenGalleryMode: (GalleryRangeMode) -> Unit = {},
    val onToggleVideoHFlip: () -> Unit = {},
    val onAddExternalAudio: () -> Unit = {},
    val onOpenOnlineSubtitleSearch: () -> Unit = {},
    val onSearchOnlineSubtitles: (String) -> Unit = {},
    val onDownloadOnlineSubtitle: (OnlineSubtitleItem) -> Unit = {},
    val onSetSkipIntroSeconds: (Int) -> Unit = {},
    val onSetSkipOutroSeconds: (Int) -> Unit = {},
    val onSetAutoSkipIntroOutro: (Boolean) -> Unit = {},
    val onSetDanmakuEnabled: (Boolean) -> Unit = {},
    val onSetDanmakuConfig: (DanmakuConfig) -> Unit = {},
    val onUpdateDanmakuDisplay: ((DanmakuDisplaySettings) -> DanmakuDisplaySettings) -> Unit = {},
    val onSearchDanmaku: (String) -> Unit = {},
    val onSelectDanmakuCandidate: (DanmakuEpisodeCandidate) -> Unit = {},
    val onPickDanmakuXml: () -> Unit = {},
    val onSetDanmakuTimeOffset: (Long) -> Unit = {},
    val onAdjustDanmakuTimeOffset: (Long) -> Unit = {},
    val onResetDanmakuTimeOffset: () -> Unit = {},
    val onClearDanmakuBinding: () -> Unit = {},
)
