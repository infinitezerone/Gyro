package dev.gyro.feature.settings.folders

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.CustomFolderDetail
import dev.gyro.core.model.FolderId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Display name of a hidden record.
 *
 * Prefer the directory name from the library (the wording the user knows); when the folder is gone (deleted, permission revoked, not scanned yet),
 * degrade to a readable form of the identity itself: `ms:` / `legacy:` are already paths, so drop the prefix,
 * while SAF document ids are unreadable and shown as-is.
 */
internal fun hiddenFolderLabel(folderId: FolderId, knownNames: Map<FolderId, String>): String {
    knownNames[folderId]?.takeIf { it.isNotBlank() }?.let { return it }
    val raw = folderId.value
    return when {
        raw.startsWith("ms:") -> raw.removePrefix("ms:")
        raw.startsWith("legacy:") -> raw.removePrefix("legacy:")
        else -> raw
    }
}

/**
 * A hidden record: identity restores it, name only displays it.
 *
 * Storing only the name would hide another same-named folder when hiding `Show1/S1`; conversely storing only
 * identity leaves the settings page unable to show a name.
 */
data class HiddenFolderEntry(
    val folderId: FolderId,
    val label: String,
)

data class ManageableFolderEntry(
    val folderId: FolderId,
    val name: String,
    val pathHint: String?,
    val videoCount: Int,
    val isHidden: Boolean,
)

internal fun folderPathHint(folderId: FolderId): String? {
    val raw = folderId.value
    return when {
        raw.startsWith("ms:bucket:") -> null
        raw.startsWith("ms:") ->
            raw.removePrefix("ms:").trim('/').takeIf { it.isNotBlank() }?.let { "/$it" }
        raw.startsWith("saf:") ->
            raw.removePrefix("saf:").substringAfter(':', "").trim('/').takeIf { it.isNotBlank() }?.let { "/$it" }
        else -> null
    }
}

data class FolderManagementUiState(
    val isLoading: Boolean = false,
    val isAddingFolder: Boolean = false,
    val folders: List<CustomFolderDetail> = emptyList(),
    val hiddenFolders: List<HiddenFolderEntry> = emptyList(),
    val manageableFolders: List<ManageableFolderEntry> = emptyList(),
    val permissionState: MediaPermissionState = MediaPermissionState(),
)

@HiltViewModel
class FolderManagementViewModel @Inject constructor(
    private val customFolderRepository: CustomFolderRepository,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FolderManagementUiState(isLoading = false))
    val uiState: StateFlow<FolderManagementUiState> = combine(
        _uiState,
        mediaRepository.mediaPermission,
    ) { local, permissionState ->
        local.copy(permissionState = permissionState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FolderManagementUiState(
            isLoading = false,
            permissionState = mediaRepository.mediaPermission.value,
        ),
    )
    private var loadJob: Job? = null

    init {
        loadFolders()
        viewModelScope.launch {
            combine(
                settingsRepository.settings.map { it.hiddenFolders }.distinctUntilChanged(),
                mediaRepository.observeFolderSummaries(),
            ) { hidden, summaries ->
                val names = summaries.associate { it.folderId to it.folderName }
                val hiddenEntries = hidden
                    .map { id -> HiddenFolderEntry(folderId = id, label = hiddenFolderLabel(id, names)) }
                    .sortedBy { it.label.lowercase() }
                val manageable = summaries
                    .map { s ->
                        ManageableFolderEntry(
                            folderId = s.folderId,
                            name = s.folderName,
                            pathHint = folderPathHint(s.folderId),
                            videoCount = s.videoCount,
                            isHidden = s.folderId in hidden,
                        )
                    }
                    .sortedBy { it.name.lowercase() }
                hiddenEntries to manageable
            }.collect { (entries, manageable) ->
                _uiState.update { it.copy(hiddenFolders = entries, manageableFolders = manageable) }
            }
        }
    }

    fun loadFolders(forceRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val details = if (forceRefresh) {
                    customFolderRepository.refreshFolderDetails()
                } else {
                    customFolderRepository.getFolderDetails()
                }
                _uiState.update { it.copy(isLoading = false, folders = details) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun refreshMediaLibrary() {
        mediaRepository.requestRefresh()
        loadFolders(forceRefresh = true)
    }

    fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt =
        mediaRepository.beginMediaPermissionRequest(shouldShowRationale, nowElapsedMs)

    fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome =
        mediaRepository.resolveMediaPermissionRequest(attempt, rationaleAfter, nowElapsedMs)

    fun onReturnedFromMediaSettings() {
        mediaRepository.refreshMediaPermission(forceRescanIfGranted = true)
    }

    fun addFolder(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAddingFolder = true) }
            try {
                if (customFolderRepository.addFolder(uri)) {
                    val detail = customFolderRepository.getFolderDetail(uri)
                    if (detail != null) {
                        _uiState.update { state ->
                            state.copy(
                                folders = state.folders.filterNot { it.uriString == detail.uriString } + detail,
                            )
                        }
                    } else {
                        loadFolders(forceRefresh = false)
                    }
                }
            } finally {
                _uiState.update { it.copy(isAddingFolder = false) }
            }
        }
    }

    fun revokeFolder(uri: Uri) {
        val targetUri = uri.toString()
        _uiState.update { state ->
            state.copy(folders = state.folders.filterNot { it.uriString == targetUri })
        }
        viewModelScope.launch {
            customFolderRepository.removeFolder(uri)
        }
    }

    fun unhideFolder(folderId: FolderId) {
        viewModelScope.launch {
            settingsRepository.unhideFolder(folderId)
        }
    }

    fun setFolderHidden(folderId: FolderId, hidden: Boolean) {
        viewModelScope.launch {
            if (hidden) {
                settingsRepository.hideFolder(folderId)
            } else {
                settingsRepository.unhideFolder(folderId)
            }
        }
    }

    fun clearHiddenFolders() {
        viewModelScope.launch {
            settingsRepository.clearHiddenFolders()
        }
    }
}
