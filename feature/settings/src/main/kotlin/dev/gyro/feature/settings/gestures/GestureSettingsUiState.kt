package dev.gyro.feature.settings.gestures

import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.PlayerGestureConfig

/**
 * UI state for the Gesture Settings screen.
 *
 * @property config Current player gesture configuration.
 * @property availableSeekSteps Supported double-tap leap seconds (5s, 10s, 15s, 30s).
 * @property availableSpeedMultipliers Long-press speed steps, sourced from [PlaybackSpeed.longPress].
 */
data class GestureSettingsUiState(
    val isLoaded: Boolean = true,
    val gesturesEnabled: Boolean = true,
    val config: PlayerGestureConfig = PlayerGestureConfig(),
    val availableSeekSteps: List<Int> = listOf(5, 10, 15, 30),
    val availableSpeedMultipliers: List<Float> = PlaybackSpeed.longPress
)
