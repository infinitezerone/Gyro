package dev.gyro.feature.player

import dev.gyro.core.model.MediaInfo
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.File

/** State of settings panels (overview, video, audio, speed, stats, sleep timer). */
internal class PlayerSettingsPanelStateHolder(
    scope: CoroutineScope,
    playback: StateFlow<PlayerPlaybackUiState>,
    settings: StateFlow<UserSettings>,
    mediaInfo: StateFlow<MediaInfo?>,
    customShaders: StateFlow<List<File>>,
    danmakuState: StateFlow<DanmakuUiState>,
    sleepTimerState: StateFlow<PlayerSleepTimerUiState>,
    mpvVersion: String,
) {
    private val started = SharingStarted.WhileSubscribed(5_000)

    val settingsHub: StateFlow<PlayerSettingsHubUiState?> = combine(
        playback,
        settings,
        mediaInfo,
        danmakuState,
        sleepTimerState,
    ) { playback, settings, mediaInfo, danmakuState, sleepTimer ->
        toPlayerSettingsHubUiState(playback, settings, mediaInfo, danmakuState, sleepTimer)
    }.stateIn<PlayerSettingsHubUiState?>(scope, started, null)

    val videoSettings: StateFlow<PlayerVideoSettingsPanelUiState?> = combine(
        playback,
        customShaders,
        settings,
    ) { playback, customShaders, userSettings ->
        toPlayerVideoSettingsPanelUiState(playback, customShaders, ambientMode = userSettings.ambientMode)
    }.stateIn<PlayerVideoSettingsPanelUiState?>(scope, started, null)

    val audioSettings: StateFlow<PlayerAudioSettingsPanelUiState?> = playback
        .map { toPlayerAudioSettingsPanelUiState(it) }
        .stateIn<PlayerAudioSettingsPanelUiState?>(scope, started, null)

    val quality: StateFlow<PlayerQualitySettingsPanelUiState?> = playback
        .map { toPlayerQualitySettingsPanelUiState(it) }
        .stateIn<PlayerQualitySettingsPanelUiState?>(scope, started, null)

    val speed: StateFlow<PlayerSpeedSettingsPanelUiState?> = playback
        .map { toPlayerSpeedSettingsPanelUiState(it) }
        .stateIn<PlayerSpeedSettingsPanelUiState?>(scope, started, null)

    val sleepTimer: StateFlow<PlayerSleepTimerUiState?> =
        sleepTimerState.stateIn<PlayerSleepTimerUiState?>(scope, started, null)

    val statsInfo: StateFlow<PlayerMediaInfoStatsPanelUiState?> = combine(playback, mediaInfo) { playback, mediaInfo ->
        toPlayerMediaInfoStatsPanelUiState(playback, mediaInfo, mpvVersion)
    }.stateIn<PlayerMediaInfoStatsPanelUiState?>(scope, started, null)
}
