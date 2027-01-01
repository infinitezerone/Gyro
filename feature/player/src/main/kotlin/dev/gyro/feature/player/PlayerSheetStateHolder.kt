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
 * Read-only collection of panel states. Each property maps to one panel, and the UI collects the flow for the visible panel only.
 *
 * Defaults are empty placeholders so previews and tests can supply a single panel's sample state; production is constructed by
 * [PlayerSheetStateHolder] from real data flows.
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
 * Composition root of panel state holders: only assembles the [StateFlow] of each panel group;
 * the combine/stateIn logic is split by consumption boundary into [PlayerQueuePanelStateHolder],
 * [PlayerSettingsPanelStateHolder] and [PlayerSubtitlePanelStateHolder].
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
