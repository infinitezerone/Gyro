package dev.gyro.feature.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.DiscoverSmbHostsUseCase
import dev.gyro.core.domain.usecase.SaveRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteSourceHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteSourceForm(
    val sourceId: String? = null,
    val type: RemoteSourceType = RemoteSourceType.SMB,
    val name: String = "",
    val host: String = "",
    val port: String = "",
    val share: String = "",
    val basePath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val isAnonymous: Boolean = false,
    val useTls: Boolean = false,
    val allowSelfSignedTls: Boolean = false,
    /** WebDAV 专用：自定义请求头原文（每行 `Name: value`）。 */
    val customHeaders: String = "",
) {
    fun toModel(): RemoteSource = RemoteSource(
        id = sourceId.orEmpty(),
        type = type,
        name = name.trim(),
        host = host.trim(),
        port = port.trim().toIntOrNull() ?: defaultPort(type),
        share = share.trim(),
        basePath = basePath.trim(),
        username = if (isAnonymous) "" else username.trim(),
        password = if (isAnonymous) "" else password,
        domain = domain.trim(),
        isAnonymous = isAnonymous,
        useTls = useTls,
        allowSelfSignedTls = allowSelfSignedTls,
        customHeaders = customHeaders,
        createdAtEpochMs = 0L,
    )

    companion object {
        fun defaultPort(type: RemoteSourceType): Int = when (type) {
            RemoteSourceType.SMB -> 445
            RemoteSourceType.WEBDAV -> 80
        }

        fun fromModel(source: RemoteSource, maskedPassword: Boolean = false): RemoteSourceForm = RemoteSourceForm(
            sourceId = source.id,
            type = source.type,
            name = source.name,
            host = source.host,
            port = source.port.toString(),
            share = source.share,
            basePath = source.basePath,
            username = source.username,
            password = if (maskedPassword) "" else source.password,
            domain = source.domain,
            isAnonymous = source.isAnonymous,
            useTls = source.useTls,
            allowSelfSignedTls = source.allowSelfSignedTls,
            customHeaders = source.customHeaders,
        )
    }
}

data class RemoteSourceEditorUiState(
    val form: RemoteSourceForm = RemoteSourceForm(),
    val isNew: Boolean = true,
    val isTesting: Boolean = false,
    val testSucceeded: Boolean = false,
    val testError: String? = null,
    val hasInputError: Boolean = false,
    val isDiscoveringSmb: Boolean = false,
    val discoveredSmbHosts: List<DiscoveredSmbHost> = emptyList(),
    val smbDiscoveryEmpty: Boolean = false,
    val smbDiscoveryError: String? = null,
)

@HiltViewModel(assistedFactory = RemoteSourceEditorViewModel.Factory::class)
class RemoteSourceEditorViewModel @AssistedInject constructor(
    private val saveSource: SaveRemoteSourceUseCase,
    private val deleteSource: DeleteRemoteSourceUseCase,
    private val testSource: TestRemoteSourceUseCase,
    private val discoverSmbHostsUseCase: DiscoverSmbHostsUseCase,
    private val observeSources: dev.gyro.core.domain.usecase.ObserveRemoteSourcesUseCase,
    @Assisted val sourceId: String?,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(sourceId: String?): RemoteSourceEditorViewModel
    }

    private val _state = MutableStateFlow(RemoteSourceEditorUiState(isNew = sourceId == null))
    val state: StateFlow<RemoteSourceEditorUiState> = _state.asStateFlow()

    private var existingPassword: String = ""
    private var existingCreatedAtEpochMs: Long = 0L

    init {
        if (sourceId != null) {
            viewModelScope.launch {
                val existing = observeSources()
                    .first { sources -> sources.any { it.id == sourceId } }
                    .first { it.id == sourceId }
                existingPassword = existing.password
                existingCreatedAtEpochMs = existing.createdAtEpochMs
                _state.update {
                    RemoteSourceEditorUiState(
                        form = RemoteSourceForm.fromModel(existing, maskedPassword = true),
                        isNew = false,
                    )
                }
            }
        }
    }

    fun updateForm(transform: (RemoteSourceForm) -> RemoteSourceForm) {
        _state.update { it.copy(form = transform(it.form), hasInputError = false) }
    }

    fun updateType(type: RemoteSourceType) {
        if (type != RemoteSourceType.SMB) {
            smbDiscoveryJob?.cancel()
            _state.update { it.copy(isDiscoveringSmb = false) }
        }
        _state.update {
            val port = it.form.port
            val staleDefault = port.isEmpty() ||
                port.toIntOrNull() == RemoteSourceForm.defaultPort(
                    if (type == RemoteSourceType.SMB) RemoteSourceType.WEBDAV else RemoteSourceType.SMB
                )
            it.copy(
                form = it.form.copy(
                    type = type,
                    port = if (staleDefault) RemoteSourceForm.defaultPort(type).toString() else port,
                ),
                testSucceeded = false,
                testError = null,
            )
        }
    }

    /** 校验并保存；表单不完整时置位 [RemoteSourceEditorUiState.hasInputError]。 */
    suspend fun save(): Boolean {
        val form = _state.value.form
        val valid = form.name.isNotBlank() && form.host.isNotBlank() &&
            (form.isAnonymous || form.username.isNotBlank())
        if (!valid) {
            _state.update { it.copy(hasInputError = true) }
            return false
        }
        // 自定义请求头校验（格式 / 逗号）：错误信息进 testError 展示在测试连接同一位置。
        RemoteSourceHeaders.validate(form.customHeaders)?.let { error ->
            _state.update { it.copy(hasInputError = true, testError = error.name) }
            return false
        }
        saveSource(currentModel())
        return true
    }

    suspend fun delete() {
        val id = _state.value.form.sourceId ?: return
        deleteSource(id)
    }

    private var smbDiscoveryJob: Job? = null

    fun discoverSmbHosts() {
        if (_state.value.isDiscoveringSmb) return
        smbDiscoveryJob?.cancel()
        _state.update {
            it.copy(
                isDiscoveringSmb = true,
                discoveredSmbHosts = emptyList(),
                smbDiscoveryEmpty = false,
                smbDiscoveryError = null,
            )
        }
        smbDiscoveryJob = viewModelScope.launch {
            try {
                discoverSmbHostsUseCase()
                    .collect { hosts ->
                        _state.update {
                            it.copy(
                                discoveredSmbHosts = hosts,
                                smbDiscoveryEmpty = false,
                            )
                        }
                    }
                _state.update {
                    it.copy(
                        isDiscoveringSmb = false,
                        smbDiscoveryEmpty = it.discoveredSmbHosts.isEmpty(),
                        smbDiscoveryError = null,
                    )
                }
            } catch (_: CancellationException) {
                _state.update { it.copy(isDiscoveringSmb = false) }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isDiscoveringSmb = false,
                        smbDiscoveryError = t.message ?: t.javaClass.simpleName,
                    )
                }
            }
        }
    }

    fun onSmbDiscoveryError(message: String) {
        smbDiscoveryJob?.cancel()
        _state.update {
            it.copy(isDiscoveringSmb = false, smbDiscoveryError = message)
        }
    }

    fun applyDiscoveredSmbHost(host: DiscoveredSmbHost) {
        smbDiscoveryJob?.cancel()
        _state.update { it.copy(isDiscoveringSmb = false) }
        val targetPort = if (host.port > 0) host.port else 445
        _state.update { state ->
            state.copy(
                form = state.form.copy(
                    name = state.form.name.ifBlank { host.name },
                    host = host.host,
                    port = targetPort.toString(),
                ),
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
    }

    fun onTestError(message: String) {
        _state.update {
            it.copy(isTesting = false, testSucceeded = false, testError = message)
        }
    }

    fun testConnection() {
        val model = currentModel()
        viewModelScope.launch {
            _state.update { it.copy(isTesting = true, testSucceeded = false, testError = null) }
            try {
                testSource(model)
                _state.update { it.copy(isTesting = false, testSucceeded = true) }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(isTesting = false, testSucceeded = false, testError = t.message ?: t.javaClass.simpleName)
                }
            }
        }
    }

    private fun currentModel(): RemoteSource {
        val currentState = _state.value
        val model = currentState.form.toModel()
        return if (!currentState.isNew) {
            model.copy(
                password = if (!model.isAnonymous && model.password.isEmpty()) existingPassword else model.password,
                createdAtEpochMs = if (model.createdAtEpochMs == 0L) existingCreatedAtEpochMs else model.createdAtEpochMs,
            )
        } else {
            model
        }
    }
}
