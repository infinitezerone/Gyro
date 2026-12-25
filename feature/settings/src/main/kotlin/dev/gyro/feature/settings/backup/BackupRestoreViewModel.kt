package dev.gyro.feature.settings.backup

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.BackupRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.BackupExportOptions
import dev.gyro.core.model.BackupInspection
import dev.gyro.core.model.BackupInvalidPassphraseException
import dev.gyro.core.model.BackupPassphraseRequiredException
import dev.gyro.core.model.BackupWebDavEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface BackupRestoreTarget {
    data class LocalUri(val uri: Uri) : BackupRestoreTarget
    data class WebDavFile(val sourceId: String, val remotePath: String, val name: String) : BackupRestoreTarget
}

enum class RestorePassphraseError {
    REQUIRED,
    INCORRECT,
}

data class PendingRestorePrompt(
    val target: BackupRestoreTarget,
    val inspection: BackupInspection,
    val passphraseInput: String = "",
    val passphraseError: RestorePassphraseError? = null,
)

sealed interface BackupUiNotice {
    data class ExportSuccess(val historyCount: Int, val remoteSourceCount: Int) : BackupUiNotice
    data class WebDavUploadSuccess(val fileName: String) : BackupUiNotice
    data class RestoreSuccess(val skippedSecrets: Boolean) : BackupUiNotice
    data class OperationFailed(val message: String) : BackupUiNotice
}

data class BackupRestoreUiState(
    val includeFonts: Boolean = true,
    val exportPassphrase: String = "",
    val webDavSources: List<RemoteSource> = emptyList(),
    val selectedWebDavSourceId: String? = null,
    val webDavDirectory: String = BackupRepository.DEFAULT_WEBDAV_BACKUP_DIR,
    val webDavBackups: List<BackupWebDavEntry> = emptyList(),
    val isLoadingWebDavList: Boolean = false,
    val isBusy: Boolean = false,
    val pendingRestore: PendingRestorePrompt? = null,
)

@HiltViewModel
class BackupRestoreViewModel @Inject constructor(
    private val backupRepository: BackupRepository,
    remoteSourceRepository: RemoteSourceRepository,
) : ViewModel() {

    val exportPassphraseState: TextFieldState = TextFieldState()
    val webDavDirectoryState: TextFieldState = TextFieldState(BackupRepository.DEFAULT_WEBDAV_BACKUP_DIR)
    val restorePassphraseState: TextFieldState = TextFieldState()

    private val _uiState = MutableStateFlow(BackupRestoreUiState())
    val uiState: StateFlow<BackupRestoreUiState> = _uiState.asStateFlow()

    private val _notices = Channel<BackupUiNotice>(Channel.BUFFERED)
    val notices: Flow<BackupUiNotice> = _notices.receiveAsFlow()

    init {
        viewModelScope.launch {
            snapshotFlow { restorePassphraseState.text.toString() }
                .distinctUntilChanged()
                .collect {
                    _uiState.update { state ->
                        val pending = state.pendingRestore ?: return@update state
                        if (pending.passphraseError == null) state
                        else state.copy(pendingRestore = pending.copy(passphraseError = null))
                    }
                }
        }
        viewModelScope.launch {
            remoteSourceRepository.observeSources().collect { sources ->
                val davSources = sources.filter { it.type == RemoteSourceType.WEBDAV }
                val previousSources = _uiState.value.webDavSources
                val previousId = _uiState.value.selectedWebDavSourceId
                // A WebDAV server added from this screen becomes the active target on return.
                val addedId = davSources.firstOrNull { candidate ->
                    previousSources.none { it.id == candidate.id }
                }?.id
                val resolvedId = addedId
                    ?: davSources.firstOrNull { it.id == previousId }?.id
                    ?: davSources.firstOrNull()?.id
                _uiState.update { state ->
                    state.copy(
                        webDavSources = davSources,
                        selectedWebDavSourceId = resolvedId,
                        webDavBackups = if (resolvedId == previousId) state.webDavBackups else emptyList(),
                    )
                }
                if (resolvedId != null && resolvedId != previousId) {
                    refreshWebDavBackups()
                }
            }
        }
    }

    fun setIncludeFonts(include: Boolean) {
        _uiState.update { it.copy(includeFonts = include) }
    }

    fun setExportPassphrase(passphrase: String) {
        if (exportPassphraseState.text.toString() != passphrase) {
            exportPassphraseState.setTextAndPlaceCursorAtEnd(passphrase)
        }
        _uiState.update { it.copy(exportPassphrase = passphrase) }
    }

    fun selectWebDavSource(sourceId: String) {
        if (_uiState.value.selectedWebDavSourceId == sourceId) return
        _uiState.update { it.copy(selectedWebDavSourceId = sourceId, webDavBackups = emptyList()) }
        refreshWebDavBackups()
    }

    fun setWebDavDirectory(directory: String) {
        if (webDavDirectoryState.text.toString() != directory) {
            webDavDirectoryState.setTextAndPlaceCursorAtEnd(directory)
        }
        _uiState.update { it.copy(webDavDirectory = directory) }
    }

    fun exportToUri(uri: Uri) {
        if (_uiState.value.isBusy) return
        val snapshot = _uiState.value
        val passphrase = exportPassphraseState.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val result = backupRepository.exportToUri(
                uri = uri,
                options = BackupExportOptions(
                    passphrase = passphrase,
                    includeFonts = snapshot.includeFonts,
                ),
            )
            _uiState.update { it.copy(isBusy = false) }
            result.fold(
                onSuccess = { manifest ->
                    _notices.trySend(
                        BackupUiNotice.ExportSuccess(
                            historyCount = manifest.historyCount,
                            remoteSourceCount = manifest.remoteSourceCount,
                        ),
                    )
                },
                onFailure = { err ->
                    _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
                },
            )
        }
    }

    fun inspectLocalUri(uri: Uri) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val result = backupRepository.inspectUri(uri)
            _uiState.update { it.copy(isBusy = false) }
            result.fold(
                onSuccess = { inspection ->
                    restorePassphraseState.clearText()
                    _uiState.update {
                        it.copy(
                            pendingRestore = PendingRestorePrompt(
                                target = BackupRestoreTarget.LocalUri(uri),
                                inspection = inspection,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
                },
            )
        }
    }

    fun refreshWebDavBackups() {
        val sourceId = _uiState.value.selectedWebDavSourceId ?: return
        val dir = webDavDirectoryState.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingWebDavList = true) }
            val result = backupRepository.listWebDavBackups(sourceId = sourceId, remoteDirectory = dir)
            _uiState.update { it.copy(isLoadingWebDavList = false) }
            result.fold(
                onSuccess = { entries ->
                    _uiState.update { it.copy(webDavBackups = entries) }
                },
                onFailure = { err ->
                    _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
                },
            )
        }
    }

    fun uploadToWebDav() {
        if (_uiState.value.isBusy) return
        val snapshot = _uiState.value
        val sourceId = snapshot.selectedWebDavSourceId ?: return
        val dir = webDavDirectoryState.text.toString()
        val passphrase = exportPassphraseState.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val result = backupRepository.uploadBackupToWebDav(
                sourceId = sourceId,
                remoteDirectory = dir,
                options = BackupExportOptions(
                    passphrase = passphrase,
                    includeFonts = snapshot.includeFonts,
                ),
            )
            _uiState.update { it.copy(isBusy = false) }
            result.fold(
                onSuccess = { entry ->
                    _notices.trySend(BackupUiNotice.WebDavUploadSuccess(entry.name))
                    refreshWebDavBackups()
                },
                onFailure = { err ->
                    _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
                },
            )
        }
    }

    fun inspectWebDavBackup(entry: BackupWebDavEntry) {
        if (_uiState.value.isBusy) return
        val sourceId = _uiState.value.selectedWebDavSourceId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val result = backupRepository.inspectWebDavBackup(sourceId = sourceId, remotePath = entry.path)
            _uiState.update { it.copy(isBusy = false) }
            result.fold(
                onSuccess = { inspection ->
                    restorePassphraseState.clearText()
                    _uiState.update {
                        it.copy(
                            pendingRestore = PendingRestorePrompt(
                                target = BackupRestoreTarget.WebDavFile(sourceId, entry.path, entry.name),
                                inspection = inspection,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
                },
            )
        }
    }

    fun setRestorePassphrase(passphrase: String) {
        if (restorePassphraseState.text.toString() != passphrase) {
            restorePassphraseState.setTextAndPlaceCursorAtEnd(passphrase)
        }
        _uiState.update { state ->
            state.copy(
                pendingRestore = state.pendingRestore?.copy(
                    passphraseInput = passphrase,
                    passphraseError = null,
                ),
            )
        }
    }

    fun dismissRestorePrompt() {
        restorePassphraseState.clearText()
        _uiState.update { it.copy(pendingRestore = null) }
    }

    fun confirmRestore(skipSecrets: Boolean = false) {
        val prompt = _uiState.value.pendingRestore ?: return
        if (_uiState.value.isBusy) return
        val passphrase = restorePassphraseState.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val result = when (val target = prompt.target) {
                is BackupRestoreTarget.LocalUri -> backupRepository.restoreFromUri(
                    uri = target.uri,
                    passphrase = passphrase,
                    skipSecrets = skipSecrets,
                )
                is BackupRestoreTarget.WebDavFile -> backupRepository.restoreFromWebDav(
                    sourceId = target.sourceId,
                    remotePath = target.remotePath,
                    passphrase = passphrase,
                    skipSecrets = skipSecrets,
                )
            }
            _uiState.update { it.copy(isBusy = false) }
            result.fold(
                onSuccess = { summary ->
                    restorePassphraseState.clearText()
                    _uiState.update { it.copy(pendingRestore = null) }
                    _notices.trySend(
                        BackupUiNotice.RestoreSuccess(
                            skippedSecrets = summary.skippedSecretsDueToMissingPassphrase,
                        ),
                    )
                },
                onFailure = { err ->
                    handleRestoreFailure(err)
                },
            )
        }
    }

    private fun handleRestoreFailure(err: Throwable) {
        when (err) {
            is BackupPassphraseRequiredException -> {
                _uiState.update { state ->
                    state.copy(
                        pendingRestore = state.pendingRestore?.copy(
                            passphraseError = RestorePassphraseError.REQUIRED,
                        ),
                    )
                }
            }
            is BackupInvalidPassphraseException -> {
                _uiState.update { state ->
                    state.copy(
                        pendingRestore = state.pendingRestore?.copy(
                            passphraseError = RestorePassphraseError.INCORRECT,
                        ),
                    )
                }
            }
            else -> {
                _uiState.update { it.copy(pendingRestore = null) }
                _notices.trySend(BackupUiNotice.OperationFailed(err.message ?: err::class.simpleName.orEmpty()))
            }
        }
    }
}
