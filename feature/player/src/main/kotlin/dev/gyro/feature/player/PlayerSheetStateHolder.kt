package dev.gyro.feature.player

import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 面板状态的只读集合。每个属性只对应一个面板，UI 按当前可见面板采集对应 flow。
 *
 * 默认值是空占位，便于预览与测试按需提供单个面板的样例状态；生产环境由
 * [PlayerSheetStateHolder] 用真实数据流构造。
 */
class PlayerSheetPanelStates(
    val settingsHub: StateFlow<PlayerSettingsHubUiState?> = MutableStateFlow<PlayerSettingsHubUiState?>(null),
    val videoSettings: StateFlow<PlayerVideoSettingsPanelUiState?> =
        MutableStateFlow<PlayerVideoSettingsPanelUiState?>(null),
    val audioSettings: StateFlow<PlayerAudioSettingsPanelUiState?> =
        MutableStateFlow<PlayerAudioSettingsPanelUiState?>(null),
    val subtitleSettings: StateFlow<PlayerSubtitleSettingsPanelUiState?> =
        MutableStateFlow<PlayerSubtitleSettingsPanelUiState?>(null),
    val onlineSubtitles: StateFlow<PlayerOnlineSubtitlePanelUiState?> =
        MutableStateFlow<PlayerOnlineSubtitlePanelUiState?>(null),
    val danmaku: StateFlow<PlayerDanmakuPanelUiState?> = MutableStateFlow<PlayerDanmakuPanelUiState?>(null),
    val quality: StateFlow<PlayerQualitySettingsPanelUiState?> =
        MutableStateFlow<PlayerQualitySettingsPanelUiState?>(null),
    val speed: StateFlow<PlayerSpeedSettingsPanelUiState?> =
        MutableStateFlow<PlayerSpeedSettingsPanelUiState?>(null),
    val sleepTimer: StateFlow<PlayerSleepTimerUiState?> = MutableStateFlow<PlayerSleepTimerUiState?>(null),
    val statsInfo: StateFlow<PlayerMediaInfoStatsPanelUiState?> =
        MutableStateFlow<PlayerMediaInfoStatsPanelUiState?>(null),
    val playlist: StateFlow<PlayerPlaylistPanelUiState?> = MutableStateFlow<PlayerPlaylistPanelUiState?>(null),
    val chapters: StateFlow<PlayerChaptersPanelUiState?> = MutableStateFlow<PlayerChaptersPanelUiState?>(null),
)

/**
 * 面板状态持有者的组合根：只负责装配各面板组的 [StateFlow]，
 * 具体 combine/stateIn 逻辑按消费边界拆在 [PlayerQueuePanelStateHolder]、
 * [PlayerSettingsPanelStateHolder]、[PlayerSubtitlePanelStateHolder] 中。
 */
internal class PlayerSheetStateHolder(
    scope: CoroutineScope,
    playback: StateFlow<PlayerPlaybackUiState>,
    settings: StateFlow<UserSettings>,
    mediaInfo: StateFlow<MediaInfo?>,
    customShaders: StateFlow<List<File>>,
    playlistProgress: StateFlow<Map<String, PlaybackProgress>>,
    subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage>,
    subtitleFonts: StateFlow<List<SubtitleFont>>,
    aiSubtitleState: StateFlow<AiSubtitleSessionState>,
    textTranslationState: StateFlow<TextSubtitleTranslationState> = MutableStateFlow(TextSubtitleTranslationState.Idle),
    onlineSubtitleState: StateFlow<OnlineSubtitleUiState>,
    danmakuState: StateFlow<DanmakuUiState>,
    timeline: StateFlow<PlayerTimelineUiState>,
    sleepTimerState: StateFlow<PlayerSleepTimerUiState>,
    mpvVersion: String,
    aiSubtitlesAvailable: Boolean = true,
    isAiSubtitleConfigured: ((AiSubtitleSettings) -> Boolean)? = null,
    isAiTextTranslationConfigured: ((AiSubtitleSettings) -> Boolean)? = null,
    isAiTranslationLocal: ((AiSubtitleSettings) -> Boolean)? = null,
    aiSubtitleModelVersion: StateFlow<Int> = MutableStateFlow(0),
) {
    private val queuePanels = PlayerQueuePanelStateHolder(
        scope = scope,
        playback = playback,
        playlistProgress = playlistProgress,
        timeline = timeline,
    )
    private val settingsPanels = PlayerSettingsPanelStateHolder(
        scope = scope,
        playback = playback,
        settings = settings,
        mediaInfo = mediaInfo,
        customShaders = customShaders,
        danmakuState = danmakuState,
        sleepTimerState = sleepTimerState,
        mpvVersion = mpvVersion,
    )
    private val subtitlePanels = PlayerSubtitlePanelStateHolder(
        scope = scope,
        playback = playback,
        settings = settings,
        subtitleFolderCoverage = subtitleFolderCoverage,
        subtitleFonts = subtitleFonts,
        aiSubtitleState = aiSubtitleState,
        textTranslationState = textTranslationState,
        danmakuState = danmakuState,
        mediaInfo = mediaInfo,
        onlineSubtitleState = onlineSubtitleState,
        aiSubtitlesAvailable = aiSubtitlesAvailable,
        isAiSubtitleConfigured = isAiSubtitleConfigured,
        isAiTextTranslationConfigured = isAiTextTranslationConfigured,
        isAiTranslationLocal = isAiTranslationLocal,
        aiSubtitleModelVersion = aiSubtitleModelVersion,
    )

    val states: PlayerSheetPanelStates = PlayerSheetPanelStates(
        settingsHub = settingsPanels.settingsHub,
        videoSettings = settingsPanels.videoSettings,
        audioSettings = settingsPanels.audioSettings,
        subtitleSettings = subtitlePanels.subtitleSettings,
        onlineSubtitles = subtitlePanels.onlineSubtitles,
        danmaku = subtitlePanels.danmaku,
        quality = settingsPanels.quality,
        speed = settingsPanels.speed,
        sleepTimer = settingsPanels.sleepTimer,
        statsInfo = settingsPanels.statsInfo,
        playlist = queuePanels.playlist,
        chapters = queuePanels.chapters,
    )
}
