package dev.gyro.feature.downloads

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.util.NetworkMonitor
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.UserSettings
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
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
    val progressByTaskId: Map<String, PlaybackProgress> = emptyMap(),
    val collectionFolderByUri: Map<String, Pair<String, String>> = emptyMap(),
) {
    /** Incomplete work in queue order; includes paused and failed tasks so they can be resumed. */
    val activeTasks: List<DownloadTask>
        get() = tasks.filter { it.status != DownloadStatus.COMPLETED }.sortedBy { it.createdAtMs }

    val completedTasks: List<DownloadTask>
        get() = tasks.filter { it.status == DownloadStatus.COMPLETED }
            .sortedByDescending { it.completedAtMs ?: it.updatedAtMs }

    val watchedCompletedTasks: List<DownloadTask>
        get() = completedTasks.filter { progressByTaskId[it.id]?.isCompleted == true }

    val hasWatchedCompleted: Boolean
        get() = watchedCompletedTasks.isNotEmpty()

    val hasRunningTasks: Boolean
        get() = tasks.any {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
        }

    val hasResumableTasks: Boolean
        get() = tasks.any {
            it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
        }
}

data class DownloadSettingsState(
    val wifiOnly: Boolean = false,
    val autoResume: Boolean = true,
    val maxConcurrentTasks: Int = UserSettings.DEFAULT_DOWNLOAD_MAX_CONCURRENT_TASKS,
    val speedLimitKbps: Int = 0,
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val historyRepository: PlaybackHistoryRepository,
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
    private val networkMonitor: NetworkMonitor,
) : ViewModel() {

    private val speedSamples = mutableMapOf<String, SpeedSample>()

    val scheduleFailures: Flow<Unit> = repository.scheduleFailures

    val isNetworkMetered: StateFlow<Boolean> =
        networkMonitor.isMetered.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            networkMonitor.currentState().isMetered,
        )

    val downloadSettings: StateFlow<DownloadSettingsState> =
        settingsRepository.settings
            .map { settings ->
                DownloadSettingsState(
                    wifiOnly = settings.downloadWifiOnly,
                    autoResume = settings.downloadAutoResume,
                    maxConcurrentTasks = settings.downloadMaxConcurrentTasks,
                    speedLimitKbps = settings.downloadSpeedLimitKbps,
                )
            }
            .distinctUntilChanged()
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                DownloadSettingsState(
                    wifiOnly = settingsRepository.currentSettings?.downloadWifiOnly ?: false,
                    autoResume = settingsRepository.currentSettings?.downloadAutoResume ?: true,
                    maxConcurrentTasks = settingsRepository.currentSettings?.downloadMaxConcurrentTasks
                        ?: UserSettings.DEFAULT_DOWNLOAD_MAX_CONCURRENT_TASKS,
                    speedLimitKbps = settingsRepository.currentSettings?.downloadSpeedLimitKbps ?: 0,
                ),
            )

    fun isNetworkMetered(): Boolean = networkMonitor.currentState().isMetered

    fun setDownloadWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDownloadWifiOnly(enabled)
            repository.onDownloadPolicyChanged()
        }
    }

    fun setDownloadAutoResume(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDownloadAutoResume(enabled)
        }
    }

    fun setDownloadMaxConcurrentTasks(count: Int) {
        viewModelScope.launch {
            settingsRepository.setDownloadMaxConcurrentTasks(count)
            repository.onDownloadPolicyChanged()
        }
    }

    fun setDownloadSpeedLimitKbps(kbps: Int) {
        viewModelScope.launch {
            settingsRepository.setDownloadSpeedLimitKbps(kbps)
        }
    }

    val favoriteFolders: StateFlow<List<FavoriteNode>> =
        favoritesRepository.observeAll()
            .map { nodes -> nodes.filter { it.isFolder } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val availableBytes: StateFlow<Long> =
        repository.observeTasks()
            .map { tasks ->
                val completed = tasks.filter { it.status == DownloadStatus.COMPLETED }
                completed.size to completed.sumOf { it.totalBytes.coerceAtLeast(0L) }
            }
            .distinctUntilChanged()
            .mapLatest { repository.measureAvailableBytes() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val uiState: StateFlow<DownloadsUiState> = combine(
        repository.observeTasks(),
        historyRepository.recentHistory,
        favoritesRepository.observeAll(),
    ) { tasks, history, favoriteNodes ->
        val foldersById = favoriteNodes.filter { it.isFolder }.associateBy { it.id }
        val collectionFolderByUri = buildMap {
            for (node in favoriteNodes) {
                if (node.isFolder) continue
                val parentId = node.parentId ?: continue
                val parent = foldersById[parentId] ?: continue
                put(node.targetUri, parent.id to parent.title)
            }
        }
        DownloadsUiState(
            tasks = tasks,
            speeds = computeSpeeds(tasks),
            progressByTaskId = matchProgress(tasks, history),
            collectionFolderByUri = collectionFolderByUri,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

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

    fun removeWatchedCompleted() {
        removeTasks(uiState.value.watchedCompletedTasks.map { it.id })
    }

    fun exportToPublicDownloads(id: String, onResult: (Result<String>) -> Unit) {
        viewModelScope.launch {
            onResult(repository.exportToPublicDownloads(id))
        }
    }

    /**
     * Adds completed downloads to a collection using their canonical [DownloadTask.remoteUri]
     * so offline copies still play locally and remain valid if cache files are removed later.
     */
    fun addTasksToCollection(
        tasks: List<DownloadTask>,
        folderId: String,
        onDone: (count: Int, folderTitle: String) -> Unit,
    ) {
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            val added = favoritesRepository.addItems(folderId, tasks.map { it.remoteUri to it.fileName })
            val title = favoriteFolders.value.firstOrNull { it.id == folderId }?.title
                ?: favoritesRepository.getNode(folderId)?.title.orEmpty()
            onDone(added, title)
        }
    }

    fun addTasksToNewCollection(
        tasks: List<DownloadTask>,
        folderName: String,
        onDone: (count: Int, folderTitle: String) -> Unit,
    ) {
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            val folder = favoritesRepository.createFolder(null, folderName)
            val added = favoritesRepository.addItems(folder.id, tasks.map { it.remoteUri to it.fileName })
            onDone(added, folder.title)
        }
    }

    private fun matchProgress(
        tasks: List<DownloadTask>,
        history: List<PlaybackProgress>,
    ): Map<String, PlaybackProgress> {
        if (tasks.isEmpty() || history.isEmpty()) return emptyMap()
        val byKey = HashMap<String, PlaybackProgress>(history.size * 2)
        for (record in history) {
            byKey.putIfAbsent(record.uriString, record)
            if (record.identity != record.uriString) {
                byKey.putIfAbsent(record.identity, record)
            }
        }
        val matched = HashMap<String, PlaybackProgress>()
        for (task in tasks) {
            val hit = byKey[task.remoteUri]
                ?: task.localPath?.takeIf { it.isNotBlank() }?.let { local ->
                    byKey[runCatching { Uri.fromFile(File(local)).toString() }.getOrNull()]
                }
            if (hit != null) {
                matched[task.id] = hit
            }
        }
        return matched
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
