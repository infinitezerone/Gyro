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

/** Smoothed transfer rate and estimated remaining time for a running task. */
data class DownloadSpeed(
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
)

data class DownloadsUiState(
    val tasks: List<DownloadTask> = emptyList(),
    val speeds: Map<String, DownloadSpeed> = emptyMap(),
) {
    /** Incomplete work in queue order; includes paused and failed tasks so they can be resumed. */
    val activeTasks: List<DownloadTask>
        get() = tasks.filter { it.status != DownloadStatus.COMPLETED }.sortedBy { it.createdAtMs }

    val completedTasks: List<DownloadTask>
        get() = tasks.filter { it.status == DownloadStatus.COMPLETED }
            .sortedByDescending { it.completedAtMs ?: it.updatedAtMs }

    val hasRunningTasks: Boolean
        get() = tasks.any {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
        }

    val hasResumableTasks: Boolean
        get() = tasks.any {
            it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
        }
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
) : ViewModel() {

    private val speedSamples = mutableMapOf<String, SpeedSample>()

    val uiState: StateFlow<DownloadsUiState> = repository.observeTasks()
        .map { tasks -> DownloadsUiState(tasks = tasks, speeds = computeSpeeds(tasks)) }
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

    fun pauseTasks(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch { ids.forEach { repository.pause(it) } }
    }

    fun resumeTasks(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch { ids.forEach { repository.resume(it) } }
    }

    fun removeTasks(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch { ids.forEach { repository.remove(it) } }
    }

    fun pauseAll() {
        pauseTasks(
            uiState.value.tasks
                .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
                .map { it.id },
        )
    }

    fun resumeAll() {
        resumeTasks(
            uiState.value.tasks
                .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
                .map { it.id },
        )
    }

    fun removeCompleted() {
        removeTasks(
            uiState.value.tasks
                .filter { it.status == DownloadStatus.COMPLETED }
                .map { it.id },
        )
    }

    private fun computeSpeeds(tasks: List<DownloadTask>): Map<String, DownloadSpeed> {
        val now = System.nanoTime()
        val activeIds = HashSet<String>()
        val speeds = mutableMapOf<String, DownloadSpeed>()
        for (task in tasks) {
            if (task.status != DownloadStatus.DOWNLOADING) continue
            activeIds += task.id
            val previous = speedSamples[task.id]
            if (previous == null) {
                speedSamples[task.id] = SpeedSample(task.downloadedBytes, now)
                continue
            }
            val elapsedNanos = now - previous.nanos
            if (elapsedNanos < MIN_SPEED_SAMPLE_NANOS) continue
            speedSamples[task.id] = SpeedSample(task.downloadedBytes, now)
            if (elapsedNanos > MAX_SPEED_SAMPLE_NANOS) continue
            val elapsedSeconds = elapsedNanos / 1_000_000_000.0
            val deltaBytes = (task.downloadedBytes - previous.bytes).coerceAtLeast(0L)
            val bytesPerSecond = (deltaBytes / elapsedSeconds).toLong()
            val remainingBytes = (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
            val eta = if (task.totalBytes > 0L && bytesPerSecond > 0L) {
                remainingBytes / bytesPerSecond
            } else {
                null
            }
            speeds[task.id] = DownloadSpeed(bytesPerSecond, eta)
        }
        speedSamples.keys.retainAll(activeIds)
        return speeds
    }

    private data class SpeedSample(val bytes: Long, val nanos: Long)

    private companion object {
        const val MIN_SPEED_SAMPLE_NANOS = 200_000_000L
        const val MAX_SPEED_SAMPLE_NANOS = 5_000_000_000L
    }
}
