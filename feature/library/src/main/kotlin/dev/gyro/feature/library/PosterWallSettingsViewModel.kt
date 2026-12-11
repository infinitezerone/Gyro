package dev.gyro.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.a2ui.agent.PosterWallAgentClient
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 海报墙的版式与 agent 端点。
 *
 * 单独一个 ViewModel 而不是塞进 [FolderDetailViewModel]：详情页也用后者，
 * 而版式与端点只对海报墙有意义，混进去会让详情页无端多两个跟它无关的状态。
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

    /** 版式 agent 端点；空串表示不显示"用一句话生成版式"。 */
    val agentEndpoint: StateFlow<String> = settingsRepository.settings
        .map { it.posterWallAgentEndpoint }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings?.posterWallAgentEndpoint.orEmpty(),
        )

    /**
     * 当前生效的版式。没存过就是出厂版式 —— 用 `?:` 而不是把默认值写进设置，
     * 这样"从没改过"和"手动改回默认"在数据上仍然可区分。
     */
    val layout: StateFlow<PosterWallLayout> = settingsRepository.settings
        .map { it.posterWallLayout ?: PosterWallLayout.Default }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings?.posterWallLayout
                ?: PosterWallLayout.Default,
        )

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _generationError = MutableStateFlow<String?>(null)
    val generationError: StateFlow<String?> = _generationError.asStateFlow()

    /** 空串表示回到本地生成的布局。 */
    fun setRemoteEndpoint(endpoint: String) {
        viewModelScope.launch {
            settingsRepository.setA2uiRemoteEndpoint(endpoint.trim())
        }
    }

    fun setAgentEndpoint(endpoint: String) {
        viewModelScope.launch {
            settingsRepository.setPosterWallAgentEndpoint(endpoint)
        }
    }

    /** 传 null 表示恢复出厂版式。 */
    fun setLayout(layout: PosterWallLayout?) {
        viewModelScope.launch {
            settingsRepository.setPosterWallLayout(layout)
        }
    }

    /**
     * 向 agent 要一份版式。
     *
     * 返回 null 表示失败，原因放在 [generationError] —— 失败时调用方保持当前版式不动，
     * 而不是把墙清空：生成是"锦上添花"，不该让原本能看的墙消失。
     */
    suspend fun generateLayout(query: String, items: List<VideoMediaItem>): PosterWallLayout? {
        val endpoint = agentEndpoint.value
        if (endpoint.isBlank()) {
            _generationError.value = "还没有配置版式 agent 端点"
            return null
        }
        _generating.value = true
        _generationError.value = null
        return try {
            PosterWallAgentClient.generate(endpoint, query, items)
        } catch (error: Exception) {
            _generationError.value = error.message ?: "生成失败"
            null
        } finally {
            _generating.value = false
        }
    }

    fun clearGenerationError() {
        _generationError.value = null
    }
}
