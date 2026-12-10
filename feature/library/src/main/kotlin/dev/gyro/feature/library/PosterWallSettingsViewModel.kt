package dev.gyro.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 海报墙的 agent 端点。
 *
 * 单独一个 ViewModel 而不是塞进 [FolderDetailViewModel]：详情页也用后者，
 * 而端点只对海报墙有意义，混进去会让详情页无端多一个跟它无关的状态。
 */
@HiltViewModel
class PosterWallSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val remoteEndpoint: StateFlow<String> = settingsRepository.settings
        .map { it.a2uiRemoteEndpoint }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings?.a2uiRemoteEndpoint.orEmpty(),
        )

    /** 空串表示回到本地生成的布局。 */
    fun setRemoteEndpoint(endpoint: String) {
        viewModelScope.launch {
            settingsRepository.setA2uiRemoteEndpoint(endpoint.trim())
        }
    }
}
