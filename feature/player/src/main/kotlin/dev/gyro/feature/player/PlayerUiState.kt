package dev.gyro.feature.player

import android.net.Uri
import androidx.compose.runtime.Immutable
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.CastDevice
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.GlslShaderState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipScopeKeys
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.AudioPassthroughStatus
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.RenderBackendState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.VideoDimensions

/**
 * 播放列表的 UI 投影。
 *
 * [hasNext] 与 `Playlist.hasNext` 同义：由当前索引与列表长度推导，不在 UI 侧再摸 `Playlist`。
 */
@Immutable
data class PlayerPlaylistUiState(
    val items: List<VideoMediaItem> = emptyList(),
    val currentIndex: Int = -1,
    val repeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
) {
    val hasNext: Boolean
        get() = currentIndex >= 0 && currentIndex < items.size - 1
}

/**
 * 主屏播放器的慢变投影：`PlaybackSnapshot` 中 UI 实际读取的字段 + `PlaybackSession` 的独立慢流。
 *
 * 唯一真相源仍是 `PlaybackSnapshot` 与会话的各 StateFlow，这里只做字段裁剪与合并，
 * 不持有额外状态。高频时钟（timePosMs / bufferedPosMs）刻意放在 [PlayerTimelineUiState]，
 * 睡眠定时器的 1Hz 倒计时放在 [PlayerSleepTimerUiState]（避免每秒触发整屏重组），
 * 诊断遥测仍走独立的 `PlaybackDiagnostics`，不进入本对象。
 */
@Immutable
data class PlayerPlaybackUiState(
    // 传输
    val playbackState: PlaybackState = PlaybackState.IDLE,
    val isPlaying: Boolean = false,
    val currentUri: Uri? = null,
    val mediaTitle: String = "",
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    // 画面 / 解码
    val hwdecCurrent: String = "",
    val hwdecRequested: String = "",
    val hdrFormat: String = "",
    val isHdr: Boolean = false,
    val resizeMode: ResizeMode = ResizeMode.FIT,
    val videoDimensions: VideoDimensions = VideoDimensions(),
    val videoAspect: Float = 0f,
    val videoFrameRate: Float = 0f,
    val geometryReady: Boolean = false,
    val firstFrameRendered: Boolean = false,
    val videoHFlip: Boolean = false,
    val shaderState: GlslShaderState = GlslShaderState(),
    val activeRenderBackend: RenderBackendMode = RenderBackendMode.GPU,
    // 音频 / 画面效果
    val audioPassthrough: Boolean = false,
    val passthroughStatus: AudioPassthroughStatus = AudioPassthroughStatus(),
    val nightMode: Boolean = false,
    val stereoDownmix: Boolean = false,
    val audioNormalizeDownmix: Boolean = false,
    val softwareVolume: Double = 100.0,
    val equalizerGains: List<Double> = List(EQUALIZER_BANDS.size) { 0.0 },
    val deband: Boolean = false,
    val debandStrength: DebandStrength = DebandStrength.OFF,
    val deinterlace: Boolean = false,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    // 字幕 / 轨道
    val tracks: List<TrackInfo> = emptyList(),
    val secondarySubId: Int = 0,
    val missingSubtitleFonts: List<String> = emptyList(),
    val subtitleDelaySec: Double = 0.0,
    val secondarySubDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    val subtitleScale: Double = 1.0,
    val subtitlePositionPercent: Long = 100L,
    val secondarySubPositionPercent: Long = 0L,
    val subAssOverrideMode: SubAssOverrideMode = SubAssOverrideMode.RESPECT,
    val subtitleCodepage: String = SUBTITLE_CODEPAGE_AUTO,
    val subtitleColor: String = SUBTITLE_COLOR_WHITE,
    val subtitleBorderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val subtitleBackColor: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    // 内容
    val chapters: List<ChapterInfo> = emptyList(),
    val currentChapter: Int = -1,
    val editions: List<EditionInfo> = emptyList(),
    // 会话 / 注意
    val session: SessionPhase = SessionPhase.Idle,
    val error: PlaybackError? = null,
    val failureReason: PlaybackFailureReason? = null,
    val renderBackendNotice: RenderBackendNotice = RenderBackendNotice.None,
    val skipProfile: SkipProfile? = null,
    val suppressedAutoSkipKinds: Set<SkipSegmentKind> = emptySet(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    // 投屏 / 播放列表
    val castSessionState: CastSessionState = CastSessionState.Disconnected,
    val castDevices: List<CastDevice> = emptyList(),
    val isCastScanning: Boolean = false,
    val playlist: PlayerPlaylistUiState = PlayerPlaylistUiState(),
    /**
     * false 只出现在 `stateIn` 的初始占位值：投影尚未从会话收到第一帧。
     * 首帧用它压住空态浮层，避免重进播放页时闪一帧"无内容"。
     */
    val isHydrated: Boolean = false,
) {
    /** Strongly typed decoder mode derived from [hwdecCurrent], defaulting to [HwdecMode.SOFTWARE]. */
    val hwdecMode: HwdecMode
        get() = HwdecMode.fromRuntimeValue(hwdecCurrent) ?: HwdecMode.SOFTWARE
}

/** 高频进度时钟：mpv `time-pos` / 缓存进度按帧级变化，必须与 [PlayerPlaybackUiState] 分开。 */
@Immutable
data class PlayerTimelineUiState(
    val timePosMs: Long = 0L,
    val bufferedPosMs: Long = 0L,
)

/**
 * 睡眠定时器的独立投影：`AfterDuration` 的倒计时每秒变化，不能放进主投影；
 * 只在定时器相关 UI 可见时被采集。
 */
@Immutable
data class PlayerSleepTimerUiState(
    val mode: SleepTimerMode = SleepTimerMode.Off,
    val secondsRemaining: Long = 0L,
)

/**
 * [PlayerPlaybackUiState] 中不来自 [PlaybackSnapshot] 的会话字段，供 ViewModel 的 combine 聚合。
 */
internal data class PlayerPlaybackExtras(
    val failureReason: PlaybackFailureReason? = null,
    val skipProfile: SkipProfile? = null,
    val suppressedAutoSkipKinds: Set<SkipSegmentKind> = emptySet(),
    val mpvConfOverriddenKeys: Set<String> = emptySet(),
    val renderBackendState: RenderBackendState = RenderBackendState(),
    val castSessionState: CastSessionState = CastSessionState.Disconnected,
    val castDevices: List<CastDevice> = emptyList(),
    val isCastScanning: Boolean = false,
    val playlistItems: List<VideoMediaItem> = emptyList(),
    val playlistIndex: Int = -1,
    val playlistRepeatMode: PlaylistRepeatMode = PlaylistRepeatMode.SEQUENTIAL,
)

/**
 * 纯映射：快照 + 会话独立流 → 主屏 UI 投影。不做任何 IO 或状态缓存。
 */
internal fun PlaybackSnapshot.toPlayerPlaybackUiState(
    extras: PlayerPlaybackExtras,
): PlayerPlaybackUiState = PlayerPlaybackUiState(
    playbackState = playbackState,
    isPlaying = isPlaying,
    currentUri = currentUri,
    mediaTitle = mediaTitle,
    durationMs = durationMs,
    speed = speed,
    abLoopASeconds = abLoopASeconds,
    abLoopBSeconds = abLoopBSeconds,
    hwdecCurrent = hwdecCurrent,
    hwdecRequested = hwdecRequested,
    hdrFormat = hdrFormat,
    isHdr = isHdr,
    resizeMode = resizeMode,
    videoDimensions = videoDimensions,
    videoAspect = videoAspect,
    videoFrameRate = videoFrameRate,
    geometryReady = geometryReady,
    firstFrameRendered = firstFrameRendered,
    videoHFlip = videoHFlip,
    shaderState = shaderState,
    activeRenderBackend = activeRenderBackend,
    audioPassthrough = audioPassthrough,
    passthroughStatus = passthroughStatus,
    nightMode = nightMode,
    stereoDownmix = stereoDownmix,
    audioNormalizeDownmix = audioNormalizeDownmix,
    softwareVolume = softwareVolume,
    equalizerGains = equalizerGains,
    deband = deband,
    debandStrength = debandStrength,
    deinterlace = deinterlace,
    brightness = brightness,
    contrast = contrast,
    saturation = saturation,
    tracks = tracks,
    secondarySubId = secondarySubId,
    missingSubtitleFonts = missingSubtitleFonts,
    subtitleDelaySec = subtitleDelaySec,
    secondarySubDelaySec = secondarySubDelaySec,
    audioDelaySec = audioDelaySec,
    subtitleScale = subtitleScale,
    subtitlePositionPercent = subtitlePositionPercent,
    secondarySubPositionPercent = secondarySubPositionPercent,
    subAssOverrideMode = subAssOverrideMode,
    subtitleCodepage = subtitleCodepage,
    subtitleColor = subtitleColor,
    subtitleBorderSize = subtitleBorderSize,
    subtitleBackColor = subtitleBackColor,
    chapters = chapters,
    currentChapter = currentChapter,
    editions = editions,
    session = session,
    error = error,
    failureReason = extras.failureReason,
    renderBackendNotice = renderBackendNoticeOf(extras.renderBackendState),
    skipProfile = extras.skipProfile,
    suppressedAutoSkipKinds = extras.suppressedAutoSkipKinds,
    mpvConfOverriddenKeys = extras.mpvConfOverriddenKeys,
    castSessionState = extras.castSessionState,
    castDevices = extras.castDevices,
    isCastScanning = extras.isCastScanning,
    playlist = PlayerPlaylistUiState(
        items = extras.playlistItems,
        currentIndex = extras.playlistIndex,
        repeatMode = extras.playlistRepeatMode,
    ),
    isHydrated = true,
)

/**
 * 片头/片尾设定按剧集（所在文件夹）保存；识别不到文件夹标识的视频不参与标定，
 * 抽屉和逐帧画廊都要隐藏入口，因此判定只留这一处。
 */
internal fun isSkipCalibrationAvailable(
    activeUri: Uri?,
    playlist: List<VideoMediaItem>,
): Boolean {
    val uriString = activeUri?.toString().orEmpty()
    if (uriString.isBlank()) return false
    val item = playlist.firstOrNull { it.uriString == uriString }
    return SkipScopeKeys.series(
        uriString = uriString,
        folderName = item?.folderName.orEmpty(),
        folderKey = item?.folderKey,
    ) != null
}
