package dev.gyro.feature.remote

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.DiscoverSmbHostsUseCase
import dev.gyro.core.domain.usecase.SaveRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.defaultPort
import dev.gyro.feature.remote.protocol.RemoteAddressParser
import dev.gyro.feature.remote.protocol.RemoteProtocolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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
    /** 协议参数：唯一事实来源，[type] 由其派生，结构上保证类型与协议参数一致。 */
    val params: RemoteSourceParams = RemoteSourceParams.Smb(),
    val name: String = "",
    val host: String = "",
    val port: String = "",
    val username: String = "",
    val passwordState: PasswordInputState = PasswordInputState.Editing(""),
    val isAnonymous: Boolean = false,
) {
    val type: RemoteSourceType
        get() = params.kind

    // 协议特有字段的平铺兼容读取（写入请通过 updateSmbParams / updateWebDavParams）

    /** SMB 共享名；其他协议为空串。 */
    val share: String
        get() = (params as? RemoteSourceParams.Smb)?.share.orEmpty()

    /** WebDAV / OpenList 起始路径；其他协议为空串。 */
    val basePath: String
        get() = (params as? RemoteSourceParams.WebDav)?.basePath
            ?: (params as? RemoteSourceParams.OpenList)?.basePath
            ?: ""

    /** SMB 域/工作组；其他协议为空串。 */
    val domain: String
        get() = (params as? RemoteSourceParams.Smb)?.domain.orEmpty()

    /** WebDAV / OpenList 走 HTTPS；SMB 恒为 false。 */
    val useTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.useTls) ||
            (params is RemoteSourceParams.OpenList && params.useTls)

    /** WebDAV 自定义请求头原文；其他协议恒为空串。 */
    val customHeaders: String
        get() = (params as? RemoteSourceParams.WebDav)?.customHeaders.orEmpty()

    /** WebDAV / OpenList HTTPS 自签名证书时跳过证书校验；SMB 恒为 false。 */
    val allowSelfSignedTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.allowSelfSignedTls) ||
            (params is RemoteSourceParams.OpenList && params.allowSelfSignedTls)

    /** 连接测试与远端可达性依赖的字段签名（排除显示名称 [name]）。 */
    fun connectionSignature(): Any = listOf(
        params,
        host.trim(),
        port.trim(),
        username.trim(),
        passwordState,
        isAnonymous,
    )

    fun toModel(): RemoteSource = RemoteSource(
        id = sourceId.orEmpty(),
        type = type,
        name = name.trim(),
        host = host.trim(),
        port = port.trim().toIntOrNull() ?: type.defaultPort,
        username = if (isAnonymous) "" else username.trim(),
        password = when {
            isAnonymous -> ""
            passwordState is PasswordInputState.Editing -> passwordState.value
            else -> ""
        },
        isAnonymous = isAnonymous,
        params = RemoteProtocolSpec.forType(type).normalizeParams(params),
        createdAtEpochMs = 0L,
        hasPassword = !isAnonymous && when (passwordState) {
            is PasswordInputState.KeepExisting -> true
            is PasswordInputState.Editing -> passwordState.value.isNotEmpty()
        },
    )

    companion object {
        /**
         * 端口留空表示走协议默认值；非空则必须落在 1..65535。
         * `0` 或越界值此前会被原样入库、直到连接时才报难懂的错，故在表单层即时拦截。
         */
        fun isPortValid(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return true
            val port = trimmed.toIntOrNull() ?: return false
            return port in 1..65535
        }

        fun fromModel(source: RemoteSource): RemoteSourceForm = RemoteSourceForm(
            sourceId = source.id,
            params = source.params,
            name = source.name,
            host = source.host,
            port = source.port.toString(),
            username = source.username,
            passwordState = if (!source.isAnonymous && (source.hasPassword || source.password.isNotEmpty())) {
                PasswordInputState.KeepExisting
            } else {
                PasswordInputState.Editing("")
            },
            isAnonymous = source.isAnonymous,
        )
    }
}

/**
 * Compose Form State Holder owning the mutable [TextFieldState] instances for
 * [RemoteSourceEditorViewModel] while keeping [RemoteSourceForm] as an immutable snapshot model.
 */
class RemoteSourceFormFields(initial: RemoteSourceForm = RemoteSourceForm()) {
    val host: TextFieldState = TextFieldState(initial.host)
    val port: TextFieldState = TextFieldState(initial.port)
    val name: TextFieldState = TextFieldState(initial.name)
    val username: TextFieldState = TextFieldState(initial.username)
    val password: TextFieldState = TextFieldState((initial.passwordState as? PasswordInputState.Editing)?.value.orEmpty())
    val basePath: TextFieldState = TextFieldState(initial.basePath)
    val share: TextFieldState = TextFieldState(initial.share)
    val domain: TextFieldState = TextFieldState(initial.domain)
    val customHeaders: TextFieldState = TextFieldState(initial.customHeaders)

    internal data class TextSnapshot(
        val host: String,
        val port: String,
        val name: String,
        val username: String,
        val password: String,
        val basePath: String,
        val share: String,
        val domain: String,
        val customHeaders: String,
    )

    internal fun readTexts(): TextSnapshot = TextSnapshot(
        host = host.text.toString(),
        port = port.text.toString(),
        name = name.text.toString(),
        username = username.text.toString(),
        password = password.text.toString(),
        basePath = basePath.text.toString(),
        share = share.text.toString(),
        domain = domain.text.toString(),
        customHeaders = customHeaders.text.toString(),
    )

    fun applyFrom(form: RemoteSourceForm) {
        sync(host, form.host)
        sync(port, form.port)
        sync(name, form.name)
        sync(username, form.username)
        sync(password, (form.passwordState as? PasswordInputState.Editing)?.value.orEmpty())
        sync(basePath, form.basePath)
        sync(share, form.share)
        sync(domain, form.domain)
        sync(customHeaders, form.customHeaders)
    }

    fun snapshot(base: RemoteSourceForm): RemoteSourceForm {
        val updatedParams = when (val params = base.params) {
            is RemoteSourceParams.Smb -> params.copy(
                share = share.text.toString(),
                domain = domain.text.toString(),
            )
            is RemoteSourceParams.WebDav -> params.copy(
                basePath = basePath.text.toString(),
                customHeaders = customHeaders.text.toString(),
            )
            is RemoteSourceParams.OpenList -> params.copy(
                basePath = basePath.text.toString(),
            )
        }
        val updatedPasswordState = when (base.passwordState) {
            is PasswordInputState.KeepExisting -> PasswordInputState.KeepExisting
            is PasswordInputState.Editing -> PasswordInputState.Editing(password.text.toString())
        }
        return base.copy(
            params = updatedParams,
            name = name.text.toString(),
            host = host.text.toString(),
            port = port.text.toString(),
            username = username.text.toString(),
            passwordState = updatedPasswordState,
        )
    }

    private fun sync(state: TextFieldState, target: String) {
        if (state.text.toString() != target) {
            state.setTextAndPlaceCursorAtEnd(target)
        }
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
    /** 保存的地址与已有服务器相同（type|host|port 命中）时为 true，由确认弹窗决定「仍然保存」或取消。 */
    val pendingDuplicate: Boolean = false,
    /** 保存前自检未通过（自动测试失败或本地网络权限被拒）时为 true，由确认弹窗决定是否仍要保存。 */
    val pendingTestFailure: Boolean = false,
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
    private val remoteSourceRepository: RemoteSourceRepository,
    @Assisted val sourceId: String?,
    @Assisted val initialType: RemoteSourceType? = null,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(
            sourceId: String?,
            initialType: RemoteSourceType?,
        ): RemoteSourceEditorViewModel
    }

    private val _state = MutableStateFlow(
        RemoteSourceEditorUiState(
            form = if (sourceId == null && initialType != null) {
                RemoteSourceForm(
                    params = RemoteSourceParams.defaultFor(initialType),
                    port = initialType.defaultPort.toString(),
                )
            } else {
                RemoteSourceForm()
            },
            isNew = sourceId == null,
        ),
    )
    val state: StateFlow<RemoteSourceEditorUiState> = _state.asStateFlow()
    val fields: RemoteSourceFormFields = RemoteSourceFormFields(_state.value.form)

    private var existingCreatedAtEpochMs: Long = 0L

    init {
        viewModelScope.launch {
            snapshotFlow { fields.readTexts() }
                .distinctUntilChanged()
                .collect { texts ->
                    val currentForm = _state.value.form
                    val looksLikeHostPaste = texts.host != currentForm.host &&
                        texts.host.length - currentForm.host.length > 2
                    if (looksLikeHostPaste) {
                        val parsedForm = RemoteAddressParser.parseHostUrl(
                            fields.snapshot(currentForm),
                            texts.host,
                        )
                        if (parsedForm != null) {
                            _state.update {
                                it.copy(
                                    form = parsedForm,
                                    hasInputError = false,
                                    testSucceeded = false,
                                    testError = null,
                                )
                            }
                            fields.applyFrom(parsedForm)
                            return@collect
                        }
                    }
                    val updated = fields.snapshot(currentForm)
                    if (updated != currentForm) {
                        val connectionChanged = currentForm.connectionSignature() != updated.connectionSignature()
                        _state.update { current ->
                            current.copy(
                                form = updated,
                                hasInputError = false,
                                testSucceeded = if (connectionChanged) false else current.testSucceeded,
                                testError = if (connectionChanged) null else current.testError,
                            )
                        }
                    }
                }
        }
        viewModelScope.launch {
            remoteSourceRepository.observeSources().collect { sources ->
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
                val existing = remoteSourceRepository.observeSources()
                    .first { sources -> sources.any { it.id == sourceId } }
                    .first { it.id == sourceId }
                existingCreatedAtEpochMs = existing.createdAtEpochMs
                val loadedForm = RemoteSourceForm.fromModel(existing)
                _state.update { current ->
                    current.copy(
                        form = loadedForm,
                        isNew = false,
                        canRestoreSavedPassword = !existing.isAnonymous &&
                            (existing.hasPassword || existing.password.isNotEmpty()),
                    )
                }
                fields.applyFrom(loadedForm)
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
        fields.applyFrom(_state.value.form)
    }

    fun beginEditingPassword() {
        updateForm { it.copy(passwordState = PasswordInputState.Editing("")) }
    }

    fun restoreExistingPassword() {
        if (!_state.value.canRestoreSavedPassword) return
        updateForm { it.copy(passwordState = PasswordInputState.KeepExisting) }
    }

    /** 更新 SMB 协议参数；当前非 SMB 时按 SMB 兜底（调用方保证与界面分支一致）。 */
    fun updateSmbParams(transform: (RemoteSourceParams.Smb) -> RemoteSourceParams.Smb) {
        updateForm { form ->
            val current = form.params as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb()
            form.copy(params = transform(current))
        }
    }

    /** 更新 WebDAV 协议参数；当前非 WebDAV 时按 WebDAV 兜底（调用方保证与界面分支一致）。 */
    fun updateWebDavParams(transform: (RemoteSourceParams.WebDav) -> RemoteSourceParams.WebDav) {
        updateForm { form ->
            val current = form.params as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav()
            form.copy(params = transform(current))
        }
    }

    /** 更新 OpenList 协议参数；当前非 OpenList 时按 OpenList 兜底。 */
    fun updateOpenListParams(transform: (RemoteSourceParams.OpenList) -> RemoteSourceParams.OpenList) {
        updateForm { form ->
            val current = form.params as? RemoteSourceParams.OpenList ?: RemoteSourceParams.OpenList()
            form.copy(params = transform(current))
        }
    }

    fun updateUseTls(useTls: Boolean) {
        _state.update { state ->
            val updatedForm = RemoteProtocolSpec.forType(state.form.type)
                .toggleTls(state.form, useTls)
                ?: return@update state
            state.copy(
                form = updatedForm,
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
        fields.applyFrom(_state.value.form)
    }

    /**
     * 若用户在「主机地址」中粘贴完整 URL（一次增量 > 2 字符），立即自动拆分协议、TLS、主机、端口、路径/共享名；
     * 若逐字符手打 `http://...`，则保留完整输入直到测试或保存时再统一拆解，避免输完第一个主机字符就被截断。
     */
    fun updateHostOrParseUrl(raw: String) {
        val currentHost = _state.value.form.host
        val looksLikePaste = raw.length - currentHost.length > 2
        if (looksLikePaste) {
            RemoteAddressParser.parseHostUrl(_state.value.form, raw)?.let { parsedForm ->
                _state.update {
                    it.copy(
                        form = parsedForm,
                        hasInputError = false,
                        testSucceeded = false,
                        testError = null,
                    )
                }
                fields.applyFrom(parsedForm)
                return
            }
        }
        updateForm { it.copy(host = raw) }
    }

    fun applyServerUrl(raw: String): Boolean {
        val parsedForm = RemoteAddressParser.parseHostUrl(_state.value.form, raw) ?: return false
        _state.update {
            it.copy(
                form = parsedForm,
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
        fields.applyFrom(parsedForm)
        return true
    }

    /** 失焦时归一化主机地址：完整 URL 或裸 `host:port(/path)` 统一拆分到各字段。 */
    fun parseHostAddress() {
        normalizeHostInputIfNeeded()
    }

    private fun normalizeHostInputIfNeeded() {
        val latest = fields.snapshot(_state.value.form)
        if (latest != _state.value.form) {
            _state.update { it.copy(form = latest) }
        }
        val parsedForm = RemoteAddressParser.normalizeHostInput(latest) ?: return
        _state.update { it.copy(form = parsedForm) }
        fields.applyFrom(parsedForm)
    }

    companion object {
        /** 识别剪贴板内容是否为合法的远程服务器地址，返回标准化展示文案。 */
        fun extractClipboardServerUrl(raw: String?): String? =
            RemoteAddressParser.extractClipboardServerUrl(raw)
    }

    fun updateType(type: RemoteSourceType) {
        _state.update {
            val currentType = it.form.type
            val port = it.form.port
            // 端口为空或仍是旧协议默认值时才随协议切换，不覆盖用户自定义端口
            val staleDefault = port.isEmpty() || port.toIntOrNull() == currentType.defaultPort
            it.copy(
                form = it.form.copy(
                    // 协议切换即换用新协议的默认参数（协议特有字段不可跨协议复用）
                    params = RemoteSourceParams.defaultFor(type),
                    port = if (staleDefault) type.defaultPort.toString() else port,
                ),
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
        fields.applyFrom(_state.value.form)
    }

    /**
     * 校验并保存；若未填写显示名称则自动使用主机地址兜底，成功时返回保存后的服务器 id。
     *
     * 保存前自检（[force] = false 时）：
     * - 连接测试未通过或从未测试 → 先自动跑一次测试，通过才继续；失败置 [pendingTestFailure]
     *   挂起等待确认，弹窗「仍然保存」以 force = true 重入跳过全部自检（离线配置场景的出口）；
     * - 地址与已有服务器相同 → 置 [pendingDuplicate] 挂起等待确认。
     */
    suspend fun saveAndGetId(force: Boolean = false): String? {
        if (_state.value.isSaving) return null
        normalizeHostInputIfNeeded()
        val rawForm = _state.value.form
        val resolvedName = rawForm.name.trim().ifEmpty { rawForm.host.trim() }
        val form = if (resolvedName != rawForm.name) {
            rawForm.copy(name = resolvedName).also { updated ->
                _state.update { it.copy(form = updated) }
                fields.applyFrom(updated)
            }
        } else {
            rawForm
        }
        if (!validateFormForConnection(form, clearTestFlagsOnError = false)) {
            return null
        }
        if (!force) {
            if (!_state.value.testSucceeded && !runConnectionTest()) {
                _state.update { it.copy(pendingTestFailure = true) }
                return null
            }
            val duplicateId = findDuplicateId(form)
            if (duplicateId != null) {
                _state.update { it.copy(pendingDuplicate = true) }
                return null
            }
        }
        _state.update { it.copy(isSaving = true, pendingDuplicate = false, pendingTestFailure = false) }
        val preservePassword = form.passwordState is PasswordInputState.KeepExisting
        return try {
            saveSource(currentModel(), preserveExistingPassword = preservePassword).id
        } finally {
            _state.update { it.copy(isSaving = false) }
        }
    }

    suspend fun save(): Boolean = saveAndGetId() != null

    /** 本地网络权限被拒等无法发起测试的场景：直接挂起等待「仍然保存」确认。 */
    fun markTestFailurePending() {
        _state.update { it.copy(pendingTestFailure = true) }
    }

    /** 用户在保存确认弹窗（重复地址 / 测试未通过）中选择取消。 */
    fun dismissSaveConfirm() {
        _state.update { it.copy(pendingDuplicate = false, pendingTestFailure = false) }
    }

    /** 按 `type|host|port`（端口空走协议默认值）匹配已保存来源，命中即视为重复地址。 */
    private fun findDuplicateId(form: RemoteSourceForm): String? {
        val resolvedPort = form.port.trim().toIntOrNull() ?: form.type.defaultPort
        return _state.value.savedHostIds[RemoteSourceEditorUiState.hostKey(form.type, form.host, resolvedPort)]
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
        val spec = RemoteProtocolSpec.forType(host.type)
        val targetPort = if (host.port > 0) host.port else spec.defaultPort(host.useTls)
        _state.update { state ->
            val params = spec.applyDiscoveredHost(state.form.params, host.useTls)
            state.copy(
                form = state.form.copy(
                    params = params,
                    name = state.form.name.ifBlank { host.name },
                    host = host.host,
                    port = targetPort.toString(),
                ),
                hasInputError = false,
                testSucceeded = false,
                testError = null,
            )
        }
        fields.applyFrom(_state.value.form)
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
        viewModelScope.launch { runConnectionTest() }
    }

    /**
     * 执行一次连接测试，结果（isTesting / testSucceeded / testError）写入 [state]。
     * 返回是否通过；表单未就绪（缺主机/用户名、端口越界、请求头格式错）同样返回 false 并置
     * [RemoteSourceEditorUiState.hasInputError]。保存流程在未测试时也用它做保存前自检。
     */
    suspend fun runConnectionTest(): Boolean {
        if (_state.value.isTesting) return false
        normalizeHostInputIfNeeded()
        val form = _state.value.form
        if (!validateFormForConnection(form, clearTestFlagsOnError = true)) {
            return false
        }
        val model = currentModel()
        val testedSignature = form.connectionSignature()
        val preservePassword = form.passwordState is PasswordInputState.KeepExisting
        _state.update { it.copy(isTesting = true, testSucceeded = false, testError = null) }
        return try {
            testSource(model, preserveExistingPassword = preservePassword)
            if (_state.value.form.connectionSignature() != testedSignature) {
                _state.update { it.copy(isTesting = false) }
                return false
            }
            _state.update { it.copy(isTesting = false, testSucceeded = true) }
            true
        } catch (ce: CancellationException) {
            _state.update { it.copy(isTesting = false) }
            throw ce
        } catch (t: Throwable) {
            if (_state.value.form.connectionSignature() != testedSignature) {
                _state.update { it.copy(isTesting = false) }
                return false
            }
            val remoteError = (t as? RemoteOperationException)?.error
                ?: RemoteError.Unknown(t.message ?: t.javaClass.simpleName)
            _state.update {
                it.copy(
                    isTesting = false,
                    testSucceeded = false,
                    testError = RemoteTestError.Remote(remoteError),
                )
            }
            false
        }
    }

    private fun validateFormForConnection(
        form: RemoteSourceForm,
        clearTestFlagsOnError: Boolean,
    ): Boolean {
        val connectionValid = form.host.isNotBlank() &&
            (form.isAnonymous || form.username.isNotBlank()) &&
            RemoteSourceForm.isPortValid(form.port)
        if (!connectionValid) {
            _state.update {
                it.copy(
                    hasInputError = true,
                    testSucceeded = if (clearTestFlagsOnError) false else it.testSucceeded,
                    testError = if (clearTestFlagsOnError) null else it.testError,
                )
            }
            return false
        }
        RemoteProtocolSpec.forType(form.type).validateProtocolFields(form)?.let { error ->
            _state.update {
                it.copy(
                    hasInputError = true,
                    testSucceeded = if (clearTestFlagsOnError) false else it.testSucceeded,
                    testError = error,
                )
            }
            return false
        }
        return true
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
