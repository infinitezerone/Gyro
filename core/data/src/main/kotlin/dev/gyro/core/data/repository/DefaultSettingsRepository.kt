package dev.gyro.core.data.repository

import androidx.datastore.core.DataStore
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.EQUALIZER_BANDS
import dev.gyro.core.model.EQUALIZER_GAIN_LIMIT_DB
import dev.gyro.core.model.MAX_SKIP_SECONDS
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onEach
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Default implementation of [SettingsRepository] backed by Jetpack DataStore.
 */
@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val dataStore: DataStore<UserSettings>,
) : SettingsRepository {

    @Volatile
    private var cachedSettings: UserSettings? = null

    override val currentSettings: UserSettings?
        get() = cachedSettings

    override val settings: Flow<UserSettings> = dataStore.data
        .catch { cause ->
            if (cause is IOException) emit(UserSettings()) else throw cause
        }
        .onEach { cachedSettings = it }

    override suspend fun updateSettings(transform: (UserSettings) -> UserSettings): UserSettings =
        dataStore.updateData { current -> transform(current) }.also { cachedSettings = it }

    override suspend fun updateGestureConfig(transform: (PlayerGestureConfig) -> PlayerGestureConfig) {
        updateSettings { current ->
            val updatedConfig = transform(current.gestureConfig)
            current.copy(
                seekStepSeconds = updatedConfig.doubleTapSeekSeconds,
                gestureConfig = updatedConfig,
            )
        }
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) =
        updateSettings { it.copy(themeMode = themeMode) }

    override suspend fun setDynamicColor(enabled: Boolean) =
        updateSettings { it.copy(dynamicColor = enabled) }

    override suspend fun setExpressiveUi(enabled: Boolean) =
        updateSettings { it.copy(expressiveUi = enabled) }

    override suspend fun setAutoResume(enabled: Boolean) =
        updateSettings { it.copy(autoResume = enabled) }

    override suspend fun setAutoPip(enabled: Boolean) =
        updateSettings { it.copy(autoPip = enabled) }

    override suspend fun setBackgroundAudio(enabled: Boolean) =
        updateSettings { it.copy(backgroundAudio = enabled) }

    override suspend fun setScreenshotIncludeSubtitles(enabled: Boolean) =
        updateSettings { it.copy(screenshotIncludeSubtitles = enabled) }

    override suspend fun setSeekStepSeconds(seconds: Int) = updateSettings { current ->
        current.copy(
            seekStepSeconds = seconds,
            gestureConfig = current.gestureConfig.copy(doubleTapSeekSeconds = seconds),
        )
    }

    override suspend fun setDefaultHwdec(hwdec: String) =
        updateSettings { it.copy(defaultHwdec = hwdec) }

    override suspend fun setHdrOutputMode(mode: String) =
        updateSettings { it.copy(hdrOutputMode = mode) }

    override suspend fun setToneMappingAlgorithm(algorithm: String) =
        updateSettings { it.copy(toneMappingAlgorithm = algorithm) }

    override suspend fun setGamutMappingMode(mode: dev.gyro.core.model.GamutMappingMode) =
        updateSettings { it.copy(gamutMappingMode = mode.persistedKey) }

    override suspend fun setInverseToneMapping(enabled: Boolean) =
        updateSettings { it.copy(inverseToneMapping = enabled) }

    override suspend fun setHighQualityRendering(enabled: Boolean) =
        updateSettings { it.copy(highQualityRendering = enabled) }

    override suspend fun setInterpolation(enabled: Boolean) =
        updateSettings { it.copy(interpolation = enabled) }

    override suspend fun setRenderBackend(mode: dev.gyro.core.model.RenderBackendMode) =
        updateSettings { it.copy(renderBackend = mode.persistedKey) }

    override suspend fun setAudioPassthrough(enabled: Boolean) =
        updateSettings { it.copy(audioPassthrough = enabled) }

    override suspend fun setStereoDownmix(enabled: Boolean) =
        updateSettings { it.copy(stereoDownmix = enabled) }

    override suspend fun setAudioNormalizeDownmix(enabled: Boolean) =
        updateSettings { it.copy(audioNormalizeDownmix = enabled) }

    override suspend fun setDialogueBoost(enabled: Boolean) =
        updateSettings { it.copy(dialogueBoost = enabled) }

    override suspend fun setHeadphoneCrossfeed(enabled: Boolean) =
        updateSettings { it.copy(headphoneCrossfeed = enabled) }

    override suspend fun setAudioChannelMode(mode: AudioChannelMode) =
        updateSettings { it.copy(audioChannelMode = mode.persistedKey) }

    override suspend fun setEqualizerGains(gainsDb: List<Double>) = updateSettings { current ->
        val limit = EQUALIZER_GAIN_LIMIT_DB
        val normalized = EQUALIZER_BANDS.indices.map { index ->
            val clamped = gainsDb.getOrNull(index)?.coerceIn(-limit, limit) ?: 0.0
            Math.round(clamped * 10.0) / 10.0
        }
        val persisted = if (normalized.all { abs(it) < 0.05 }) emptyList() else normalized
        current.copy(equalizerGains = persisted)
    }

    override suspend fun setPreferredAudioLanguages(languages: String) =
        updateSettings { it.copy(preferredAudioLanguages = languages.trim()) }

    override suspend fun setSubAutoLoad(enabled: Boolean) =
        updateSettings { it.copy(subAutoLoad = enabled) }

    override suspend fun setPreferredSubtitleLanguages(languages: String) =
        updateSettings { it.copy(preferredSubtitleLanguages = languages.trim()) }

    override suspend fun setSubtitleScale(scale: Double) =
        updateSettings { it.copy(subtitleScale = (Math.round(scale * 100.0) / 100.0).coerceIn(0.5, 3.0)) }

    override suspend fun setSubtitlePositionPercent(percent: Long) =
        updateSettings { it.copy(subtitlePositionPercent = percent.coerceIn(0L, 100L)) }

    override suspend fun setSecondarySubtitlePositionPercent(percent: Long) =
        updateSettings { it.copy(secondarySubtitlePositionPercent = percent.coerceIn(0L, 100L)) }

    override suspend fun setSubAssOverride(mode: SubAssOverrideMode) =
        updateSettings { it.copy(subAssOverrideMode = mode.persistedKey) }

    override suspend fun setSubtitleCodepage(codepage: String) =
        updateSettings { it.copy(subtitleCodepage = codepage.trim().ifBlank { SUBTITLE_CODEPAGE_AUTO }) }

    override suspend fun setSubtitleColor(colorHex: String) =
        updateSettings { it.copy(subtitleColor = colorHex.trim().ifBlank { SUBTITLE_COLOR_WHITE }) }

    override suspend fun setSubtitleBorderSize(size: Double) =
        updateSettings {
            it.copy(subtitleBorderSize = (Math.round(size * 10.0) / 10.0).coerceIn(0.0, 6.0))
        }

    override suspend fun setSubtitleBackColor(colorHex: String) =
        updateSettings { it.copy(subtitleBackColor = colorHex.trim().ifBlank { SUBTITLE_BACK_COLOR_TRANSPARENT }) }

    override suspend fun setSubtitleFontFamily(family: String) {
        updateSettings { it.copy(subtitleFontFamily = family.trim()) }
    }

    override suspend fun setDebandStrength(strength: DebandStrength) =
        updateSettings { it.copy(debandStrength = strength.persistedKey) }

    override suspend fun setNightMode(enabled: Boolean) =
        updateSettings { it.copy(nightMode = enabled) }

    override suspend fun setGesturesEnabled(enabled: Boolean) =
        updateSettings { it.copy(gesturesEnabled = enabled) }

    override suspend fun setSkipIntroSeconds(seconds: Int) =
        updateSettings { it.copy(skipIntroSeconds = seconds.coerceIn(0, MAX_SKIP_SECONDS)) }

    override suspend fun setSkipOutroSeconds(seconds: Int) =
        updateSettings { it.copy(skipOutroSeconds = seconds.coerceIn(0, MAX_SKIP_SECONDS)) }

    override suspend fun setAutoSkipIntroOutro(enabled: Boolean) =
        updateSettings { it.copy(autoSkipIntroOutro = enabled) }

    override suspend fun setPlaylistRepeatMode(modeKey: String) =
        updateSettings { it.copy(playlistRepeatMode = modeKey.trim()) }

    override suspend fun setGestureConfig(config: PlayerGestureConfig) = updateGestureConfig { config }

    override suspend fun resetGestureConfigToDefault() {
        updateSettings { it.copy(gesturesEnabled = true, gestureConfig = PlayerGestureConfig()) }
    }
}
