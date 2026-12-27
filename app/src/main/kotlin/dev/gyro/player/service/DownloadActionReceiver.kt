package dev.gyro.player.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadStatus
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Handles Pause / Pause All / Retry Failed actions tapped from download notifications.
 */
@AndroidEntryPoint
class DownloadActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: DownloadRepository

    @Inject
    @Dispatcher(GyroDispatchers.IO)
    lateinit var ioDispatcher: CoroutineDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_PAUSE_TASK &&
            action != ACTION_PAUSE_ALL &&
            action != ACTION_RETRY_FAILED
        ) {
            return
        }
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + ioDispatcher).launch {
            try {
                when (action) {
                    ACTION_PAUSE_TASK -> {
                        if (!taskId.isNullOrBlank()) repository.pause(taskId)
                    }
                    ACTION_PAUSE_ALL -> {
                        val activeIds = repository.observeTasks().first()
                            .filter {
                                it.status == DownloadStatus.DOWNLOADING ||
                                    it.status == DownloadStatus.QUEUED
                            }
                            .map { it.id }
                        activeIds.forEach { repository.pause(it) }
                    }
                    ACTION_RETRY_FAILED -> {
                        val failedIds = repository.observeTasks().first()
                            .filter { it.status == DownloadStatus.FAILED }
                            .map { it.id }
                        failedIds.forEach { repository.resume(it) }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_PAUSE_TASK = "dev.gyro.player.action.DOWNLOAD_PAUSE_TASK"
        const val ACTION_PAUSE_ALL = "dev.gyro.player.action.DOWNLOAD_PAUSE_ALL"
        const val ACTION_RETRY_FAILED = "dev.gyro.player.action.DOWNLOAD_RETRY_FAILED"
        const val EXTRA_TASK_ID = "dev.gyro.player.extra.DOWNLOAD_TASK_ID"
    }
}
