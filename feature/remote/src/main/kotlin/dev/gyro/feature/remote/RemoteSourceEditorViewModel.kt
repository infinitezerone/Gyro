package dev.gyro.feature.remote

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
        params = when (val p = params) {
            is RemoteSourceParams.Smb -> p.copy(share = p.share.trim(), domain = p.domain.trim())
            is RemoteSourceParams.WebDav -> p.copy(basePath = p.basePath.trim())
            is RemoteSourceParams.OpenList -> p.copy(basePath = p.basePath.trim())
        },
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
            val currentPort = state.form.port.trim()
            val updatedForm = when (val p = state.form.params) {
                is RemoteSourceParams.WebDav -> {
                    val swap = currentPort.isEmpty() || currentPort == "80" || currentPort == "443"
                    state.form.copy(
                        params = p.copy(useTls = useTls),
                        port = if (swap) (if (useTls) "443" else "80") else state.form.port,
                    )
                }
                is RemoteSourceParams.OpenList -> {
                    val swap = currentPort.isEmpty() || currentPort == "5244" || currentPort == "443"
                    state.form.copy(
                        params = p.copy(useTls = useTls),
                        port = if (swap) (if (useTls) "443" else "5244") else state.form.port,
                    )
                }
                else -> return@update state
            }
            state.copy(
                form = updatedForm,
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

    /** 失焦时归一化主机地址：完整 URL 或裸 `host:port(/path)` 统一拆分到各字段。 */
    fun parseHostAddress() {
        normalizeHostInputIfNeeded()
    }

    private fun normalizeHostInputIfNeeded() {
        val currentForm = _state.value.form
        if (currentForm.host.isBlank()) return
        val parsedForm = tryParseHostUrl(currentForm, currentForm.host)
            ?: tryParseBareAddress(currentForm, currentForm.host)
            ?: return
        _state.update { it.copy(form = parsedForm) }
    }

    /**
     * 解析不带协议头的裸地址：`host:port`、`host:port/path`、`host/path`、`[IPv6]:port`、UNC `\\NAS\share`。
     * 保守策略：结构无法确认为合法地址（如 `fe80::1`、`host:abc`）时返回 null，表单保持原样，不误拆输入。
     */
    private fun tryParseBareAddress(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || "://" in trimmed) return null
        // 反斜杠归一（Windows UNC 复制与手输混合），并剥离 UNC 的前导双斜杠。
        val unified = trimmed.replace('\\', '/')
        val noLeadingSlashes = unified.removePrefix("//")
        if (noLeadingSlashes.isEmpty()) return null
        val slashIdx = noLeadingSlashes.indexOf('/')
        val address = if (slashIdx >= 0) noLeadingSlashes.substring(0, slashIdx) else noLeadingSlashes
        val pathPart = if (slashIdx >= 0) noLeadingSlashes.substring(slashIdx) else ""
        if (address.isEmpty()) return null
        val (hostPart, portPart) = when {
            address.startsWith("[") -> {
                val end = address.indexOf(']')
                if (end < 0) return null
                val ipv6 = address.substring(1, end)
                if (ipv6.isBlank()) return null
                val rest = address.substring(end + 1)
                when {
                    rest.isEmpty() -> ipv6 to null
                    rest.startsWith(":") -> {
                        val port = rest.substring(1)
                        if (!isBarePort(port)) return null
                        ipv6 to port
                    }
                    else -> return null
                }
            }
            else -> {
                val colonIdx = address.indexOf(':')
                if (colonIdx < 0) {
                    address to null
                } else {
                    val port = address.substring(colonIdx + 1)
                    // 冒号后不是合法端口时整体不拆（保护 `fe80::1` 等未加括号的 IPv6）
                    if (!isBarePort(port)) return null
                    address.substring(0, colonIdx) to port
                }
            }
        }
        if (hostPart.isBlank() || hostPart.any { it.isWhitespace() }) return null
        // 地址显式带端口时才覆盖，不冲掉用户手填端口。
        val appliedForm = form.copy(
            host = hostPart,
            port = portPart ?: form.port,
        )
        return when (val current = form.params) {
            is RemoteSourceParams.Smb -> {
                val share = pathPart.split('/')
                    .firstOrNull { it.isNotBlank() }
                if (share != null) appliedForm.copy(params = current.copy(share = share)) else appliedForm
            }
            is RemoteSourceParams.WebDav -> {
                val basePath = pathPart.trimEnd('/')
                if (basePath.isNotBlank()) {
                    appliedForm.copy(params = current.copy(basePath = basePath))
                } else {
                    appliedForm
                }
            }
            is RemoteSourceParams.OpenList -> {
                val basePath = pathPart.trimEnd('/')
                if (basePath.isNotBlank()) {
                    appliedForm.copy(params = current.copy(basePath = basePath))
                } else {
                    appliedForm
                }
            }
        }
    }

    private fun isBarePort(value: String): Boolean =
        value.isNotEmpty() && value.all(Char::isDigit) && value.toIntOrNull() in 1..65535

    private fun tryParseHostUrl(form: RemoteSourceForm, raw: String): RemoteSourceForm? {
        val trimmed = raw.trim()
        if ("://" !in trimmed) return null
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val parsedHost = parsed.host?.takeIf { it.isNotBlank() } ?: return null
        val (parsedUsername, parsedPassword) = parseUserInfo(parsed.rawUserInfo)
        val hasCredential = parsedUsername != null
        val (defaultPort, nextParams) = resolveParsedServerParams(form, parsed, scheme) ?: return null
        val portStr = (if (parsed.port > 0) parsed.port else defaultPort).toString()
        return form.copy(
            params = nextParams,
            name = form.name.ifBlank { parsedHost },
            host = parsedHost,
            port = portStr,
            isAnonymous = if (hasCredential) false else form.isAnonymous,
            username = parsedUsername ?: form.username,
            passwordState = if (hasCredential && parsedPassword != null) {
                PasswordInputState.Editing(parsedPassword)
            } else {
                form.passwordState
            },
        )
    }

    private fun resolveParsedServerParams(
        form: RemoteSourceForm,
        parsed: URI,
        scheme: String,
    ): Pair<Int, RemoteSourceParams>? = when (scheme) {
        "smb" -> {
            val firstShare = parsed.path
                ?.split('/')
                ?.firstOrNull { it.isNotBlank() }
                .orEmpty()
            val smbParams = (form.params as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb())
                .copy(share = firstShare.ifEmpty { form.share })
            445 to smbParams
        }
        in HTTP_LIKE_SCHEMES -> {
            val tls = scheme in TLS_HTTP_SCHEMES
            val keepOpenList = form.type == RemoteSourceType.OPENLIST && scheme in OPENLIST_HTTP_SCHEMES
            val defaultHttpPort = if (tls) 443 else if (keepOpenList) 5244 else 80
            val path = parsed.path?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
            val httpParams = if (keepOpenList) {
                (form.params as? RemoteSourceParams.OpenList ?: RemoteSourceParams.OpenList())
                    .copy(basePath = path.ifEmpty { form.basePath }, useTls = tls)
            } else {
                (form.params as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav())
                    .copy(basePath = path.ifEmpty { form.basePath }, useTls = tls)
            }
            defaultHttpPort to httpParams
        }
        else -> null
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
        private val TLS_HTTP_SCHEMES = setOf("https", "davs", "webdavs")
        private val OPENLIST_HTTP_SCHEMES = setOf("http", "https")
        private val HTTP_LIKE_SCHEMES = setOf("http", "https", "dav", "davs", "webdav", "webdavs")
        private val SUPPORTED_SERVER_SCHEMES = setOf("smb") + HTTP_LIKE_SCHEMES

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
            }
        } else {
            rawForm
        }
        val valid = form.host.isNotBlank() &&
            (form.isAnonymous || form.username.isNotBlank()) &&
            RemoteSourceForm.isPortValid(form.port)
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
        val fallbackPort = when (host.type) {
            RemoteSourceType.SMB -> 445
            RemoteSourceType.WEBDAV -> if (host.useTls) 443 else 80
            RemoteSourceType.OPENLIST -> if (host.useTls) 443 else 5244
        }
        val targetPort = if (host.port > 0) host.port else fallbackPort
        _state.update { state ->
            val params = when (host.type) {
                RemoteSourceType.SMB ->
                    state.form.params as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb()
                RemoteSourceType.WEBDAV ->
                    (state.form.params as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav())
                        .copy(useTls = host.useTls)
                RemoteSourceType.OPENLIST ->
                    (state.form.params as? RemoteSourceParams.OpenList ?: RemoteSourceParams.OpenList())
                        .copy(useTls = host.useTls)
            }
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
        val connectionValid = form.host.isNotBlank() &&
            (form.isAnonymous || form.username.isNotBlank()) &&
            RemoteSourceForm.isPortValid(form.port)
        if (!connectionValid) {
            _state.update { it.copy(hasInputError = true, testSucceeded = false, testError = null) }
            return false
        }
        RemoteSourceHeaders.validate(form.customHeaders)?.let { error ->
            _state.update {
                it.copy(
                    hasInputError = true,
                    testSucceeded = false,
                    testError = RemoteTestError.HeaderFormat(error),
                )
            }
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
