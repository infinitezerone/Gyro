package dev.gyro.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.ToneMappingAlgorithm
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoScale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    customFolderRepository: CustomFolderRepository,
    private val subtitleFontRepository: SubtitleFontRepository,
) : ViewModel() {
    val settings: StateFlow<UserSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    val customFolderCount: StateFlow<Int> = customFolderRepository.savedFolderUris
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val subtitleFonts: StateFlow<List<SubtitleFont>> = subtitleFontRepository.fonts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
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

    fun setVideoScale(scale: VideoScale) {
        viewModelScope.launch {
            repository.setVideoScale(scale)
        }
    }

    fun setToneMappingAlgorithm(algorithm: ToneMappingAlgorithm) {
        viewModelScope.launch {
            repository.setToneMappingAlgorithm(algorithm)
        }
    }

    fun setInterpolation(enabled: Boolean) {
        viewModelScope.launch {
            repository.setInterpolation(enabled)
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

    fun setSubAssOverride(force: Boolean) {
        viewModelScope.launch {
            repository.setSubAssOverride(
                if (force) SubAssOverrideMode.FORCE else SubAssOverrideMode.RESPECT,
            )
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

    fun setSubtitleBackColor(colorHex: String) {
        viewModelScope.launch {
            repository.setSubtitleBackColor(colorHex)
        }
    }

    fun setDeband(enabled: Boolean) {
        viewModelScope.launch {
            repository.setDeband(enabled)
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
}
