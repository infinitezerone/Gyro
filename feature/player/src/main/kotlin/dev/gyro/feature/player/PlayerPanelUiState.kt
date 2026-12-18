package dev.gyro.feature.player

import androidx.compose.runtime.Immutable
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.GlslShaderState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.AudioPassthroughStatus
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import java.io.File

/**
 * 设置总览面板的 UI 状态。只包含该面板读取的字段；`statsOverlayEnabled` 属于 Compose 本地状态，
 * 由面板参数传入，不进入 ViewModel 投影。
 */
@Immutable
data class PlayerSettingsHubUiState(
    val isCasting: Boolean = false,
    val currentSpeed: Float = 1.0f,
    val playlistRepeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
    val sleepTimerMode: SleepTimerMode = SleepTimerMode.Off,
    val sleepTimerSecondsRemaining: Long = 0L,
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    val skipCalibrationAvailable: Boolean = false,
    val skipProfile: SkipProfile? = null,
    val durationMs: Long = 0L,
    val currentResizeMode: ResizeMode = ResizeMode.FIT,
    val shaderState: GlslShaderState = GlslShaderState(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
    val tracks: List<TrackInfo> = emptyList(),
    val softwareVolume: Double = 100.0,
    val eqGainsDb: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val nightMode: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val audioPassthrough: Boolean = false,
    val audioDelaySec: Double = 0.0,
    val secondarySubId: Int = 0,
    val subDelaySec: Double = 0.0,
    val subScale: Double = 1.0,
    val subPos: Long = 100L,
    val subAssOverrideMode: SubAssOverrideMode = SubAssOverrideMode.RESPECT,
    val subColor: String = SUBTITLE_COLOR_WHITE,
    val subBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val subCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subtitleFontFamily: String = "",
    val danmakuEnabled: Boolean = false,
    val danmakuState: DanmakuUiState = DanmakuUiState(),
    val mediaInfo: MediaInfo? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val backgroundAudio: Boolean = false,
    val screenshotIncludeSubtitles: Boolean = true,
) {
    val audioTracks: List<TrackInfo> get() = tracks.audioTracks()
    val subtitleTracks: List<TrackInfo> get() = tracks.subtitleTracks()
    val effectiveSecondarySubId: Int get() = effectiveSecondarySubtitleId(tracks, secondarySubId)
}

@Immutable
data class PlayerVideoSettingsPanelUiState(
    val currentResizeMode: ResizeMode = ResizeMode.FIT,
    val videoHFlip: Boolean = false,
    val editions: List<EditionInfo> = emptyList(),
    val hwdecMode: HwdecMode = HwdecMode.SOFTWARE,
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val shaderState: GlslShaderState = GlslShaderState(),
    val customShaders: List<File> = emptyList(),
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
)

@Immutable
data class PlayerAudioSettingsPanelUiState(
    val tracks: List<TrackInfo> = emptyList(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val nightMode: Boolean = false,
    val eqGainsDb: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val audioDelaySec: Double = 0.0,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val audioPassthrough: Boolean = false,
    val passthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(),
    val softwareVolume: Double = 100.0,
) {
    val audioTracks: List<TrackInfo> get() = tracks.audioTracks()
}

@Immutable
data class PlayerSubtitleSettingsPanelUiState(
    val tracks: List<TrackInfo> = emptyList(),
    val secondarySubId: Int = 0,
    val isSubtitleFolderCovered: Boolean = true,
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val missingSubtitleFonts: List<String> = emptyList(),
    val subDelaySec: Double = 0.0,
    val secondarySubDelaySec: Double = 0.0,
    val subScale: Double = 1.0,
    val subPos: Long = 100L,
    val secondarySubPos: Long = 0L,
    val subAssOverrideMode: SubAssOverrideMode = SubAssOverrideMode.RESPECT,
    val subCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subColor: String = SUBTITLE_COLOR_WHITE,
    val subBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val subtitleFontFamily: String = "",
    val subtitleStylePresets: List<SubtitleStylePreset> = emptyList(),
    val subtitleFonts: List<SubtitleFont> = emptyList(),
) {
    val subtitleTracks: List<TrackInfo> get() = tracks.subtitleTracks()
    val effectiveSecondarySubId: Int get() = effectiveSecondarySubtitleId(tracks, secondarySubId)
    val selectedSubtitleKind: SubtitleTrackKind get() = selectedSubtitleKindOf(tracks)
}

@Immutable
data class PlayerDanmakuPanelUiState(
    val danmakuEnabled: Boolean = false,
    val danmakuConfig: DanmakuConfig = DanmakuConfig(),
    val danmakuDisplay: DanmakuDisplaySettings = DanmakuDisplaySettings(),
    val danmakuState: DanmakuUiState = DanmakuUiState(),
    val mediaTitle: String = "",
)

@Immutable
data class PlayerOnlineSubtitlePanelUiState(
    val onlineSubtitleState: OnlineSubtitleUiState = OnlineSubtitleUiState(),
    val mediaTitle: String = "",
)

@Immutable
data class PlayerSpeedSettingsPanelUiState(
    val currentSpeed: Float = 1.0f,
)

@Immutable
data class PlayerMediaInfoStatsPanelUiState(
    val mediaInfo: MediaInfo? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isHdr: Boolean = false,
    val hdrFormat: String = "",
    val hwdec: String = "",
    val activeRenderBackend: RenderBackendMode = RenderBackendMode.GPU,
    val mpvVersion: String = "",
)

@Immutable
data class PlayerPlaylistPanelUiState(
    val playlist: List<VideoMediaItem> = emptyList(),
    val currentPlaylistIndex: Int = -1,
    val playlistProgress: Map<String, PlaybackProgress> = emptyMap(),
    val currentTimePosMs: Long = 0L,
    val durationMs: Long = 0L,
)

@Immutable
data class PlayerChaptersPanelUiState(
    val chapters: List<ChapterInfo> = emptyList(),
    val currentChapterIndex: Int = -1,
    val currentTimePosMs: Long = 0L,
)

internal fun List<TrackInfo>.audioTracks(): List<TrackInfo> =
    filter { it.type == TrackType.AUDIO }

internal fun List<TrackInfo>.subtitleTracks(): List<TrackInfo> =
    filter { it.type == TrackType.SUBTITLE }

internal fun effectiveSecondarySubtitleId(tracks: List<TrackInfo>, secondarySubId: Int): Int {
    if (secondarySubId <= 0) return 0
    val primary = tracks.subtitleTracks().firstOrNull { it.isSelected } ?: return 0
    return secondarySubId.takeIf { id ->
        id != primary.id && tracks.subtitleTracks().any { it.id == id }
    } ?: 0
}

internal fun selectedSubtitleKindOf(tracks: List<TrackInfo>): SubtitleTrackKind =
    tracks.subtitleTracks().firstOrNull { it.isSelected }?.subtitleKind ?: SubtitleTrackKind.TEXT_PLAIN

internal fun toPlayerSettingsHubUiState(
    playback: PlayerPlaybackUiState,
    settings: UserSettings,
    mediaInfo: MediaInfo?,
    danmakuState: DanmakuUiState,
    sleepTimer: PlayerSleepTimerUiState,
): PlayerSettingsHubUiState = PlayerSettingsHubUiState(
    isCasting = playback.castSessionState !is CastSessionState.Disconnected,
    currentSpeed = playback.speed,
    playlistRepeatMode = playback.playlist.repeatMode,
    sleepTimerMode = sleepTimer.mode,
    sleepTimerSecondsRemaining = sleepTimer.secondsRemaining,
    abLoopASeconds = playback.abLoopASeconds,
    abLoopBSeconds = playback.abLoopBSeconds,
    skipCalibrationAvailable = isSkipCalibrationAvailable(
        playback.currentUri,
        playback.playlist.items,
    ),
    skipProfile = playback.skipProfile,
    durationMs = playback.durationMs,
    currentResizeMode = playback.resizeMode,
    shaderState = playback.shaderState,
    brightness = playback.brightness,
    contrast = playback.contrast,
    saturation = playback.saturation,
    debandStrength = playback.debandStrength,
    deinterlace = playback.deinterlace,
    tracks = playback.tracks,
    softwareVolume = playback.softwareVolume,
    eqGainsDb = playback.equalizerGains,
    nightMode = playback.nightMode,
    stereoDownmix = playback.stereoDownmix,
    audioNormalizeDownmix = playback.audioNormalizeDownmix,
    audioPassthrough = playback.audioPassthrough,
    audioDelaySec = playback.audioDelaySec,
    secondarySubId = playback.secondarySubId,
    subDelaySec = playback.subtitleDelaySec,
    subScale = playback.subtitleScale,
    subPos = playback.subtitlePositionPercent,
    subAssOverrideMode = playback.subAssOverrideMode,
    subColor = playback.subtitleColor,
    subBorderSize = playback.subtitleBorderSize,
    subBackColor = playback.subtitleBackColor,
    subCodepage = playback.subtitleCodepage,
    subtitleFontFamily = settings.subtitleFontFamily,
    danmakuEnabled = settings.danmakuEnabled,
    danmakuState = danmakuState,
    mediaInfo = mediaInfo,
    videoWidth = playback.videoDimensions.width,
    videoHeight = playback.videoDimensions.height,
    backgroundAudio = settings.backgroundAudio,
    screenshotIncludeSubtitles = settings.screenshotIncludeSubtitles,
)

internal fun toPlayerVideoSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
    customShaders: List<File>,
): PlayerVideoSettingsPanelUiState = PlayerVideoSettingsPanelUiState(
    currentResizeMode = playback.resizeMode,
    videoHFlip = playback.videoHFlip,
    editions = playback.editions,
    hwdecMode = playback.hwdecMode,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    brightness = playback.brightness,
    contrast = playback.contrast,
    saturation = playback.saturation,
    shaderState = playback.shaderState,
    customShaders = customShaders,
    debandStrength = playback.debandStrength,
    deinterlace = playback.deinterlace,
)

internal fun toPlayerAudioSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
): PlayerAudioSettingsPanelUiState = PlayerAudioSettingsPanelUiState(
    tracks = playback.tracks,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    nightMode = playback.nightMode,
    eqGainsDb = playback.equalizerGains,
    audioDelaySec = playback.audioDelaySec,
    stereoDownmix = playback.stereoDownmix,
    audioNormalizeDownmix = playback.audioNormalizeDownmix,
    audioPassthrough = playback.audioPassthrough,
    passthroughStatus = playback.passthroughStatus,
    softwareVolume = playback.softwareVolume,
)

internal fun toPlayerSubtitleSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
    settings: UserSettings,
    subtitleFolderCoverage: SubtitleFolderCoverage,
    subtitleFonts: List<SubtitleFont>,
): PlayerSubtitleSettingsPanelUiState = PlayerSubtitleSettingsPanelUiState(
    tracks = playback.tracks,
    secondarySubId = playback.secondarySubId,
    isSubtitleFolderCovered = subtitleFolderCoverage.isCovered,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    missingSubtitleFonts = playback.missingSubtitleFonts,
    subDelaySec = playback.subtitleDelaySec,
    secondarySubDelaySec = playback.secondarySubDelaySec,
    subScale = playback.subtitleScale,
    subPos = playback.subtitlePositionPercent,
    secondarySubPos = playback.secondarySubPositionPercent,
    subAssOverrideMode = playback.subAssOverrideMode,
    subCodepage = playback.subtitleCodepage,
    subColor = playback.subtitleColor,
    subBorderSize = playback.subtitleBorderSize,
    subBackColor = playback.subtitleBackColor,
    subtitleFontFamily = settings.subtitleFontFamily,
    subtitleStylePresets = settings.subtitleStylePresets,
    subtitleFonts = subtitleFonts,
)

internal fun toPlayerDanmakuPanelUiState(
    playback: PlayerPlaybackUiState,
    settings: UserSettings,
    danmakuState: DanmakuUiState,
    mediaInfo: MediaInfo?,
): PlayerDanmakuPanelUiState = PlayerDanmakuPanelUiState(
    danmakuEnabled = settings.danmakuEnabled,
    danmakuConfig = settings.danmakuConfig,
    danmakuDisplay = settings.danmakuDisplay,
    danmakuState = danmakuState,
    mediaTitle = mediaInfo?.title ?: playback.mediaTitle,
)

internal fun toPlayerOnlineSubtitlePanelUiState(
    playback: PlayerPlaybackUiState,
    mediaInfo: MediaInfo?,
    onlineSubtitleState: OnlineSubtitleUiState,
): PlayerOnlineSubtitlePanelUiState = PlayerOnlineSubtitlePanelUiState(
    onlineSubtitleState = onlineSubtitleState,
    mediaTitle = mediaInfo?.title ?: playback.mediaTitle,
)

internal fun toPlayerSpeedSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
): PlayerSpeedSettingsPanelUiState = PlayerSpeedSettingsPanelUiState(
    currentSpeed = playback.speed,
)

internal fun toPlayerMediaInfoStatsPanelUiState(
    playback: PlayerPlaybackUiState,
    mediaInfo: MediaInfo?,
    mpvVersion: String,
): PlayerMediaInfoStatsPanelUiState = PlayerMediaInfoStatsPanelUiState(
    mediaInfo = mediaInfo ?: MediaInfo(
        title = playback.mediaTitle,
        pathOrUri = playback.currentUri?.toString() ?: "",
        durationMs = playback.durationMs,
        hwdecCurrent = playback.hwdecCurrent,
    ),
    videoWidth = playback.videoDimensions.width,
    videoHeight = playback.videoDimensions.height,
    isHdr = playback.isHdr,
    hdrFormat = playback.hdrFormat,
    hwdec = playback.hwdecCurrent,
    activeRenderBackend = playback.activeRenderBackend,
    mpvVersion = mpvVersion,
)

internal fun toPlayerPlaylistPanelUiState(
    playback: PlayerPlaybackUiState,
    playlistProgress: Map<String, PlaybackProgress>,
    timeline: PlayerTimelineUiState,
): PlayerPlaylistPanelUiState = PlayerPlaylistPanelUiState(
    playlist = playback.playlist.items,
    currentPlaylistIndex = playback.playlist.currentIndex,
    playlistProgress = playlistProgress,
    currentTimePosMs = timeline.timePosMs,
    durationMs = playback.durationMs,
)

internal fun toPlayerChaptersPanelUiState(
    playback: PlayerPlaybackUiState,
    timeline: PlayerTimelineUiState,
): PlayerChaptersPanelUiState = PlayerChaptersPanelUiState(
    chapters = playback.chapters,
    currentChapterIndex = playback.currentChapter,
    currentTimePosMs = timeline.timePosMs,
)