package dev.gyro.feature.settings.gestures

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.PlayerGestureConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GestureSettingsViewModel @Inject constructor(
    private val repository: SettingsRepository
) : ViewModel() {

    val gestureConfig: StateFlow<PlayerGestureConfig> = repository.settings
        .map { it.gestureConfig }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = repository.currentSettings?.gestureConfig ?: PlayerGestureConfig(),
        )

    val uiState: StateFlow<GestureSettingsUiState> = repository.settings
        .map { settings ->
            GestureSettingsUiState(
                isLoaded = true,
                gesturesEnabled = settings.gesturesEnabled,
                config = settings.gestureConfig,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = repository.currentSettings?.let { cached ->
                GestureSettingsUiState(
                    isLoaded = true,
                    gesturesEnabled = cached.gesturesEnabled,
                    config = cached.gestureConfig,
                )
            } ?: GestureSettingsUiState(
                isLoaded = false,
                config = gestureConfig.value,
            ),
        )

    fun setGesturesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setGesturesEnabled(enabled)
        }
    }

    // --- Vertical Gestures ---

    fun setVerticalSwipeMode(mode: dev.gyro.core.model.VerticalSwipeMode) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(verticalSwipeMode = mode) }
        }
    }

    fun setVolumeGestureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isVolumeEnabled = enabled) }
        }
    }

    fun setBrightnessGestureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isBrightnessEnabled = enabled) }
        }
    }

    fun setInvertSwipeDirections(inverted: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(swapVolumeAndBrightness = inverted) }
        }
    }

    fun setSwipeSensitivity(sensitivity: Float) {
        val clamped = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        viewModelScope.launch {
            repository.updateGestureConfig {
                it.copy(
                    volumeSensitivity = clamped,
                    brightnessSensitivity = clamped,
                    seekSensitivity = clamped,
                )
            }
        }
    }

    fun setVolumeSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(volumeSensitivity = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)) }
        }
    }

    fun setBrightnessSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(brightnessSensitivity = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)) }
        }
    }

    // --- Horizontal & Seeking Gestures ---

    fun setSeekGestureEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isSeekEnabled = enabled) }
        }
    }

    fun setSeekSensitivity(sensitivity: Float) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(seekSensitivity = sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)) }
        }
    }

    fun setDoubleTapSeekEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isDoubleTapSeekEnabled = enabled) }
        }
    }

    fun setDoubleTapSeekSeconds(seconds: Int) {
        viewModelScope.launch {
            repository.setSeekStepSeconds(seconds)
        }
    }

    // --- Playback Controls ---

    fun setDoubleTapPlayPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isDoubleTapPlayPauseEnabled = enabled) }
        }
    }

    fun setLongPressSpeedEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isLongPressSpeedEnabled = enabled) }
        }
    }

    fun setLongPressSpeedMultiplier(multiplier: Float) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(longPressSpeed = multiplier) }
        }
    }

    // --- Advanced Gestures ---

    fun setPinchZoomEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateGestureConfig { it.copy(isZoomEnabled = enabled) }
        }
    }

    // --- Reset ---

    fun resetToDefault() {
        viewModelScope.launch {
            repository.resetGestureConfigToDefault()
        }
    }

    private companion object {
        /**
         * Sensitivity is a multiplier on the calibrated full-range travel, so it is bounded on both
         * ends: below 0.5x a swipe across the whole screen stops moving the playhead meaningfully,
         * above 1.5x it overshoots by minutes on every touch.
         */
        const val MIN_SENSITIVITY = 0.5f
        const val MAX_SENSITIVITY = 1.5f
    }
}
