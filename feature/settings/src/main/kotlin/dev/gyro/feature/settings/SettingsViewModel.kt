package dev.gyro.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.data.repository.AppCacheRepository
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.OnDeviceAiCapabilityProvider
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.aisubtitle.AiSubtitleSessionController
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AppEdition
import dev.gyro.core.model.AudioPassthroughStatus
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.core.model.OnDeviceAiCapability
import dev.gyro.core.model.GamutMappingMode
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    customFolderRepository: CustomFolderRepository,
    mediaRepository: MediaRepository,
    private val subtitleFontRepository: SubtitleFontRepository,
    mpvConfigRepository: MpvConfigRepository,
    engineCoreInfoProvider: EngineCoreInfoProvider,
    private val appCacheRepository: AppCacheRepository,
    private val diagnosticLogRepository: DiagnosticLogRepository,
    private val aiSubtitleController: AiSubtitleSessionController,
    private val onDeviceAiCapabilityProvider: OnDeviceAiCapabilityProvider,
    private val onlineSubtitleRepository: dev.gyro.core.data.repository.OnlineSubtitleRepository,
    appEdition: AppEdition = AppEdition(),
) : ViewModel() {
    val engineCoreInfo: StateFlow<EngineCoreInfo> = engineCoreInfoProvider.engineCoreInfo
    val appVersionName: String = engineCoreInfoProvider.appVersionName
    val aiSubtitlesEnabled: Boolean = appEdition.aiSubtitlesEnabled

    val settings: StateFlow<UserSettings> = repository.settings
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            repository.currentSettings ?: UserSettings(),
        )

    val audioPassthroughStatus: StateFlow<AudioPassthroughStatus> = engineCoreInfoProvider
        .observeAudioPassthroughStatus(settings.map { it.audioPassthrough }.distinctUntilChanged())
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            AudioPassthroughStatus(enabled = (repository.currentSettings ?: UserSettings()).audioPassthrough),
        )

    val customFolderCount: StateFlow<Int?> = customFolderRepository.savedFolderUris
        .map<Set<android.net.Uri>, Int?> { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val mediaPermissionSnapshot: StateFlow<MediaPermissionSnapshot> = mediaRepository.mediaPermission
        .map { it.snapshot }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            mediaRepository.mediaPermission.value.snapshot,
        )

    val subtitleFonts: StateFlow<List<SubtitleFont>> = subtitleFontRepository.fonts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val mpvConfOverriddenKeys: StateFlow<Set<String>> = mpvConfigRepository.parsedOptions
        .map { options ->
            options.keys
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && it !in MpvConfig.PROTECTED_KEYS }
                .toSet()
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _cacheBytes = MutableStateFlow<Long?>(null)
    val cacheBytes: StateFlow<Long?> = _cacheBytes.asStateFlow()

    fun refreshCacheSize() {
        viewModelScope.launch {
            _cacheBytes.value = appCacheRepository.measureCacheBytes()
        }
    }

    fun clearCache(onCleared: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val freed = appCacheRepository.clearCache()
            _cacheBytes.value = appCacheRepository.measureCacheBytes()
            onCleared(freed)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDynamicColor(enabled)
        }
    }

    fun setExpressiveUi(enabled: Boolean) {
        viewModelScope.launch {
            repository.setExpressiveUi(enabled)
        }
    }

    fun setAutoResume(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoResume(enabled)
        }
    }

    fun setAutoPip(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoPip(enabled)
        }
    }

    fun setAmbientMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAmbientMode(enabled)
        }
    }

    fun setDanmakuEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDanmakuEnabled(enabled)
        }
    }

    fun setDanmakuConfig(config: DanmakuConfig) {
        viewModelScope.launch {
            repository.setDanmakuConfig(config)
        }
    }

    fun setPlaybackOrientation(mode: PlaybackOrientation) {
        viewModelScope.launch {
            repository.setPlaybackOrientation(mode)
        }
    }

    fun setBackgroundAudio(enabled: Boolean) {
        viewModelScope.launch {
            repository.setBackgroundAudio(enabled)
        }
    }

    fun setSeekStepSeconds(seconds: Int) {
        viewModelScope.launch {
            repository.setSeekStepSeconds(seconds)
        }
    }

    fun setHdrOutputMode(mode: String) {
        viewModelScope.launch {
            repository.setHdrOutputMode(mode)
        }
    }

    fun setHdrOutputMode(mode: HdrOutputMode) {
        viewModelScope.launch {
            repository.setHdrOutputMode(mode)
        }
    }

    fun setDefaultHwdec(hwdec: String) {
        viewModelScope.launch {
            repository.setDefaultHwdec(hwdec)
        }
    }

    fun setDefaultHwdec(mode: HwdecMode) {
        viewModelScope.launch {
            repository.setDefaultHwdec(mode)
        }
    }

    fun setHighQualityRendering(enabled: Boolean) {
        viewModelScope.launch {
            repository.setHighQualityRendering(enabled)
        }
    }

    fun setToneMappingAlgorithm(algorithm: ToneMappingAlgorithm) {
        viewModelScope.launch {
            repository.setToneMappingAlgorithm(algorithm)
        }
    }

    fun setGamutMappingMode(mode: GamutMappingMode) {
        viewModelScope.launch {
            repository.setGamutMappingMode(mode)
        }
    }

    fun setInverseToneMapping(enabled: Boolean) {
        viewModelScope.launch {
            repository.setInverseToneMapping(enabled)
        }
    }

    fun setInterpolation(enabled: Boolean) {
        viewModelScope.launch {
            repository.setInterpolation(enabled)
        }
    }

    fun setDeinterlace(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDeinterlace(enabled)
        }
    }

    fun setRenderBackend(mode: RenderBackendMode) {
        viewModelScope.launch {
            repository.setRenderBackend(mode)
        }
    }

    fun setVerboseLogging(enabled: Boolean) {
        viewModelScope.launch {
            diagnosticLogRepository.setVerboseLogging(enabled)
        }
    }

    fun setDeveloperOptionsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDeveloperOptionsEnabled(enabled)
        }
    }

    fun resetExperimentalRendering() {
        viewModelScope.launch {
            repository.updateSettings {
                it.copy(
                    renderBackend = RenderBackendMode.GPU.persistedKey,
                    toneMappingAlgorithm = ToneMappingAlgorithm.AUTO.persistedKey,
                    inverseToneMapping = false,
                )
            }
        }
    }

    fun setSubAutoLoad(enabled: Boolean) {
        viewModelScope.launch {
            repository.setSubAutoLoad(enabled)
        }
    }

    fun setAudioPassthrough(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAudioPassthrough(enabled)
        }
    }

    fun setStereoDownmix(enabled: Boolean) {
        viewModelScope.launch {
            repository.setStereoDownmix(enabled)
        }
    }

    fun setAudioNormalizeDownmix(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAudioNormalizeDownmix(enabled)
        }
    }

    fun setEqualizerGains(gainsDb: List<Double>) {
        viewModelScope.launch {
            repository.setEqualizerGains(gainsDb)
        }
    }

    fun setAutoSkipIntroOutro(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoSkipIntroOutro(enabled)
        }
    }

    fun setPreferredAudioLanguages(languages: String) {
        viewModelScope.launch {
            repository.setPreferredAudioLanguages(languages)
        }
    }

    fun setPreferredSubtitleLanguages(languages: String) {
        viewModelScope.launch {
            repository.setPreferredSubtitleLanguages(languages)
        }
    }

    fun setSubtitleScale(scale: Double) {
        viewModelScope.launch {
            repository.setSubtitleScale(scale)
        }
    }

    fun setSubtitlePositionPercent(percent: Long) {
        viewModelScope.launch {
            repository.setSubtitlePositionPercent(percent)
        }
    }

    fun setSubAssOverride(mode: SubAssOverrideMode) {
        viewModelScope.launch {
            repository.setSubAssOverride(mode)
        }
    }

    fun setSubtitleCodepage(codepage: String) {
        viewModelScope.launch {
            repository.setSubtitleCodepage(codepage)
        }
    }

    fun setSubtitleColor(colorHex: String) {
        viewModelScope.launch {
            repository.setSubtitleColor(colorHex)
        }
    }

    fun setSubtitleBorderSize(size: Double) {
        viewModelScope.launch {
            repository.setSubtitleBorderSize(size)
        }
    }

    fun setSubtitleFontFamily(family: String) {
        viewModelScope.launch {
            repository.setSubtitleFontFamily(family)
        }
    }

    fun setSubtitleBackColor(colorHex: String) {
        viewModelScope.launch {
            repository.setSubtitleBackColor(colorHex)
        }
    }

    fun setDebandStrength(strength: DebandStrength) {
        viewModelScope.launch {
            repository.setDebandStrength(strength)
        }
    }

    fun setNightMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.setNightMode(enabled)
        }
    }

    fun setGesturesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setGesturesEnabled(enabled)
        }
    }

    suspend fun importSubtitleFonts(uris: List<Uri>): SubtitleFontImportResult =
        subtitleFontRepository.importFonts(uris)

    suspend fun scanSubtitleFontFolder(treeUri: Uri): SubtitleFontFolderScan =
        subtitleFontRepository.scanFontFolder(treeUri)

    suspend fun importSubtitleFontsFromFolder(treeUri: Uri): SubtitleFontImportResult =
        subtitleFontRepository.importFontsFromFolder(treeUri)

    fun deleteSubtitleFont(fileName: String) {
        viewModelScope.launch {
            subtitleFontRepository.deleteFont(fileName)
        }
    }

    fun clearAllSubtitleFonts() {
        viewModelScope.launch {
            subtitleFontRepository.clearAllFonts()
        }
    }

    fun setSubtitleFontsSortOrder(orderKey: String) {
        viewModelScope.launch {
            repository.setSubtitleFontsSortOrder(orderKey)
        }
    }

    fun setOnlineSubtitleSourceConfig(
        sourceId: OnlineSubtitleSourceId,
        config: OnlineSubtitleSourceConfig,
    ) {
        viewModelScope.launch {
            repository.setOnlineSubtitleSourceConfig(sourceId, config)
        }
    }

    suspend fun testOnlineSubtitleSource(
        sourceId: OnlineSubtitleSourceId,
        apiKey: String,
    ): Result<Unit> = onlineSubtitleRepository.testBuiltInSource(sourceId, apiKey)

    fun upsertCustomOnlineSubtitleSource(source: CustomOnlineSubtitleSource) {
        viewModelScope.launch {
            repository.upsertCustomOnlineSubtitleSource(source)
        }
    }

    fun removeCustomOnlineSubtitleSource(sourceId: String) {
        viewModelScope.launch {
            repository.removeCustomOnlineSubtitleSource(sourceId)
        }
    }

    fun saveSubtitleStylePreset(preset: SubtitleStylePreset) {
        viewModelScope.launch {
            repository.saveSubtitleStylePreset(preset)
        }
    }

    fun deleteSubtitleStylePreset(presetId: String) {
        viewModelScope.launch {
            repository.deleteSubtitleStylePreset(presetId)
        }
    }

    fun applySubtitleStylePreset(preset: SubtitleStylePreset) {
        viewModelScope.launch {
            repository.applySubtitleStylePreset(preset)
        }
    }

    val aiSubtitleModelStates: StateFlow<Map<dev.gyro.core.model.OnDeviceAsrModelId, dev.gyro.core.model.OnDeviceModelInstallState>>
        get() = aiSubtitleController.modelStates

    val aiSubtitleTranslationModelStates: StateFlow<Map<dev.gyro.core.model.OnDeviceTranslationModelId, dev.gyro.core.model.OnDeviceModelInstallState>>
        get() = aiSubtitleController.translationModelStates

    val sileroVadInstalled: StateFlow<Boolean>
        get() = aiSubtitleController.sileroVadInstalled

    private val _onDeviceAiCapability = kotlinx.coroutines.flow.MutableStateFlow(onDeviceAiCapabilityProvider.probe())
    val onDeviceAiCapability: StateFlow<OnDeviceAiCapability> = _onDeviceAiCapability.asStateFlow()

    fun refreshOnDeviceAiCapability() {
        _onDeviceAiCapability.value = onDeviceAiCapabilityProvider.probe()
    }

    fun updateAiSubtitleSettings(transform: (AiSubtitleSettings) -> AiSubtitleSettings) {
        viewModelScope.launch {
            repository.updateAiSubtitleSettings(transform)
        }
    }

    fun downloadAiSubtitleModel(id: dev.gyro.core.model.OnDeviceAsrModelId) {
        aiSubtitleController.enqueueModelDownload(id)
    }

    fun cancelAiSubtitleModelDownload(id: dev.gyro.core.model.OnDeviceAsrModelId) {
        aiSubtitleController.cancelModelDownload(id)
    }

    fun importAiSubtitleModelArchive(
        id: dev.gyro.core.model.OnDeviceAsrModelId,
        streamProvider: () -> java.io.InputStream?,
    ) {
        viewModelScope.launch {
            val stream = streamProvider() ?: return@launch
            val result = aiSubtitleController.importLocalModelArchive(id, stream)
            if (result.isSuccess) {
                repository.updateAiSubtitleSettings { it.copy(localModelId = id) }
            }
            refreshOnDeviceAiCapability()
        }
    }

    fun downloadSileroVad() {
        viewModelScope.launch {
            aiSubtitleController.downloadSileroVad()
        }
    }

    fun deleteAiSubtitleModel(id: dev.gyro.core.model.OnDeviceAsrModelId) {
        viewModelScope.launch {
            aiSubtitleController.deleteModel(id)
            refreshOnDeviceAiCapability()
        }
    }

    fun downloadAiSubtitleTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId) {
        aiSubtitleController.enqueueTranslationModelDownload(id)
    }

    fun cancelAiSubtitleTranslationModelDownload(id: dev.gyro.core.model.OnDeviceTranslationModelId) {
        aiSubtitleController.cancelTranslationModelDownload(id)
    }

    fun importAiSubtitleTranslationModel(
        id: dev.gyro.core.model.OnDeviceTranslationModelId,
        streamProvider: () -> java.io.InputStream?,
    ) {
        viewModelScope.launch {
            val stream = streamProvider() ?: return@launch
            aiSubtitleController.importLocalTranslationModel(id, stream)
            refreshOnDeviceAiCapability()
        }
    }

    fun deleteAiSubtitleTranslationModel(id: dev.gyro.core.model.OnDeviceTranslationModelId) {
        viewModelScope.launch {
            aiSubtitleController.deleteTranslationModel(id)
            refreshOnDeviceAiCapability()
        }
    }

    suspend fun testAiSubtitleConnection(baseUrl: String, apiKey: String): Result<Int> =
        aiSubtitleController.testConnection(baseUrl, apiKey)

    suspend fun testAiSubtitleTranslationConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): Result<Int> = aiSubtitleController.testTranslationConnection(baseUrl, apiKey, model)
}
