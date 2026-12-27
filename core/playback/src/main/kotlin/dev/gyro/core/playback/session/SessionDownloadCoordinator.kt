package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Pauses the download task that shares the active playback source (same [DownloadTask.remoteUri])
 * and resumes it once playback leaves that source, so mpv and the download engine never pull the
 * same network resource twice. Other downloads keep running.
 *
 * Tasks paused manually are never auto-resumed. A task the user manually resumes while the same
 * source is still playing is respected until playback changes.
 */
internal class SessionDownloadCoordinator(
    private val sessionActive: StateFlow<Boolean>,
    private val currentUri: StateFlow<Uri?>,
    private val downloadRepository: DownloadRepository,
    private val scope: CoroutineScope,
) {
    private data class PlaybackSnapshot(
        val active: Boolean,
        val uri: String?,
        val tasks: List<DownloadTask>,
    )

    private val autoPausedIds = mutableSetOf<String>()
    private val pendingResumeIds = mutableSetOf<String>()
    private val overriddenIds = mutableSetOf<String>()
    private var lastPlayingUri: String? = null

    fun start() {
        scope.launch {
            combine(sessionActive, currentUri, downloadRepository.observeTasks()) { active, uri, tasks ->
                PlaybackSnapshot(active = active, uri = uri?.toString(), tasks = tasks)
            }.collect(::reconcile)
        }
    }

    private suspend fun reconcile(snapshot: PlaybackSnapshot) {
        val playingUri = if (snapshot.active) snapshot.uri?.takeIf { it.isNotBlank() } else null
        val tasksById = snapshot.tasks.associateBy { it.id }

        releaseTasksWhenPlaybackLeft(playingUri, tasksById)
        resumeReleasedTasks(playingUri, tasksById)
        pauseMatchingTasks(playingUri, snapshot.tasks)
    }

    private suspend fun releaseTasksWhenPlaybackLeft(
        playingUri: String?,
        tasksById: Map<String, DownloadTask>,
    ) {
        if (playingUri == null) {
            autoPausedIds.toList().forEach { id ->
                autoPausedIds.remove(id)
                pendingResumeIds.add(id)
            }
            overriddenIds.clear()
            lastPlayingUri = null
            return
        }

        val previous = lastPlayingUri
        if (previous != null && previous != playingUri) {
            autoPausedIds.filter { id -> tasksById[id]?.remoteUri != playingUri }
                .forEach { id ->
                    autoPausedIds.remove(id)
                    pendingResumeIds.add(id)
                }
            overriddenIds.clear()
        }
        lastPlayingUri = playingUri

        val iterator = autoPausedIds.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            val task = tasksById[id]
            if (task == null || task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.FAILED) {
                iterator.remove()
                continue
            }
            if (task.remoteUri != playingUri) {
                iterator.remove()
                pendingResumeIds.add(id)
                continue
            }
            when (task.status) {
                // The user manually resumed this task while the same source is still playing.
                DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> {
                    iterator.remove()
                    overriddenIds.add(id)
                }
                DownloadStatus.PAUSED -> Unit
                else -> iterator.remove()
            }
        }
        overriddenIds.retainAll { id ->
            val task = tasksById[id]
            task != null &&
                task.remoteUri == playingUri &&
                task.status != DownloadStatus.COMPLETED &&
                task.status != DownloadStatus.FAILED
        }
    }

    private suspend fun resumeReleasedTasks(
        playingUri: String?,
        tasksById: Map<String, DownloadTask>,
    ) {
        val iterator = pendingResumeIds.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            val task = tasksById[id]
            if (task == null || task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.FAILED) {
                iterator.remove()
                continue
            }
            val matchesPlaying = playingUri != null && task.remoteUri == playingUri
            when (task.status) {
                DownloadStatus.PAUSED -> {
                    iterator.remove()
                    if (matchesPlaying) {
                        autoPausedIds.add(id)
                    } else {
                        runCatching { downloadRepository.resume(id) }
                    }
                }
                DownloadStatus.QUEUED -> iterator.remove()
                DownloadStatus.DOWNLOADING -> {
                    if (matchesPlaying) {
                        // Playback returned before the in-flight pause settled; keep it paused.
                        iterator.remove()
                        autoPausedIds.add(id)
                    }
                    // Otherwise wait for the pause to land as PAUSED.
                }
                else -> iterator.remove()
            }
        }
    }

    private suspend fun pauseMatchingTasks(playingUri: String?, tasks: List<DownloadTask>) {
        if (playingUri == null) return
        for (task in tasks) {
            if (task.remoteUri != playingUri) continue
            if (task.id in autoPausedIds || task.id in overriddenIds || task.id in pendingResumeIds) continue
            if (task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.DOWNLOADING) {
                autoPausedIds.add(task.id)
                runCatching { downloadRepository.pause(task.id) }
                    .onFailure { autoPausedIds.remove(task.id) }
            }
        }
    }
}
