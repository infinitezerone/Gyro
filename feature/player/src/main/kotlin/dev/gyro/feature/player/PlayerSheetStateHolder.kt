package dev.gyro.feature.player

import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val speed: StateFlow<PlayerSpeedSettingsPanelUiState?> =
        MutableStateFlow<PlayerSpeedSettingsPanelUiState?>(null),
    val sleepTimer: StateFlow<PlayerSleepTimerUiState?> = MutableStateFlow<PlayerSleepTimerUiState?>(null),
    val statsInfo: StateFlow<PlayerMediaInfoStatsPanelUiState?> =
        MutableStateFlow<PlayerMediaInfoStatsPanelUiState?>(null),
    val playlist: StateFlow<PlayerPlaylistPanelUiState?> = MutableStateFlow<PlayerPlaylistPanelUiState?>(null),
    val chapters: StateFlow<PlayerChaptersPanelUiState?> = MutableStateFlow<PlayerChaptersPanelUiState?>(null),
)

/**
 * feature 层的面板状态持有者：把会话/设置/库状态按面板拆成小 StateFlow，
 * 由 PlayerViewModel 构造和持有；UI 只消费对应面板的 flow，不自行拼装。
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
    onlineSubtitleState: StateFlow<OnlineSubtitleUiState>,
    danmakuState: StateFlow<DanmakuUiState>,
    timeline: StateFlow<PlayerTimelineUiState>,
    sleepTimerState: StateFlow<PlayerSleepTimerUiState>,
    mpvVersion: String,
) {
    private val started = SharingStarted.WhileSubscribed(5_000)

    val states: PlayerSheetPanelStates = PlayerSheetPanelStates(
        settingsHub = combine(
            playback,
            settings,
            mediaInfo,
            danmakuState,
            sleepTimerState,
        ) { playback, settings, mediaInfo, danmakuState, sleepTimer ->
            toPlayerSettingsHubUiState(playback, settings, mediaInfo, danmakuState, sleepTimer)
        }.stateIn<PlayerSettingsHubUiState?>(scope, started, null),
        videoSettings = combine(playback, customShaders) { playback, customShaders ->
            toPlayerVideoSettingsPanelUiState(playback, customShaders)
        }.stateIn<PlayerVideoSettingsPanelUiState?>(scope, started, null),
        audioSettings = playback
            .map { toPlayerAudioSettingsPanelUiState(it) }
            .stateIn<PlayerAudioSettingsPanelUiState?>(scope, started, null),
        subtitleSettings = combine(
            playback,
            settings,
            subtitleFolderCoverage,
            subtitleFonts,
        ) { playback, settings, coverage, fonts ->
            toPlayerSubtitleSettingsPanelUiState(playback, settings, coverage, fonts)
        }.stateIn<PlayerSubtitleSettingsPanelUiState?>(scope, started, null),
        onlineSubtitles = combine(playback, mediaInfo, onlineSubtitleState) { playback, mediaInfo, online ->
            toPlayerOnlineSubtitlePanelUiState(playback, mediaInfo, online)
        }.stateIn<PlayerOnlineSubtitlePanelUiState?>(scope, started, null),
        danmaku = combine(playback, settings, danmakuState, mediaInfo) { playback, settings, danmaku, mediaInfo ->
            toPlayerDanmakuPanelUiState(playback, settings, danmaku, mediaInfo)
        }.stateIn<PlayerDanmakuPanelUiState?>(scope, started, null),
        speed = playback
            .map { toPlayerSpeedSettingsPanelUiState(it) }
            .stateIn<PlayerSpeedSettingsPanelUiState?>(scope, started, null),
        sleepTimer = sleepTimerState.stateIn<PlayerSleepTimerUiState?>(scope, started, null),
        statsInfo = combine(playback, mediaInfo) { playback, mediaInfo ->
            toPlayerMediaInfoStatsPanelUiState(playback, mediaInfo, mpvVersion)
        }.stateIn<PlayerMediaInfoStatsPanelUiState?>(scope, started, null),
        playlist = combine(playback, playlistProgress, timeline) { playback, progress, timeline ->
            toPlayerPlaylistPanelUiState(playback, progress, timeline)
        }.stateIn<PlayerPlaylistPanelUiState?>(scope, started, null),
        chapters = combine(playback, timeline) { playback, timeline ->
            toPlayerChaptersPanelUiState(playback, timeline)
        }.stateIn<PlayerChaptersPanelUiState?>(scope, started, null),
    )
}
