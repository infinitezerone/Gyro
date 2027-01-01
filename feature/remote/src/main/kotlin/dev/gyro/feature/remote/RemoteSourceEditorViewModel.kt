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
    /** Keeps the server's stored original password (the UI shows a fixed-length mask that cannot be concatenated into). */
    data object KeepExisting : PasswordInputState

    /** The user is actively typing (new server, or entering a new password after tapping edit; empty string really means no password). */
    data class Editing(val value: String = "") : PasswordInputState
}

sealed interface RemoteTestError {
    data class HeaderFormat(val error: RemoteSourceHeaders.HeaderError) : RemoteTestError
    data class Remote(val error: RemoteError) : RemoteTestError
    data class PermissionDenied(val message: String) : RemoteTestError
}

data class RemoteSourceForm(
    val sourceId: String? = null,
    /** Protocol parameters: the single source of truth; [type] is derived from it, structurally keeping type and params consistent. */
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

    // Flat compatibility reads for protocol-specific fields (write via updateSmbParams / updateWebDavParams)

    /** SMB share name; empty string for other protocols. */
    val share: String
        get() = (params as? RemoteSourceParams.Smb)?.share.orEmpty()

    /** WebDAV / OpenList starting path; empty string for other protocols. */
    val basePath: String
        get() = (params as? RemoteSourceParams.WebDav)?.basePath
            ?: (params as? RemoteSourceParams.OpenList)?.basePath
            ?: ""

    /** SMB domain/workgroup; empty string for other protocols. */
    val domain: String
        get() = (params as? RemoteSourceParams.Smb)?.domain.orEmpty()

    /** WebDAV / OpenList use HTTPS; always false for SMB. */
    val useTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.useTls) ||
            (params is RemoteSourceParams.OpenList && params.useTls)

    /** Raw WebDAV custom request headers; always empty for other protocols. */
    val customHeaders: String
        get() = (params as? RemoteSourceParams.WebDav)?.customHeaders.orEmpty()

    /** Skip certificate validation for self-signed HTTPS on WebDAV / OpenList; always false for SMB. */
    val allowSelfSignedTls: Boolean
        get() = (params is RemoteSourceParams.WebDav && params.allowSelfSignedTls) ||
            (params is RemoteSourceParams.OpenList && params.allowSelfSignedTls)

    /** Signature of the fields connection tests and remote reachability depend on (excluding the display name [name]). */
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
         * An empty port means the protocol default; a non-empty one must be within 1..65535.
         * `0` or out-of-range values were previously stored verbatim and only failed later at connect time with cryptic errors, so they are rejected right in the form.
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
    /** True when the saved address equals an existing server (type|host|port match); the confirmation dialog decides 'Save anyway' or cancel. */
    val pendingDuplicate: Boolean = false,
    /** True when the pre-save self-check fails (automatic test failed or local network permission denied); the confirmation dialog decides whether to save anyway. */
    val pendingTestFailure: Boolean = false,
    val isDiscoveringSmb: Boolean = false,
    val discoveredSmbHosts: List<DiscoveredSmbHost> = emptyList(),
    val smbDiscoveryEmpty: Boolean = false,
    val smbDiscoveryError: String? = null,
    /** `type|host|port -> sourceId` map of saved sources, so the scan list can jump straight to already-added devices. */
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

    /** Updates SMB protocol params; falls back to SMB when the current type is not SMB (callers keep this consistent with the UI branch). */
    fun updateSmbParams(transform: (RemoteSourceParams.Smb) -> RemoteSourceParams.Smb) {
        updateForm { form ->
            val current = form.params as? RemoteSourceParams.Smb ?: RemoteSourceParams.Smb()
            form.copy(params = transform(current))
        }
    }

    /** Updates WebDAV protocol params; falls back to WebDAV when the current type is not WebDAV (callers keep this consistent with the UI branch). */
    fun updateWebDavParams(transform: (RemoteSourceParams.WebDav) -> RemoteSourceParams.WebDav) {
        updateForm { form ->
            val current = form.params as? RemoteSourceParams.WebDav ?: RemoteSourceParams.WebDav()
            form.copy(params = transform(current))
        }
    }

    /** Updates OpenList protocol params; falls back to OpenList when the current type is not OpenList. */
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
     * If the user pastes a full URL into 'host address' (a single change > 2 chars), immediately split scheme, TLS, host, port and path/share name;
     * a typed `http://...` character by character keeps the full input until test or save, avoiding truncation after the first host character.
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

    /** Normalizes the host field on blur: a full URL or bare `host:port(/path)` is split into the individual fields. */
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
        /** Detects whether clipboard content is a valid remote server address and returns normalized display text. */
        fun extractClipboardServerUrl(raw: String?): String? =
            RemoteAddressParser.extractClipboardServerUrl(raw)
    }

    fun updateType(type: RemoteSourceType) {
        _state.update {
            val currentType = it.form.type
            val port = it.form.port
            // Only switch the port when it is empty or still the previous protocol's default; never overwrite a user-defined port
            val staleDefault = port.isEmpty() || port.toIntOrNull() == currentType.defaultPort
            it.copy(
                form = it.form.copy(
                    // Switching protocol swaps in the new protocol's default params (protocol-specific fields cannot be reused across protocols)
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
     * Validates and saves; an empty display name falls back to the host address; returns the saved server id on success.
     *
     * Pre-save self-check (when [force] = false):
     * - connection test failed or never run -> run one test first and continue only on pass; on failure set [pendingTestFailure]
     *   and suspend for confirmation; the 'save anyway' dialog re-enters with force = true skipping all checks (the offline setup exit);
     * - address duplicates an existing server -> set [pendingDuplicate] and suspend for confirmation.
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

    /** Scenarios where no test can run, such as local network permission denied: suspend directly and wait for the 'save anyway' confirmation. */
    fun markTestFailurePending() {
        _state.update { it.copy(pendingTestFailure = true) }
    }

    /** User cancels in the save confirmation dialog (duplicate address / failed test). */
    fun dismissSaveConfirm() {
        _state.update { it.copy(pendingDuplicate = false, pendingTestFailure = false) }
    }

    /** Matches a saved source by `type|host|port` (empty port uses the protocol default); a hit counts as a duplicate address. */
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
     * Runs one connection test and writes the result (isTesting / testSucceeded / testError) into [state].
     * Returns whether it passed; an incomplete form (missing host/username, port out of range, malformed headers) also returns false and sets
     * [RemoteSourceEditorUiState.hasInputError]. The save flow reuses it for pre-save self-check when untested.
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
