package dev.gyro.feature.player

import dev.gyro.core.aisubtitle.TextSubtitleTranslationState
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

/** State of subtitle / danmaku / online subtitle panels. */
internal class PlayerSubtitlePanelStateHolder(
    scope: CoroutineScope,
    playback: StateFlow<PlayerPlaybackUiState>,
    settings: StateFlow<UserSettings>,
    subtitleFolderCoverage: StateFlow<SubtitleFolderCoverage>,
    subtitleFonts: StateFlow<List<SubtitleFont>>,
    aiSubtitleState: StateFlow<AiSubtitleSessionState>,
    textTranslationState: StateFlow<TextSubtitleTranslationState> = MutableStateFlow(TextSubtitleTranslationState.Idle),
    danmakuState: StateFlow<DanmakuUiState>,
    mediaInfo: StateFlow<MediaInfo?>,
    onlineSubtitleState: StateFlow<OnlineSubtitleUiState>,
    aiSubtitlesAvailable: Boolean = true,
    isAiSubtitleConfigured: ((AiSubtitleSettings) -> Boolean)? = null,
    isAiTextTranslationConfigured: ((AiSubtitleSettings) -> Boolean)? = null,
    isAiTranslationLocal: ((AiSubtitleSettings) -> Boolean)? = null,
    aiSubtitleModelVersion: StateFlow<Int> = MutableStateFlow(0),
) {
    private val started = SharingStarted.WhileSubscribed(5_000)

    val subtitleSettings: StateFlow<PlayerSubtitleSettingsPanelUiState?> = combine(
        playback,
        combine(settings, aiSubtitleModelVersion) { currentSettings, _ -> currentSettings },
        subtitleFolderCoverage,
        subtitleFonts,
        combine(aiSubtitleState, textTranslationState) { aiState, textState -> aiState to textState },
    ) { playback, settings, coverage, fonts, (aiState, textState) ->
        toPlayerSubtitleSettingsPanelUiState(
            playback = playback,
            settings = settings,
            subtitleFolderCoverage = coverage,
            subtitleFonts = fonts,
            aiSubtitleState = aiState,
            textTranslationState = textState,
            aiSubtitlesAvailable = aiSubtitlesAvailable,
            aiSubtitleConfigured = isAiSubtitleConfigured?.invoke(settings.aiSubtitle),
            aiTextTranslationConfigured = isAiTextTranslationConfigured?.invoke(settings.aiSubtitle),
            aiTranslationUsesLocalModel = isAiTranslationLocal?.invoke(settings.aiSubtitle),
        )
    }.stateIn<PlayerSubtitleSettingsPanelUiState?>(scope, started, null)

    val onlineSubtitles: StateFlow<PlayerOnlineSubtitlePanelUiState?> = combine(
        playback,
        mediaInfo,
        onlineSubtitleState,
        combine(settings, aiSubtitleModelVersion) { currentSettings, _ -> currentSettings },
        textTranslationState,
    ) { playback, mediaInfo, online, currentSettings, textState ->
        toPlayerOnlineSubtitlePanelUiState(
            playback = playback,
            mediaInfo = mediaInfo,
            onlineSubtitleState = online,
            settings = currentSettings,
            textTranslationState = textState,
            aiSubtitlesAvailable = aiSubtitlesAvailable,
            aiTextTranslationConfigured = isAiTextTranslationConfigured?.invoke(currentSettings.aiSubtitle),
        )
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
