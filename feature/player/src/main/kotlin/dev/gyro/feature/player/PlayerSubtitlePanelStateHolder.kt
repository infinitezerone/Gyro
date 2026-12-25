package dev.gyro.feature.player

import dev.gyro.core.data.repository.SubtitleFolderCoverage
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** 字幕 / 弹幕 / 在线字幕面板的状态。 */
internal class PlayerSubtitlePanelStateHolder(
    scope: CoroutineScope,
    playback: StateFlow<PlayerPlaybackUiState>,
    settings: StateFlow<UserSettings>,
    subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage>,
    subtitleFonts: StateFlow<List<SubtitleFont>>,
    aiSubtitleState: StateFlow<AiSubtitleSessionState>,
    danmakuState: StateFlow<DanmakuUiState>,
    mediaInfo: StateFlow<MediaInfo?>,
    onlineSubtitleState: StateFlow<OnlineSubtitleUiState>,
    aiSubtitlesAvailable: Boolean = true,
    isAiSubtitleConfigured: ((AiSubtitleSettings) -> Boolean)? = null,
    aiSubtitleModelVersion: StateFlow<Int> = MutableStateFlow(0),
) {
    private val started = SharingStarted.WhileSubscribed(5_000)

    val subtitleSettings: StateFlow<PlayerSubtitleSettingsPanelUiState?> = combine(
        playback,
        combine(settings, aiSubtitleModelVersion) { currentSettings, _ -> currentSettings },
        subtitleFolderCoverage,
        subtitleFonts,
        aiSubtitleState,
    ) { playback, settings, coverage, fonts, aiState ->
        toPlayerSubtitleSettingsPanelUiState(
            playback = playback,
            settings = settings,
            subtitleFolderCoverage = coverage,
            subtitleFonts = fonts,
            aiSubtitleState = aiState,
            aiSubtitlesAvailable = aiSubtitlesAvailable,
            aiSubtitleConfigured = isAiSubtitleConfigured?.invoke(settings.aiSubtitle),
        )
    }.stateIn<PlayerSubtitleSettingsPanelUiState?>(scope, started, null)

    val onlineSubtitles: StateFlow<PlayerOnlineSubtitlePanelUiState?> = combine(
        playback,
        mediaInfo,
        onlineSubtitleState,
    ) { playback, mediaInfo, online ->
        toPlayerOnlineSubtitlePanelUiState(playback, mediaInfo, online)
    }.stateIn<PlayerOnlineSubtitlePanelUiState?>(scope, started, null)

    val danmaku: StateFlow<PlayerDanmakuPanelUiState?> = combine(
        playback,
        settings,
        danmakuState,
        mediaInfo,
    ) { playback, settings, danmaku, mediaInfo ->
        toPlayerDanmakuPanelUiState(playback, settings, danmaku, mediaInfo)
    }.stateIn<PlayerDanmakuPanelUiState?>(scope, started, null)
}
