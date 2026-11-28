package dev.gyro.feature.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.DiscoverSmbHostsUseCase
import dev.gyro.core.domain.usecase.ObserveRemoteSourcesUseCase
import dev.gyro.core.domain.usecase.SaveRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface PasswordInputState {
    /** 保持服务端已存储的原密码（UI 展示固定长度掩码，不可直接拼接修改）。 */
    data object KeepExisting : PasswordInputState

    /** 用户处于主动输入态（新建服务器或点击修改后录入新密码；空字符串代表真无密码）。 */
    data class Editing(val value: String = "") : PasswordInputState
}

sealed interface RemoteTestError {
    data class HeaderFormat(val error: RemoteSourceHeaders.HeaderError) : RemoteTestError
    data class Remote(val error: RemoteError) : RemoteTestError
    data class PermissionDenied(val message: String) : RemoteTestError
}

data class RemoteSourceForm(
    val sourceId: String? = null,
    val type: RemoteSourceType = RemoteSourceType.SMB,
    val name: String = "",
    val host: String = "",
    val port: String = "",
    val share: String = "",
    val basePath: String = "",
    val username: String = "",
    val passwordState: PasswordInputState = PasswordInputState.Editing(""),
    val domain: String = "",
    val isAnonymous: Boolean = false,
    val useTls: Boolean = false,
    val allowSelfSignedTls: Boolean = false,
    /** WebDAV 专用：自定义请求头原文（每行 `Name: value`）。 */
    val customHeaders: String = "",
) {
    /** 连接测试与远端可达性依赖的字段签名（排除显示名称 [name]）。 */
    fun connectionSignature(): Any = listOf(
        type,
        host.trim(),
        port.trim(),
        share.trim(),
        basePath.trim(),
        username.trim(),
        passwordState,
        domain.trim(),
        isAnonymous,
        useTls,
        allowSelfSignedTls,
        customHeaders,
    )

    fun toModel(): RemoteSource = RemoteSource(
        id = sourceId.orEmpty(),
        type = type,
        name = name.trim(),
        host = host.trim(),
        port = port.trim().toIntOrNull() ?: defaultPort(type),
        share = share.trim(),
        basePath = basePath.trim(),
        username = if (isAnonymous) "" else username.trim(),
        password = when {
            isAnonymous -> ""
            passwordState is PasswordInputState.Editing -> passwordState.value
            else -> ""
        },
        domain = domain.trim(),
        isAnonymous = isAnonymous,
        useTls = useTls,
        allowSelfSignedTls = allowSelfSignedTls,
        customHeaders = customHeaders,
        createdAtEpochMs = 0L,
        hasPassword = !isAnonymous && when (passwordState) {
            is PasswordInputState.KeepExisting -> true
            is PasswordInputState.Editing -> passwordState.value.isNotEmpty()
        },
    )

    companion object {
        fun defaultPort(type: RemoteSourceType): Int = when (type) {
            RemoteSourceType.SMB -> 445
            RemoteSourceType.WEBDAV -> 80
        }

        fun fromModel(source: RemoteSource): RemoteSourceForm = RemoteSourceForm(
            sourceId = source.id,
            type = source.type,
            name = source.name,
            host = source.host,
            port = source.port.toString(),
            share = source.share,
            basePath = source.basePath,
            username = source.username,
            passwordState = if (!source.isAnonymous && (source.hasPassword || source.password.isNotEmpty())) {
                PasswordInputState.KeepExisting
            } else {
                PasswordInputState.Editing("")
            },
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
    val canRestoreSavedPassword: Boolean = false,
    val isSaving: Boolean = false,
    val isTesting: Boolean = false,
    val testSucceeded: Boolean = false,
    val testError: RemoteTestError? = null,
    val hasInputError: Boolean = false,
    val isDiscoveringSmb: Boolean = false,
    val discoveredSmbHosts: List<DiscoveredSmbHost> = emptyList(),
    val smbDiscoveryEmpty: Boolean = false,
    val smbDiscoveryError: String? = null,
    /** 已保存来源的 `type|host|port -> sourceId` 映射，便于扫描列表中直接跳转已添加设备。 */
    val savedHostIds: Map<String, String> = emptyMap(),
) {
    companion object {
        fun hostKey(type: RemoteSourceType, host: String, port: Int): String =
            "${type.name}|${host.trim().lowercase()}|$port"
    }
}

@HiltViewModel(assistedFactory = RemoteSourceEditorViewModel.Factory::class)
class RemoteSourceEditorViewModel @AssistedInject constructor(
    private val saveSource: SaveRemoteSourceUseCase,
    private val deleteSource: DeleteRemoteSourceUseCase,
    private val testSource: TestRemoteSourceUseCase,
    private val discoverSmbHostsUseCase: DiscoverSmbHostsUseCase,
    private val observeSources: ObserveRemoteSourcesUseCase,
    @Assisted val sourceId: String?,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(sourceId: String?): RemoteSourceEditorViewModel
    }

    private val _state = MutableStateFlow(RemoteSourceEditorUiState(isNew = sourceId == null))
    val state: StateFlow<RemoteSourceEditorUiState> = _state.asStateFlow()

    private var existingCreatedAtEpochMs: Long = 0L

    init {
        viewModelScope.launch {
            observeSources().collect { sources ->
                val hostIds = sources
                    .filter { it.id != sourceId }
                    .associate { source ->
                        RemoteSourceEditorUiState.hostKey(source.type, source.host, source.port) to source.id
                    }
                _state.update { it.copy(savedHostIds = hostIds) }
            }
        }
        if (sourceId != null) {
            viewModelScope.launch {
                val existing = observeSources()
                    .first { sources -> sources.any { it.id == sourceId } }
                    .first { it.id == sourceId }
                existingCreatedAtEpochMs = existing.createdAtEpochMs
                _state.update { current ->
                    current.copy(
                        form = RemoteSourceForm.fromModel(existing),
                        isNew = false,
                        canRestoreSavedPassword = !existing.isAnonymous &&
                            (existing.hasPassword || existing.password.isNotEmpty()),
                    )
                }
            }
        }
    }

    fun updateForm(transform: (RemoteSourceForm) -> RemoteSourceForm) {
        _state.update { current ->
            val updated = transform(current.form)
            val connectionChanged = current.form.connectionSignature() != updated.connectionSignature()
            current.copy(
                form = updated,
                hasInputError = false,
                testSucceeded = if (connectionChanged) false else current.testSucceeded,
                testError = if (connectionChanged) null else current.testError,
            )
        }
    }

    fun beginEditingPassword() {
        updateForm { it.copy(passwordState = PasswordInputState.Editing("")) }
    }

    fun restoreExistingPassword() {
        if (!_state.value.canRestoreSavedPassword) return
        updateForm { it.copy(passwordState = PasswordInputState.KeepExisting) }
    }

    fun updateUseTls(useTls: Boolean) {
        _state.update { state ->
            val currentPort = state.form.port.trim()
            val shouldSwapDefaultPort = currentPort.isEmpty() || currentPort == "80" || currentPort == "443"
            state.copy(
                form = state.form.copy(
                    useTls = useTls,
                    port = if (shouldSwapDefaultPort) {
                        if (useTls) "443" else "80"
                    } else {
                        state.form.port
                    },
                ),
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
    }

    /**
     * 若用户在「主机地址」中粘贴完整 URL（一次增量 > 2 字符），立即自动拆分协议、TLS、主机、端口、路径/共享名；
     * 若逐字符手打 `http://...`，则保留完整输入直到测试或保存时再统一拆解，避免输完第一个主机字符就被截断。
     */
    fun updateHostOrParseUrl(raw: String) {
        val currentHost = _state.value.form.host
        val looksLikePaste = raw.length - currentHost.length > 2
        if (looksLikePaste) {
            tryParseHostUrl(_state.value.form, raw)?.let { parsedForm ->
                _state.update {
                    it.copy(
                        form = parsedForm,
                        hasInputError = false,
                        testSucceeded = false,
                        testError = null,
                    )
                }
                return
            }
        }
        updateForm { it.copy(host = raw) }
    }

    fun applyServerUrl(raw: String): Boolean {
        val parsedForm = tryParseHostUrl(_state.value.form, raw) ?: return false
        _state.update {
            it.copy(
                form = parsedForm,
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
        return true
    }

    private fun normalizeHostUrlIfNeeded() {
        val currentForm = _state.value.form
        if ("://" !in currentForm.host) return
        val parsedForm = tryParseHostUrl(currentForm, currentForm.host) ?: return
        _state.update { it.copy(form = parsedForm) }
    }

    private fun tryParseHostUrl(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if ("://" !in trimmed) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val parsedHost = parsed.host?.takeIf { it.isNotBlank() } ?: return null
        val (parsedUsername, parsedPassword) = parseUserInfo(parsed.rawUserInfo)
        val hasCredential = parsedUsername != null
        val appliedForm = when (scheme) {
            "smb" -> {
                val portStr = if (parsed.port > 0) parsed.port.toString() else "445"
                val firstShare = parsed.path
                    ?.split('/')
                    ?.firstOrNull { it.isNotBlank() }
                    .orEmpty()
                form.copy(
                    type = RemoteSourceType.SMB,
                    name = form.name.ifBlank { parsedHost },
                    host = parsedHost,
                    port = portStr,
                    share = firstShare.ifEmpty { form.share },
                )
            }
            "http", "https", "dav", "davs", "webdav", "webdavs" -> {
                val tls = scheme in setOf("https", "davs", "webdavs")
                val defaultPort = if (tls) 443 else 80
                val portStr = (if (parsed.port > 0) parsed.port else defaultPort).toString()
                val path = parsed.path?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
                form.copy(
                    type = RemoteSourceType.WEBDAV,
                    name = form.name.ifBlank { parsedHost },
                    host = parsedHost,
                    port = portStr,
                    basePath = path.ifEmpty { form.basePath },
                    useTls = tls,
                )
            }
            else -> return null
        }
        return if (hasCredential) {
            appliedForm.copy(
                isAnonymous = false,
                username = parsedUsername,
                passwordState = parsedPassword?.let { PasswordInputState.Editing(it) } ?: appliedForm.passwordState,
            )
        } else {
            appliedForm
        }
    }

    private fun parseUserInfo(rawUserInfo: String?): Pair<String?, String?> {
        if (rawUserInfo.isNullOrBlank()) return null to null
        val colonIdx = rawUserInfo.indexOf(':')
        val rawUser = if (colonIdx >= 0) rawUserInfo.substring(0, colonIdx) else rawUserInfo
        val rawPass = if (colonIdx >= 0) rawUserInfo.substring(colonIdx + 1) else null
        val decodedUser = decodeUriPart(rawUser).takeIf { it.isNotBlank() } ?: return null to null
        val decodedPass = rawPass?.let(::decodeUriPart)
        return decodedUser to decodedPass
    }

    private fun decodeUriPart(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)

    companion object {
        private val SUPPORTED_SERVER_SCHEMES = setOf(
            "smb", "http", "https", "dav", "davs", "webdav", "webdavs",
        )

        /** 识别剪贴板内容是否为合法的远程服务器地址，返回标准化展示文案。 */
        fun extractClipboardServerUrl(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || "\n" in trimmed || "\r" in trimmed || "://" !in trimmed) return null
            val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = parsed.scheme?.lowercase() ?: return null
            if (scheme !in SUPPORTED_SERVER_SCHEMES) return null
            if (parsed.host.isNullOrBlank()) return null
            return trimmed
        }
    }

    fun updateType(type: RemoteSourceType) {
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
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
    }

    /** 校验并保存；若未填写显示名称则自动使用主机地址兜底，成功时返回保存后的服务器 id。 */
    suspend fun saveAndGetId(): String? {
        if (_state.value.isSaving) return null
        normalizeHostUrlIfNeeded()
        val rawForm = _state.value.form
        val resolvedName = rawForm.name.trim().ifEmpty { rawForm.host.trim() }
        val form = if (resolvedName != rawForm.name) {
            rawForm.copy(name = resolvedName).also { updated ->
                _state.update { it.copy(form = updated) }
            }
        } else {
            rawForm
        }
        val valid = form.host.isNotBlank() && (form.isAnonymous || form.username.isNotBlank())
        if (!valid) {
            _state.update { it.copy(hasInputError = true) }
            return null
        }
        // 自定义请求头校验（格式 / 逗号）：错误信息进 testError 展示在测试连接同一位置。
        RemoteSourceHeaders.validate(form.customHeaders)?.let { error ->
            _state.update {
                it.copy(
                    hasInputError = true,
                    testError = RemoteTestError.HeaderFormat(error),
                )
            }
            return null
        }
        _state.update { it.copy(isSaving = true) }
        val preservePassword = form.passwordState is PasswordInputState.KeepExisting
        return try {
            saveSource(currentModel(), preserveExistingPassword = preservePassword).id
        } finally {
            _state.update { it.copy(isSaving = false) }
        }
    }

    suspend fun save(): Boolean = saveAndGetId() != null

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
        val fallbackPort = when (host.type) {
            RemoteSourceType.SMB -> 445
            RemoteSourceType.WEBDAV -> if (host.useTls) 443 else 80
        }
        val targetPort = if (host.port > 0) host.port else fallbackPort
        _state.update { state ->
            state.copy(
                form = state.form.copy(
                    type = host.type,
                    name = state.form.name.ifBlank { host.name },
                    host = host.host,
                    port = targetPort.toString(),
                    useTls = if (host.type == RemoteSourceType.WEBDAV) host.useTls else state.form.useTls,
                ),
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
    }

    fun onTestError(message: String) {
        _state.update {
            it.copy(
                isTesting = false,
                testSucceeded = false,
                testError = RemoteTestError.PermissionDenied(message),
            )
        }
    }

    fun testConnection() {
        if (_state.value.isTesting) return
        normalizeHostUrlIfNeeded()
        val form = _state.value.form
        val connectionValid = form.host.isNotBlank() && (form.isAnonymous || form.username.isNotBlank())
        if (!connectionValid) {
            _state.update { it.copy(hasInputError = true, testSucceeded = false, testError = null) }
            return
        }
        RemoteSourceHeaders.validate(form.customHeaders)?.let { error ->
            _state.update {
                it.copy(
                    hasInputError = true,
                    testSucceeded = false,
                    testError = RemoteTestError.HeaderFormat(error),
                )
            }
            return
        }
        val model = currentModel()
        val preservePassword = form.passwordState is PasswordInputState.KeepExisting
        viewModelScope.launch {
            _state.update { it.copy(isTesting = true, testSucceeded = false, testError = null) }
            try {
                testSource(model, preserveExistingPassword = preservePassword)
                _state.update { it.copy(isTesting = false, testSucceeded = true) }
            } catch (ce: CancellationException) {
                _state.update { it.copy(isTesting = false) }
                throw ce
            } catch (t: Throwable) {
                val remoteError = (t as? RemoteOperationException)?.error
                    ?: RemoteError.Unknown(t.message ?: t.javaClass.simpleName)
                _state.update {
                    it.copy(
                        isTesting = false,
                        testSucceeded = false,
                        testError = RemoteTestError.Remote(remoteError),
                    )
                }
            }
        }
    }

    private fun currentModel(): RemoteSource {
        val currentState = _state.value
        val model = currentState.form.toModel()
        return if (!currentState.isNew) {
            model.copy(
                createdAtEpochMs = if (model.createdAtEpochMs == 0L) existingCreatedAtEpochMs else model.createdAtEpochMs,
            )
        } else {
            model
        }
    }
}
