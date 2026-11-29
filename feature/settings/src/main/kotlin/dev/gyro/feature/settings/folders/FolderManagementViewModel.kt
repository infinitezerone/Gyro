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

data class FolderManagementUiState(
    val isLoading: Boolean = false,
    val folders: List<CustomFolderDetail> = emptyList(),
    val hiddenFolders: List<String> = emptyList(),
    val permissionState: MediaPermissionState = MediaPermissionState(),
)

@HiltViewModel
class FolderManagementViewModel @Inject constructor(
    private val customFolderRepository: CustomFolderRepository,
    private val mediaRepository: MediaRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FolderManagementUiState(isLoading = true))
    val uiState: StateFlow<FolderManagementUiState> = combine(
        _uiState,
        mediaRepository.mediaPermission,
    ) { local, permissionState ->
        local.copy(permissionState = permissionState)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FolderManagementUiState(
            isLoading = true,
            permissionState = mediaRepository.mediaPermission.value,
        ),
    )
    private var loadJob: Job? = null

    init {
        loadFolders()
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.hiddenFolders.sorted() }
                .distinctUntilChanged()
                .collect { hidden ->
                    _uiState.update { it.copy(hiddenFolders = hidden) }
                }
        }
    }

    fun loadFolders() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val details = customFolderRepository.getFolderDetails()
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
        loadFolders()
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
            if (customFolderRepository.addFolder(uri)) {
                loadFolders()
            }
        }
    }

    fun revokeFolder(uri: Uri) {
        viewModelScope.launch {
            customFolderRepository.removeFolder(uri)
            loadFolders()
        }
    }

    fun unhideFolder(folderName: String) {
        viewModelScope.launch {
            settingsRepository.unhideFolder(folderName)
        }
    }

    fun clearHiddenFolders() {
        viewModelScope.launch {
            settingsRepository.clearHiddenFolders()
        }
    }
}
