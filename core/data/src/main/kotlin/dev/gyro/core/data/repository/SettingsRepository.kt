package dev.gyro.core.data.repository

import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioChannelMode
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.GamutMappingMode
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.core.model.PlayerGestureConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.flow.Flow

/**
 * Interface contract for managing application settings and gesture configurations.
 *
 * All operations exposed by this repository are main-safe. Data is emitted as a cold [Flow]
 * to adhere to the Single Source of Truth (SSOT) architecture.
 */
interface SettingsRepository {
    val settings: Flow<UserSettings>

    /**
     * Latest persisted [UserSettings] already loaded in this process, or `null` if DataStore has
     * not emitted yet. Avoids flashing `UserSettings()` defaults on the first frame of new screens.
     */
    val currentSettings: UserSettings?
        get() = null

    suspend fun updateSettings(transform: (UserSettings) -> UserSettings): UserSettings
    suspend fun updateGestureConfig(transform: (PlayerGestureConfig) -> PlayerGestureConfig)

    suspend fun setThemeMode(themeMode: ThemeMode): UserSettings
    suspend fun setDynamicColor(enabled: Boolean): UserSettings =
        updateSettings { it.copy(dynamicColor = enabled) }
    suspend fun setExpressiveUi(enabled: Boolean): UserSettings =
        updateSettings { it.copy(expressiveUi = enabled) }
    suspend fun setAutoResume(enabled: Boolean): UserSettings
    suspend fun setAutoPip(enabled: Boolean): UserSettings
    suspend fun setPlaybackOrientation(mode: PlaybackOrientation): UserSettings =
        updateSettings { it.copy(playbackOrientation = mode.persistedKey) }
    suspend fun setBackgroundAudio(enabled: Boolean): UserSettings
    suspend fun setScreenshotIncludeSubtitles(enabled: Boolean): UserSettings =
        updateSettings { it.copy(screenshotIncludeSubtitles = enabled) }
    suspend fun setSeekStepSeconds(seconds: Int): UserSettings
    suspend fun setDefaultHwdec(hwdec: String): UserSettings
    suspend fun setDefaultHwdec(mode: HwdecMode): UserSettings = setDefaultHwdec(mode.persistedKey)
    suspend fun setHdrOutputMode(mode: String): UserSettings
    suspend fun setHdrOutputMode(mode: HdrOutputMode): UserSettings = setHdrOutputMode(mode.persistedKey)
    suspend fun setToneMappingAlgorithm(algorithm: String): UserSettings
    suspend fun setToneMappingAlgorithm(algorithm: ToneMappingAlgorithm): UserSettings =
        setToneMappingAlgorithm(algorithm.persistedKey)
    suspend fun setGamutMappingMode(mode: GamutMappingMode): UserSettings
    suspend fun setInverseToneMapping(enabled: Boolean): UserSettings
    suspend fun setHighQualityRendering(enabled: Boolean): UserSettings
    suspend fun setAmbientMode(enabled: Boolean): UserSettings =
        updateSettings { it.copy(ambientMode = enabled) }
    suspend fun setInterpolation(enabled: Boolean): UserSettings
    suspend fun setRenderBackend(mode: RenderBackendMode): UserSettings
    suspend fun setVerboseLogging(enabled: Boolean): UserSettings =
        updateSettings { it.copy(verboseLogging = enabled) }
    suspend fun setDeveloperOptionsEnabled(enabled: Boolean): UserSettings =
        updateSettings { it.copy(developerOptionsEnabled = enabled) }
    suspend fun setDownloadWifiOnly(enabled: Boolean): UserSettings =
        updateSettings { it.copy(downloadWifiOnly = enabled) }
    suspend fun setDownloadAutoResume(enabled: Boolean): UserSettings =
        updateSettings { it.copy(downloadAutoResume = enabled) }
    suspend fun setDownloadMaxConcurrentTasks(count: Int): UserSettings =
        updateSettings {
            it.copy(
                downloadMaxConcurrentTasks = count.coerceIn(
                    UserSettings.MIN_DOWNLOAD_CONCURRENT_TASKS,
                    UserSettings.MAX_DOWNLOAD_CONCURRENT_TASKS,
                ),
            )
        }
    suspend fun setDownloadSpeedLimitKbps(kbps: Int): UserSettings =
        updateSettings { it.copy(downloadSpeedLimitKbps = kbps.coerceAtLeast(0)) }
    suspend fun setAudioPassthrough(enabled: Boolean): UserSettings
    suspend fun setStereoDownmix(enabled: Boolean): UserSettings
    suspend fun setAudioNormalizeDownmix(enabled: Boolean): UserSettings
    suspend fun setDialogueBoost(enabled: Boolean): UserSettings
    suspend fun setHeadphoneCrossfeed(enabled: Boolean): UserSettings
    suspend fun setAudioChannelMode(mode: AudioChannelMode): UserSettings
    suspend fun setEqualizerGains(gainsDb: List<Double>): UserSettings
    suspend fun setPreferredAudioLanguages(languages: String): UserSettings
    suspend fun setSubAutoLoad(enabled: Boolean): UserSettings
    suspend fun setPreferredSubtitleLanguages(languages: String): UserSettings
    suspend fun setSubtitleScale(scale: Double): UserSettings
    suspend fun setSubtitlePositionPercent(percent: Long): UserSettings
    suspend fun setSecondarySubtitlePositionPercent(percent: Long): UserSettings
    suspend fun setSubAssOverride(mode: SubAssOverrideMode): UserSettings
    suspend fun setSubtitleCodepage(codepage: String): UserSettings
    suspend fun setSubtitleColor(colorHex: String): UserSettings
    suspend fun setSubtitleBorderSize(size: Double): UserSettings
    suspend fun setSubtitleBackColor(colorHex: String): UserSettings
    suspend fun setSubtitleFontFamily(family: String)
    suspend fun setDebandStrength(strength: DebandStrength): UserSettings
    suspend fun setDeinterlace(enabled: Boolean): UserSettings =
        updateSettings { it.copy(deinterlace = enabled) }
    suspend fun setNightMode(enabled: Boolean): UserSettings
    suspend fun setGesturesEnabled(enabled: Boolean): UserSettings
    suspend fun setSkipIntroSeconds(seconds: Int): UserSettings
    suspend fun setSkipOutroSeconds(seconds: Int): UserSettings
    suspend fun setAutoSkipIntroOutro(enabled: Boolean): UserSettings
    suspend fun setPlaylistRepeatMode(modeKey: String): UserSettings

    suspend fun setLocalFolderViewMode(mode: String): UserSettings =
        updateSettings { it.copy(localFolderViewMode = mode) }

    suspend fun setLocalFolderSortOrder(order: String): UserSettings =
        updateSettings { it.copy(localFolderSortOrder = order) }

    suspend fun setFolderDetailViewMode(mode: String): UserSettings =
        updateSettings { it.copy(folderDetailViewMode = mode) }

    suspend fun setFolderDetailSortOrder(order: String): UserSettings =
        updateSettings { it.copy(folderDetailSortOrder = order) }

    suspend fun setNetworkSourceViewMode(mode: String): UserSettings =
        updateSettings { it.copy(networkSourceViewMode = mode) }

    suspend fun setNetworkSourceSortOrder(order: String): UserSettings =
        updateSettings { it.copy(networkSourceSortOrder = order) }

    suspend fun setRemoteBrowserViewMode(mode: String): UserSettings =
        updateSettings { it.copy(remoteBrowserViewMode = mode) }

    suspend fun setRemoteBrowserSortOrder(order: String): UserSettings =
        updateSettings { it.copy(remoteBrowserSortOrder = order) }

    suspend fun setPlaylistViewMode(mode: String): UserSettings =
        updateSettings { it.copy(playlistViewMode = mode) }

    suspend fun setPlaylistSortOrder(order: String): UserSettings =
        updateSettings { it.copy(playlistSortOrder = order) }

    suspend fun setCollectionDetailViewMode(mode: String): UserSettings =
        updateSettings { it.copy(collectionDetailViewMode = mode) }

    suspend fun setCollectionDetailSortOrder(order: String): UserSettings =
        updateSettings { it.copy(collectionDetailSortOrder = order) }

    suspend fun setSubtitleFontsSortOrder(order: String): UserSettings =
        updateSettings { it.copy(subtitleFontsSortOrder = order) }

    suspend fun setGestureConfig(config: PlayerGestureConfig)
    suspend fun resetGestureConfigToDefault()

    suspend fun hideFolder(folderId: FolderId): UserSettings =
        updateSettings { it.copy(hiddenFolders = it.hiddenFolders + folderId) }

    suspend fun unhideFolder(folderId: FolderId): UserSettings =
        updateSettings { it.copy(hiddenFolders = it.hiddenFolders - folderId) }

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

    suspend fun setOnlineSubtitleSourceConfig(
        sourceId: OnlineSubtitleSourceId,
        config: OnlineSubtitleSourceConfig,
    ): UserSettings = updateSettings { current ->
        val updated = current.onlineSubtitleSources.toMutableMap().apply {
            put(sourceId.key, config.copy(apiKey = config.apiKey.trim()))
        }
        current.copy(onlineSubtitleSources = updated)
    }

    suspend fun upsertCustomOnlineSubtitleSource(source: CustomOnlineSubtitleSource): UserSettings =
        updateSettings { current ->
            val sanitized = source.copy(
                name = source.name.trim(),
                searchUrlTemplate = source.searchUrlTemplate.trim(),
                apiKey = source.apiKey.trim(),
            )
            val existingIdx = current.customOnlineSubtitleSources.indexOfFirst { it.id == sanitized.id }
            val updated = current.customOnlineSubtitleSources.toMutableList().apply {
                if (existingIdx >= 0) set(existingIdx, sanitized) else add(sanitized)
            }
            current.copy(customOnlineSubtitleSources = updated)
        }

    suspend fun removeCustomOnlineSubtitleSource(sourceId: String): UserSettings =
        updateSettings { current ->
            current.copy(
                customOnlineSubtitleSources = current.customOnlineSubtitleSources.filterNot { it.id == sourceId },
            )
        }

    suspend fun saveSubtitleStylePreset(preset: SubtitleStylePreset): UserSettings =
        updateSettings { current ->
            val sanitized = preset.copy(name = preset.name.trim())
            val idx = current.subtitleStylePresets.indexOfFirst { it.id == sanitized.id }
            val updated = current.subtitleStylePresets.toMutableList().apply {
                if (idx >= 0) set(idx, sanitized) else add(sanitized)
            }
            current.copy(subtitleStylePresets = updated)
        }

    suspend fun deleteSubtitleStylePreset(presetId: String): UserSettings =
        updateSettings { current ->
            current.copy(
                subtitleStylePresets = current.subtitleStylePresets.filterNot { it.id == presetId },
            )
        }

    suspend fun applySubtitleStylePreset(preset: SubtitleStylePreset): UserSettings =
        updateSettings { current ->
            current.copy(
                subtitleScale = (Math.round(preset.scale * 100.0) / 100.0).coerceIn(0.5, 3.0),
                subtitlePositionPercent = preset.positionPercent.coerceIn(0L, 100L),
                subtitleColor = preset.colorHex.trim().ifBlank { current.subtitleColor },
                subtitleBorderSize = (Math.round(preset.borderSize * 10.0) / 10.0).coerceIn(0.0, 6.0),
                subtitleBackColor = preset.backColorHex.trim().ifBlank { current.subtitleBackColor },
            )
        }
    suspend fun updateAiSubtitleSettings(
        transform: (AiSubtitleSettings) -> AiSubtitleSettings,
    ): UserSettings = updateSettings { current ->
        current.copy(aiSubtitle = transform(current.aiSubtitle).sanitized())
    }

    suspend fun setAiSubtitleEnabled(enabled: Boolean): UserSettings =
        updateAiSubtitleSettings { it.copy(enabled = enabled) }

    suspend fun setDanmakuEnabled(enabled: Boolean): UserSettings =
        updateSettings { it.copy(danmakuEnabled = enabled) }

    suspend fun setDanmakuConfig(config: DanmakuConfig): UserSettings =
        updateSettings {
            it.copy(
                danmakuConfig = DanmakuConfig(
                    endpoint = config.endpoint.trim(),
                    appId = config.appId.trim(),
                    appSecret = config.appSecret.trim(),
                ),
            )
        }

    suspend fun updateDanmakuDisplay(
        transform: (DanmakuDisplaySettings) -> DanmakuDisplaySettings,
    ): UserSettings = updateSettings { current ->
        val next = transform(current.danmakuDisplay)
        current.copy(
            danmakuDisplay = next.copy(
                alpha = next.alpha.coerceIn(0.15f, 1.0f),
                fontSizeSp = next.fontSizeSp.coerceIn(12f, 28f),
                speedMultiplier = next.speedMultiplier.coerceIn(0.5f, 2.0f),
                displayAreaRatio = next.displayAreaRatio.coerceIn(0.25f, 1.0f),
            ),
        )
    }

    suspend fun setBrowserBottomAddressBar(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserBottomAddressBar = enabled) }

    suspend fun setBrowserImmersiveScrollHide(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserImmersiveScrollHide = enabled) }

    suspend fun setBrowserSearchEngine(engineKey: String): UserSettings =
        updateSettings { it.copy(browserSearchEngine = engineKey) }

    suspend fun setBrowserDesktopModeByDefault(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserDesktopModeByDefault = enabled) }

    suspend fun setBrowserRestoreSession(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserRestoreSession = enabled) }

    suspend fun setBrowserAdBlockEnabled(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserAdBlockEnabled = enabled) }

    suspend fun setBrowserBlockThirdPartyCookies(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserBlockThirdPartyCookies = enabled) }

    suspend fun setBrowserBlockMixedContent(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserBlockMixedContent = enabled) }

    suspend fun setBrowserAutoDarkening(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserAutoDarkening = enabled) }

    suspend fun setBrowserInterceptDirectMedia(enabled: Boolean): UserSettings =
        updateSettings { it.copy(browserInterceptDirectMedia = enabled) }

    suspend fun blockSnifferHost(host: String): UserSettings {
        val clean = host.trim().lowercase(java.util.Locale.ROOT).removePrefix("www.")
        if (clean.isEmpty()) return currentSettings ?: UserSettings()
        return updateSettings { it.copy(browserSnifferBlockedHosts = it.browserSnifferBlockedHosts + clean) }
    }

    suspend fun unblockSnifferHost(host: String): UserSettings {
        val clean = host.trim().lowercase(java.util.Locale.ROOT).removePrefix("www.")
        return updateSettings { it.copy(browserSnifferBlockedHosts = it.browserSnifferBlockedHosts - clean) }
    }

    suspend fun clearBlockedSnifferHosts(): UserSettings =
        updateSettings { it.copy(browserSnifferBlockedHosts = emptySet()) }
}
