package dev.gyro.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DownloadsUiState(
    val tasks: List<DownloadTask> = emptyList(),
) {
    /** Incomplete work in queue order; includes paused and failed tasks so they can be resumed. */
    val activeTasks: List<DownloadTask>
        get() = tasks.filter { it.status != DownloadStatus.COMPLETED }.sortedBy { it.createdAtMs }

    val completedTasks: List<DownloadTask>
        get() = tasks.filter { it.status == DownloadStatus.COMPLETED }
            .sortedByDescending { it.completedAtMs ?: it.updatedAtMs }
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
) : ViewModel() {

    val uiState: StateFlow<DownloadsUiState> = repository.observeTasks()
        .map(::DownloadsUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    init {
        // A process that died mid-transfer leaves DOWNLOADING rows behind. Re-queue them the
        // first time the user visits the download center; the repository starts the service.
        viewModelScope.launch { repository.recoverInterrupted() }
    }

    fun pause(id: String) {
        viewModelScope.launch { repository.pause(id) }
    }

    fun resume(id: String) {
        viewModelScope.launch { repository.resume(id) }
    }

    fun remove(id: String) {
        viewModelScope.launch { repository.remove(id) }
    }
}

