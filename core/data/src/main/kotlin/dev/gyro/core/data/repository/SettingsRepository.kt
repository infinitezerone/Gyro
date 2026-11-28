package dev.gyro.core.data.repository

import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale
import kotlinx.coroutines.flow.Flow

/**
 * Interface contract for managing application settings and gesture configurations.
 *
 * All operations exposed by this repository are main-safe. Data is emitted as a cold [Flow]
 * to adhere to the Single Source of Truth (SSOT) architecture.
 */
interface SettingsRepository {
    val settings: Flow<UserSettings>

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings): UserSettings
    suspend fun updateGestureConfig(transform: (PlayerGestureConfig) -> PlayerGestureConfig)

    suspend fun setThemeMode(themeMode: ThemeMode): UserSettings
    suspend fun setAutoResume(enabled: Boolean): UserSettings
    suspend fun setAutoPip(enabled: Boolean): UserSettings
    suspend fun setBackgroundAudio(enabled: Boolean): UserSettings
    suspend fun setSeekStepSeconds(seconds: Int): UserSettings
    suspend fun setDefaultHwdec(hwdec: String): UserSettings
    suspend fun setDefaultHwdec(mode: HwdecMode): UserSettings = setDefaultHwdec(mode.persistedKey)
    suspend fun setHdrOutputMode(mode: String): UserSettings
    suspend fun setHdrOutputMode(mode: HdrOutputMode): UserSettings = setHdrOutputMode(mode.persistedKey)
    suspend fun setToneMappingAlgorithm(algorithm: String): UserSettings
    suspend fun setToneMappingAlgorithm(algorithm: ToneMappingAlgorithm): UserSettings =
        setToneMappingAlgorithm(algorithm.persistedKey)
    suspend fun setVideoScale(scale: String): UserSettings
    suspend fun setVideoScale(scale: VideoScale): UserSettings = setVideoScale(scale.persistedKey)
    suspend fun setHighQualityRendering(enabled: Boolean): UserSettings
    suspend fun setInterpolation(enabled: Boolean): UserSettings
    suspend fun setAudioPassthrough(enabled: Boolean): UserSettings
    suspend fun setPreferredAudioLanguages(languages: String): UserSettings
    suspend fun setSubAutoLoad(enabled: Boolean): UserSettings
    suspend fun setPreferredSubtitleLanguages(languages: String): UserSettings
    suspend fun setSubtitleScale(scale: Double): UserSettings
    suspend fun setSubtitlePositionPercent(percent: Long): UserSettings
    suspend fun setSubAssOverride(force: Boolean): UserSettings
    suspend fun setSubtitleCodepage(codepage: String): UserSettings
    suspend fun setSubtitleColor(colorHex: String): UserSettings
    suspend fun setSubtitleBorderSize(size: Double): UserSettings
    suspend fun setSubtitleBackColor(colorHex: String): UserSettings
    suspend fun setDeband(enabled: Boolean): UserSettings
    suspend fun setNightMode(enabled: Boolean): UserSettings
    suspend fun setGesturesEnabled(enabled: Boolean): UserSettings
    suspend fun setSkipIntroSeconds(seconds: Int): UserSettings
    suspend fun setSkipOutroSeconds(seconds: Int): UserSettings
    suspend fun setAutoSkipIntroOutro(enabled: Boolean): UserSettings

    suspend fun setGestureConfig(config: PlayerGestureConfig)
    suspend fun resetGestureConfigToDefault()

    suspend fun hideFolder(folderName: String): UserSettings =
        updateSettings { it.copy(hiddenFolders = it.hiddenFolders + folderName) }

    suspend fun unhideFolder(folderName: String): UserSettings =
        updateSettings { it.copy(hiddenFolders = it.hiddenFolders - folderName) }

    suspend fun clearHiddenFolders(): UserSettings =
        updateSettings { it.copy(hiddenFolders = emptySet()) }

    suspend fun addSearchHistory(query: String): UserSettings {
        val normalized = query.trim()
        if (normalized.isEmpty()) return updateSettings { it }
        return updateSettings { current ->
            val updated = listOf(normalized) + current.recentSearchQueries
                .filterNot { it.equals(normalized, ignoreCase = true) }
                .take(9)
            current.copy(recentSearchQueries = updated)
        }
    }

    suspend fun removeSearchHistory(query: String): UserSettings =
        updateSettings { current ->
            current.copy(recentSearchQueries = current.recentSearchQueries.filterNot { it == query })
        }

    suspend fun clearSearchHistory(): UserSettings =
        updateSettings { it.copy(recentSearchQueries = emptyList()) }
}
