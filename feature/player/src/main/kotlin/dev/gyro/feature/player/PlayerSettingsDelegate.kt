package dev.gyro.feature.player

import dev.gyro.core.data.repository.DefaultEngineCoreInfoProvider
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * Groups persisted player settings and engine metadata access for [PlayerViewModel] so the
 * ViewModel stays focused on UI state orchestration rather than direct repository wiring.
 */
class PlayerSettingsDelegate @Inject constructor(
    val settingsRepository: SettingsRepository,
    engineCoreInfoProvider: EngineCoreInfoProvider = DefaultEngineCoreInfoProvider,
) {
    val bundledMpvVersion: String = engineCoreInfoProvider.engineCoreInfo.value.mpvVersion

    fun settingsFlow(scope: CoroutineScope): StateFlow<UserSettings> =
        settingsRepository.settings.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = settingsRepository.currentSettings ?: UserSettings(),
        )

    fun gestureConfigFlow(
        settings: StateFlow<UserSettings>,
        scope: CoroutineScope,
    ): StateFlow<PlayerGestureConfig> = settings
        .map { it.gestureConfig }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = settings.value.gestureConfig,
        )
}
