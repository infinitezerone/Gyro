package dev.gyro.player.service

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.util.NetworkMonitor
import dev.gyro.core.model.DownloadTask
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hosts the offline-download queue in a dataSync foreground service on Android 13 and below.
 *
 * Android 14+ uses [DownloadJobService] (user-initiated data transfer job) instead. The legacy
 * path is request-driven: enqueue/resume start it and it stops itself once no QUEUED/DOWNLOADING
 * task remains. Android 15+ (target 35+) limits background dataSync service time to 6h per 24h;
 * [onTimeout] stops cleanly and the durable task row/files let the next visit resume.
 */
@AndroidEntryPoint
class DownloadService : Service() {

    @Inject
    lateinit var repository: DownloadRepository

    @Inject
    lateinit var modelManager: AiSubtitleModelManager

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var networkMonitor: NetworkMonitor

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var worker: Job? = null
    private val notificationTracker = DownloadNotificationTracker()
    private var lastNotificationUptimeMs = 0L
    private var lastLayoutSignature: String = ""
    private var pendingFlushJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        notificationTracker.reset()
        lastNotificationUptimeMs = 0L
        lastLayoutSignature = ""
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        DownloadNotifications.ensureChannel(this)
        ServiceCompat.startForeground(
            this,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, emptyList()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        serviceScope.launch {
            combine(
                repository.observeTasks(),
                modelManager.modelStates,
                modelManager.translationModelStates,
            ) { tasks, asrModels, translationModels ->
                tasks to collectModelNotificationItems(asrModels, translationModels)
            }.collectLatest { (tasks, models) -> updateNotification(tasks, models) }
        }
        serviceScope.launch {
            combine(
                networkMonitor.isMetered,
                settingsRepository.settings.map { it.downloadWifiOnly }.distinctUntilChanged(),
            ) { metered, wifiOnly -> wifiOnly && metered }
                .distinctUntilChanged()
                .collect { pausedForMetered ->
                    if (!pausedForMetered && repository.hasActiveDownloads()) {
                        startWorker()
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startWorker()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        worker = null
        serviceScope.cancel()
        repository.abortActive()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Background dataSync budget exhausted: leave the durable task/file in place so the next
        // Downloads-screen visit recovers the queue and resumes from the partial-file offset.
        repository.abortActive()
        modelManager.cancelAllDownloads()
        stopSelf()
    }

    private fun startWorker() {
        if (worker?.isActive == true) return
        worker = serviceScope.launch {
            try {
                repository.requeueInterrupted()
                while (isActive) {
                    if (repository.hasActiveDownloads()) {
                        repository.runPending()
                    }
                    if (!repository.hasActiveDownloads() && !modelManager.hasActiveDownloads()) {
                        delay(200)
                        if (!repository.hasActiveDownloads() && !modelManager.hasActiveDownloads()) break
                    } else if (!repository.hasActiveDownloads()) {
                        delay(200)
                    }
                }
            } finally {
                stopSelf()
            }
        }
    }

    private fun updateNotification(
        tasks: List<DownloadTask>,
        models: List<ModelDownloadNotificationItem>,
    ) {
        val results = notificationTracker.onTasksUpdated(tasks)
        DownloadNotifications.notifyResults(this, results)
        val modelResults = notificationTracker.onModelsUpdated(models)
        DownloadNotifications.notifyModelResults(this, modelResults)
        val summary = notificationTracker.summarizeActive(tasks, models)
        if (summary.totalActiveCount == 0) {
            pendingFlushJob?.cancel()
            pendingFlushJob = null
            return
        }
        val signature = "${summary.downloadingCount}:${summary.queuedCount}:${summary.activeModels.size}:${summary.activeModels.count { it.isExtracting }}"
        val nowMs = android.os.SystemClock.uptimeMillis()
        val elapsed = nowMs - lastNotificationUptimeMs
        if (lastNotificationUptimeMs == 0L || signature != lastLayoutSignature || elapsed >= NOTIFICATION_THROTTLE_MS) {
            pendingFlushJob?.cancel()
            pendingFlushJob = null
            pushProgressNotification(summary, signature, nowMs)
        } else {
            pendingFlushJob?.cancel()
            val delayMs = (NOTIFICATION_THROTTLE_MS - elapsed).coerceAtLeast(1L)
            pendingFlushJob = serviceScope.launch {
                delay(delayMs)
                pushProgressNotification(summary, signature, android.os.SystemClock.uptimeMillis())
            }
        }
    }

    private fun pushProgressNotification(
        summary: ActiveDownloadNotificationSummary,
        signature: String,
        nowMs: Long,
    ) {
        lastNotificationUptimeMs = nowMs
        lastLayoutSignature = signature
        getSystemService(NotificationManager::class.java)
            ?.notify(DownloadNotifications.NOTIFICATION_ID, DownloadNotifications.build(this, summary))
    }

    private companion object {
        const val NOTIFICATION_THROTTLE_MS = 400L
    }
}
