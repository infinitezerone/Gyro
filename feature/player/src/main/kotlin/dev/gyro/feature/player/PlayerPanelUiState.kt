package dev.gyro.feature.player

import androidx.compose.runtime.Immutable
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioChannelMode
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
import dev.gyro.core.model.RemoteUri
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
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.engine.model.AudioPassthroughStatus
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import java.io.File

/**
 * UI state of the settings overview panel. Contains only fields this panel reads; `statsOverlayEnabled` is Compose local state,
 * passed in from the panel parameters and not part of the ViewModel projection.
 */
@Immutable
data class PlayerSettingsHubUiState(
    val isCasting: Boolean = false,
    val currentSpeed: Float = 1.0f,
    val speedBaseline: Float = 1.0f,
    val playlistRepeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
    val sleepTimerMode: SleepTimerMode = SleepTimerMode.Off,
    val sleepTimerSecondsRemaining: Long = 0L,
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    val skipCalibrationAvailable: Boolean = false,
    val skipProfile: SkipProfile? = null,
    val durationMs: Long = 0L,
    val currentResizeMode: ResizeMode = ResizeMode.FIT,
    val editions: List<EditionInfo> = emptyList(),
    val shaderState: GlslShaderState = GlslShaderState(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val brightnessBaseline: Int = 0,
    val contrastBaseline: Int = 0,
    val saturationBaseline: Int = 0,
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
    val tracks: List<TrackInfo> = emptyList(),
    val softwareVolume: Double = 100.0,
    val softwareVolumeBaseline: Double = 100.0,
    val eqGainsDb: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val nightMode: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val dialogueBoost: Boolean = false,
    val headphoneCrossfeed: Boolean = false,
    val audioChannelMode: AudioChannelMode = AudioChannelMode.STEREO,
    val audioPassthrough: Boolean = false,
    val audioDelaySec: Double = 0.0,
    val audioDelayBaselineSec: Double = 0.0,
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
    val canDownloadCurrentVideo: Boolean = false,
) {
    val audioTracks: List<TrackInfo> get() = tracks.audioTracks()
    val subtitleTracks: List<TrackInfo> get() = tracks.subtitleTracks()
    val effectiveSecondarySubId: Int get() = effectiveSecondarySubtitleId(tracks, secondarySubId)
    val hasColorModifications: Boolean
        get() = brightness != brightnessBaseline ||
            contrast != contrastBaseline ||
            saturation != saturationBaseline
}

@Immutable
data class PlayerVideoSettingsPanelUiState(
    val currentResizeMode: ResizeMode = ResizeMode.FIT,
    val videoHFlip: Boolean = false,
    val ambientMode: Boolean = false,
    val editions: List<EditionInfo> = emptyList(),
    val hwdecMode: HwdecMode = HwdecMode.SOFTWARE,
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val brightnessBaseline: Int = 0,
    val contrastBaseline: Int = 0,
    val saturationBaseline: Int = 0,
    val shaderState: GlslShaderState = GlslShaderState(),
    val customShaders: List<File> = emptyList(),
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
) {
    val hasColorModifications: Boolean
        get() = brightness != brightnessBaseline ||
            contrast != contrastBaseline ||
            saturation != saturationBaseline
}

@Immutable
data class PlayerAudioSettingsPanelUiState(
    val tracks: List<TrackInfo> = emptyList(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val nightMode: Boolean = false,
    val eqGainsDb: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val audioDelaySec: Double = 0.0,
    val audioDelayBaselineSec: Double = 0.0,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val dialogueBoost: Boolean = false,
    val headphoneCrossfeed: Boolean = false,
    val audioChannelMode: AudioChannelMode = AudioChannelMode.STEREO,
    val audioPassthrough: Boolean = false,
    val passthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(),
    val softwareVolume: Double = 100.0,
    val softwareVolumeBaseline: Double = 100.0,
) {
    val audioTracks: List<TrackInfo> get() = tracks.audioTracks()
}

@Immutable
data class PlayerSubtitleSettingsPanelUiState(
    val tracks: List<TrackInfo> = emptyList(),
    val secondarySubId: Int = 0,
    val isLocalMedia: Boolean = true,
    val isSubtitleFolderCovered: Boolean = true,
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val missingSubtitleFonts: List<String> = emptyList(),
    val subDelaySec: Double = 0.0,
    val subDelayBaselineSec: Double = 0.0,
    val secondarySubDelaySec: Double = 0.0,
    val secondarySubDelayBaselineSec: Double = 0.0,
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
    val aiSubtitleState: AiSubtitleSessionState = AiSubtitleSessionState.Idle,
    val aiSubtitleEnabled: Boolean = false,
    val aiSubtitleConfigured: Boolean = false,
    val aiTextTranslationConfigured: Boolean = false,
    val aiTargetLanguage: String = "zh-CN",
    val aiTranslationUsesLocalModel: Boolean = false,
    val textTranslationState: TextSubtitleTranslationState = TextSubtitleTranslationState.Idle,
    val aiSubtitlesAvailable: Boolean = true,
    val aiSubtitleOverlayVisible: Boolean = true,
    val aiSubtitleShowBilingual: Boolean = true,
    val aiSubtitleTranslationEnabled: Boolean = false,
    val aiSubtitleAvoidNativeSubtitle: Boolean = true,
    val aiSubtitleFreeDrag: Boolean = false,
    val aiSubtitleHasAnchor: Boolean = false,
    val aiSubtitleFollowSubtitleStyle: Boolean = true,
    val aiSubtitleScale: Double = 1.0,
    val aiSubtitleColor: String = SUBTITLE_COLOR_WHITE,
    val aiSubtitleBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val aiSubtitleBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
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
    val aiSubtitlesAvailable: Boolean = false,
    val aiTextTranslationConfigured: Boolean = false,
    val aiTargetLanguage: String = "zh-CN",
    val textTranslationState: TextSubtitleTranslationState = TextSubtitleTranslationState.Idle,
)

@Immutable
data class PlayerQualitySettingsPanelUiState(
    val editions: List<EditionInfo> = emptyList(),
)

@Immutable
data class PlayerSpeedSettingsPanelUiState(
    val currentSpeed: Float = 1.0f,
    val speedBaseline: Float = 1.0f,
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
    currentSpeed = playback.snapshot.speed,
    speedBaseline = playback.snapshot.speedBaseline,
    playlistRepeatMode = playback.playlist.repeatMode,
    sleepTimerMode = sleepTimer.mode,
    sleepTimerSecondsRemaining = sleepTimer.secondsRemaining,
    abLoopASeconds = playback.snapshot.abLoopASeconds,
    abLoopBSeconds = playback.snapshot.abLoopBSeconds,
    skipCalibrationAvailable = isSkipCalibrationAvailable(
        playback.snapshot.currentUri,
        playback.playlist.items,
    ),
    skipProfile = playback.skipProfile,
    durationMs = playback.snapshot.durationMs,
    currentResizeMode = playback.snapshot.resizeMode,
    editions = playback.snapshot.editions,
    shaderState = playback.snapshot.shaderState,
    brightness = playback.snapshot.brightness,
    contrast = playback.snapshot.contrast,
    saturation = playback.snapshot.saturation,
    brightnessBaseline = playback.snapshot.brightnessBaseline,
    contrastBaseline = playback.snapshot.contrastBaseline,
    saturationBaseline = playback.snapshot.saturationBaseline,
    debandStrength = playback.snapshot.debandStrength,
    deinterlace = playback.snapshot.deinterlace,
    tracks = playback.snapshot.tracks,
    softwareVolume = playback.snapshot.softwareVolume,
    softwareVolumeBaseline = playback.snapshot.softwareVolumeBaseline,
    eqGainsDb = playback.snapshot.equalizerGains,
    nightMode = playback.snapshot.nightMode,
    stereoDownmix = playback.snapshot.stereoDownmix,
    audioNormalizeDownmix = playback.snapshot.audioNormalizeDownmix,
    dialogueBoost = playback.snapshot.dialogueBoost,
    headphoneCrossfeed = playback.snapshot.headphoneCrossfeed,
    audioChannelMode = playback.snapshot.audioChannelMode,
    audioPassthrough = playback.snapshot.audioPassthrough,
    audioDelaySec = playback.snapshot.audioDelaySec,
    audioDelayBaselineSec = playback.snapshot.audioDelayBaselineSec,
    secondarySubId = playback.snapshot.secondarySubId,
    subDelaySec = playback.snapshot.subtitleDelaySec,
    subScale = playback.snapshot.subtitleScale,
    subPos = playback.snapshot.subtitlePositionPercent,
    subAssOverrideMode = playback.snapshot.subAssOverrideMode,
    subColor = playback.snapshot.subtitleColor,
    subBorderSize = playback.snapshot.subtitleBorderSize,
    subBackColor = playback.snapshot.subtitleBackColor,
    subCodepage = playback.snapshot.subtitleCodepage,
    subtitleFontFamily = settings.subtitleFontFamily,
    danmakuEnabled = settings.danmakuEnabled,
    danmakuState = danmakuState,
    mediaInfo = mediaInfo,
    videoWidth = playback.snapshot.videoDimensions.width,
    videoHeight = playback.snapshot.videoDimensions.height,
    backgroundAudio = settings.backgroundAudio,
    screenshotIncludeSubtitles = settings.screenshotIncludeSubtitles,
    canDownloadCurrentVideo = isDownloadablePlaybackItem(
        playback.playlist.items.getOrNull(playback.playlist.currentIndex),
    ),
)

/** Direct HTTP(S) files, HLS `.m3u8` VOD streams, and playable remote-source files can be queued. */
internal fun isDownloadablePlaybackItem(item: VideoMediaItem?): Boolean {
    if (item == null) return false
    val uri = item.uriString
    if (StreamUrlParser.isDownloadableHttpUrl(uri)) return true
    val remotePath = RemoteUri.path(uri) ?: return false
    return VideoFileTypes.isPlayableVideo(remotePath.substringAfterLast('/'))
}

internal fun toPlayerVideoSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
    customShaders: List<File>,
    ambientMode: Boolean = false,
): PlayerVideoSettingsPanelUiState = PlayerVideoSettingsPanelUiState(
    currentResizeMode = playback.snapshot.resizeMode,
    videoHFlip = playback.snapshot.videoHFlip,
    ambientMode = ambientMode,
    editions = playback.snapshot.editions,
    hwdecMode = playback.snapshot.hwdecMode,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    brightness = playback.snapshot.brightness,
    contrast = playback.snapshot.contrast,
    saturation = playback.snapshot.saturation,
    brightnessBaseline = playback.snapshot.brightnessBaseline,
    contrastBaseline = playback.snapshot.contrastBaseline,
    saturationBaseline = playback.snapshot.saturationBaseline,
    shaderState = playback.snapshot.shaderState,
    customShaders = customShaders,
    debandStrength = playback.snapshot.debandStrength,
    deinterlace = playback.snapshot.deinterlace,
)

internal fun toPlayerAudioSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
): PlayerAudioSettingsPanelUiState = PlayerAudioSettingsPanelUiState(
    tracks = playback.snapshot.tracks,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    nightMode = playback.snapshot.nightMode,
    eqGainsDb = playback.snapshot.equalizerGains,
    audioDelaySec = playback.snapshot.audioDelaySec,
    audioDelayBaselineSec = playback.snapshot.audioDelayBaselineSec,
    stereoDownmix = playback.snapshot.stereoDownmix,
    audioNormalizeDownmix = playback.snapshot.audioNormalizeDownmix,
    dialogueBoost = playback.snapshot.dialogueBoost,
    headphoneCrossfeed = playback.snapshot.headphoneCrossfeed,
    audioChannelMode = playback.snapshot.audioChannelMode,
    audioPassthrough = playback.snapshot.audioPassthrough,
    passthroughStatus = playback.snapshot.passthroughStatus,
    softwareVolume = playback.snapshot.softwareVolume,
    softwareVolumeBaseline = playback.snapshot.softwareVolumeBaseline,
)

internal fun toPlayerSubtitleSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
    settings: UserSettings,
    subtitleFolderCoverage: SubtitleFolderCoverage,
    subtitleFonts: List<SubtitleFont>,
    aiSubtitleState: AiSubtitleSessionState = AiSubtitleSessionState.Idle,
    textTranslationState: TextSubtitleTranslationState = TextSubtitleTranslationState.Idle,
    aiSubtitlesAvailable: Boolean = true,
    aiSubtitleConfigured: Boolean? = null,
    aiTextTranslationConfigured: Boolean? = null,
    aiTranslationUsesLocalModel: Boolean? = null,
): PlayerSubtitleSettingsPanelUiState = PlayerSubtitleSettingsPanelUiState(
    tracks = playback.snapshot.tracks,
    secondarySubId = playback.snapshot.secondarySubId,
    isLocalMedia = playback.snapshot.currentUri?.scheme?.lowercase() in setOf(null, "file", "content"),
    isSubtitleFolderCovered = subtitleFolderCoverage.isCovered,
    mpvConfOverriddenKeys = playback.mpvConfOverriddenKeys,
    missingSubtitleFonts = playback.snapshot.missingSubtitleFonts,
    subDelaySec = playback.snapshot.subtitleDelaySec,
    subDelayBaselineSec = playback.snapshot.subtitleDelayBaselineSec,
    secondarySubDelaySec = playback.snapshot.secondarySubDelaySec,
    secondarySubDelayBaselineSec = playback.snapshot.secondarySubDelayBaselineSec,
    subScale = playback.snapshot.subtitleScale,
    subPos = playback.snapshot.subtitlePositionPercent,
    secondarySubPos = playback.snapshot.secondarySubPositionPercent,
    subAssOverrideMode = playback.snapshot.subAssOverrideMode,
    subCodepage = playback.snapshot.subtitleCodepage,
    subColor = playback.snapshot.subtitleColor,
    subBorderSize = playback.snapshot.subtitleBorderSize,
    subBackColor = playback.snapshot.subtitleBackColor,
    subtitleFontFamily = settings.subtitleFontFamily,
    subtitleStylePresets = settings.subtitleStylePresets,
    subtitleFonts = subtitleFonts,
    aiSubtitleState = aiSubtitleState,
    aiSubtitleEnabled = aiSubtitlesAvailable && settings.aiSubtitle.enabled,
    aiSubtitleConfigured = aiSubtitleConfigured
        ?: (settings.aiSubtitle.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL ||
            (settings.aiSubtitle.asrApiKey.isNotBlank() && settings.aiSubtitle.asrBaseUrl.isNotBlank())),
    aiTextTranslationConfigured = aiTextTranslationConfigured
        ?: (settings.aiSubtitle.targetLanguage.isNotBlank() &&
            (settings.aiSubtitle.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL ||
                (settings.aiSubtitle.effectiveTranslationApiKey.isNotBlank() &&
                    settings.aiSubtitle.effectiveTranslationBaseUrl.isNotBlank()))),
    aiTargetLanguage = settings.aiSubtitle.targetLanguage.ifBlank { "zh-CN" },
    aiTranslationUsesLocalModel = aiTranslationUsesLocalModel
        ?: (settings.aiSubtitle.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL),
    textTranslationState = textTranslationState,
    aiSubtitlesAvailable = aiSubtitlesAvailable,
    aiSubtitleOverlayVisible = settings.aiSubtitle.overlay.visible,
    aiSubtitleShowBilingual = settings.aiSubtitle.showBilingual,
    aiSubtitleTranslationEnabled = settings.aiSubtitle.effectiveTranslationTarget() != null,
    aiSubtitleAvoidNativeSubtitle = settings.aiSubtitle.overlay.avoidNativeSubtitle,
    aiSubtitleFreeDrag = settings.aiSubtitle.overlay.freeDrag,
    aiSubtitleHasAnchor = settings.aiSubtitle.overlay.anchorFraction != null,
    aiSubtitleFollowSubtitleStyle = settings.aiSubtitle.overlay.followSubtitleStyle,
    aiSubtitleScale = settings.aiSubtitle.overlay.scale,
    aiSubtitleColor = settings.aiSubtitle.overlay.textColor,
    aiSubtitleBackColor = settings.aiSubtitle.overlay.backColor,
    aiSubtitleBorderSize = settings.aiSubtitle.overlay.borderSize,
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
    mediaTitle = mediaInfo?.title ?: playback.snapshot.mediaTitle,
)

internal fun toPlayerOnlineSubtitlePanelUiState(
    playback: PlayerPlaybackUiState,
    mediaInfo: MediaInfo?,
    onlineSubtitleState: OnlineSubtitleUiState,
    settings: UserSettings = UserSettings(),
    textTranslationState: TextSubtitleTranslationState = TextSubtitleTranslationState.Idle,
    aiSubtitlesAvailable: Boolean = false,
    aiTextTranslationConfigured: Boolean? = null,
): PlayerOnlineSubtitlePanelUiState = PlayerOnlineSubtitlePanelUiState(
    onlineSubtitleState = onlineSubtitleState,
    mediaTitle = mediaInfo?.title?.takeIf { it.isNotBlank() } ?: playback.snapshot.mediaTitle,
    aiSubtitlesAvailable = aiSubtitlesAvailable,
    aiTextTranslationConfigured = aiTextTranslationConfigured
        ?: (settings.aiSubtitle.targetLanguage.isNotBlank() &&
            (settings.aiSubtitle.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL ||
                (settings.aiSubtitle.effectiveTranslationApiKey.isNotBlank() &&
                    settings.aiSubtitle.effectiveTranslationBaseUrl.isNotBlank()))),
    aiTargetLanguage = settings.aiSubtitle.targetLanguage.ifBlank { "zh-CN" },
    textTranslationState = textTranslationState,
)

internal fun toPlayerQualitySettingsPanelUiState(
    playback: PlayerPlaybackUiState,
): PlayerQualitySettingsPanelUiState = PlayerQualitySettingsPanelUiState(
    editions = playback.snapshot.editions,
)

internal fun toPlayerSpeedSettingsPanelUiState(
    playback: PlayerPlaybackUiState,
): PlayerSpeedSettingsPanelUiState = PlayerSpeedSettingsPanelUiState(
    currentSpeed = playback.snapshot.speed,
    speedBaseline = playback.snapshot.speedBaseline,
)

internal fun toPlayerMediaInfoStatsPanelUiState(
    playback: PlayerPlaybackUiState,
    mediaInfo: MediaInfo?,
    mpvVersion: String,
): PlayerMediaInfoStatsPanelUiState = PlayerMediaInfoStatsPanelUiState(
    mediaInfo = mediaInfo ?: MediaInfo(
        title = playback.snapshot.mediaTitle,
        pathOrUri = playback.snapshot.currentUri?.toString() ?: "",
        durationMs = playback.snapshot.durationMs,
        hwdecCurrent = playback.snapshot.hwdecCurrent,
    ),
    videoWidth = playback.snapshot.videoDimensions.width,
    videoHeight = playback.snapshot.videoDimensions.height,
    isHdr = playback.snapshot.isHdr,
    hdrFormat = playback.snapshot.hdrFormat,
    hwdec = playback.snapshot.hwdecCurrent,
    activeRenderBackend = playback.snapshot.activeRenderBackend,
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
    durationMs = playback.snapshot.durationMs,
)

internal fun toPlayerChaptersPanelUiState(
    playback: PlayerPlaybackUiState,
    timeline: PlayerTimelineUiState,
): PlayerChaptersPanelUiState = PlayerChaptersPanelUiState(
    chapters = playback.snapshot.chapters,
    currentChapterIndex = playback.snapshot.currentChapter,
    currentTimePosMs = timeline.timePosMs,
)
