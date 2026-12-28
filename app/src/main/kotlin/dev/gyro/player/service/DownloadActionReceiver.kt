package dev.gyro.player.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceTranslationModelId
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
    lateinit var modelManager: AiSubtitleModelManager

    @Inject
    @Dispatcher(GyroDispatchers.IO)
    lateinit var ioDispatcher: CoroutineDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_PAUSE_TASK &&
            action != ACTION_PAUSE_ALL &&
            action != ACTION_RETRY_FAILED &&
            action != ACTION_CANCEL_MODEL &&
            action != ACTION_CANCEL_ALL_MODELS
        ) {
            return
        }
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val modelKind = intent.getStringExtra(EXTRA_MODEL_KIND)
        val modelIdName = intent.getStringExtra(EXTRA_MODEL_ID)
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + ioDispatcher).launch {
            try {
                when (action) {
                    ACTION_PAUSE_TASK -> {
                        if (!taskId.isNullOrBlank()) repository.pause(taskId)
                    }
                    ACTION_CANCEL_MODEL -> {
                        when (modelKind) {
                            MODEL_KIND_ASR -> modelIdName
                                ?.let { name -> OnDeviceAsrModelId.entries.firstOrNull { it.name == name } }
                                ?.let { modelManager.cancelDownload(it) }
                            MODEL_KIND_TRANSLATION -> modelIdName
                                ?.let { name -> OnDeviceTranslationModelId.entries.firstOrNull { it.name == name } }
                                ?.let { modelManager.cancelTranslationDownload(it) }
                        }
                    }
                    ACTION_CANCEL_ALL_MODELS -> {
                        modelManager.cancelAllDownloads()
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
        const val ACTION_CANCEL_MODEL = "dev.gyro.player.action.DOWNLOAD_CANCEL_MODEL"
        const val ACTION_CANCEL_ALL_MODELS = "dev.gyro.player.action.DOWNLOAD_CANCEL_ALL_MODELS"
        const val EXTRA_TASK_ID = "dev.gyro.player.extra.DOWNLOAD_TASK_ID"
        const val EXTRA_MODEL_KIND = "dev.gyro.player.extra.DOWNLOAD_MODEL_KIND"
        const val EXTRA_MODEL_ID = "dev.gyro.player.extra.DOWNLOAD_MODEL_ID"
    }
}
