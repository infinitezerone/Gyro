package dev.gyro.player.service

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Legacy dataSync foreground service hosting AI subtitle model downloads on Android 13 and below.
 */
@AndroidEntryPoint
class ModelDownloadService : Service() {

    @Inject
    lateinit var modelManager: AiSubtitleModelManager

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var watcher: Job? = null
    private val tracker = DownloadNotificationTracker()
    private var lastNotificationUptimeMs = 0L
    private var lastLayoutSignature: String = ""
    private var pendingFlushJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        tracker.reset()
        lastNotificationUptimeMs = 0L
        lastLayoutSignature = ""
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        DownloadNotifications.ensureChannel(this)
        ServiceCompat.startForeground(
            this,
            DownloadNotifications.MODEL_PROGRESS_NOTIFICATION_ID,
            DownloadNotifications.buildModelProgress(this, emptyList()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        serviceScope.launch {
            combine(
                modelManager.modelStates,
                modelManager.translationModelStates,
            ) { asrModels, translationModels ->
                collectModelNotificationItems(asrModels, translationModels)
            }.collectLatest { items -> updateNotification(items) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startWatcher()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        watcher = null
        serviceScope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        modelManager.cancelAllDownloads()
        stopSelf()
    }

    private fun startWatcher() {
        if (watcher?.isActive == true) return
        watcher = serviceScope.launch {
            try {
                while (isActive) {
                    if (!modelManager.hasActiveDownloads()) {
                        delay(200)
                        if (!modelManager.hasActiveDownloads()) break
                    } else {
                        delay(250)
                    }
                }
            } finally {
                stopSelf()
            }
        }
    }

    private fun updateNotification(items: List<ModelDownloadNotificationItem>) {
        val results = tracker.onModelsUpdated(items)
        DownloadNotifications.notifyModelResults(this, results)
        val active = items.filter { it.isInFlight }
        if (active.isEmpty()) {
            pendingFlushJob?.cancel()
            pendingFlushJob = null
            return
        }
        val signature = "${active.size}:${active.count { it.isExtracting }}"
        val nowMs = SystemClock.uptimeMillis()
        val elapsed = nowMs - lastNotificationUptimeMs
        if (lastNotificationUptimeMs == 0L || signature != lastLayoutSignature || elapsed >= NOTIFICATION_THROTTLE_MS) {
            pendingFlushJob?.cancel()
            pendingFlushJob = null
            pushNotification(active, signature, nowMs)
        } else {
            pendingFlushJob?.cancel()
            val delayMs = (NOTIFICATION_THROTTLE_MS - elapsed).coerceAtLeast(1L)
            pendingFlushJob = serviceScope.launch {
                delay(delayMs)
                pushNotification(active, signature, SystemClock.uptimeMillis())
            }
        }
    }

    private fun pushNotification(
        active: List<ModelDownloadNotificationItem>,
        signature: String,
        nowMs: Long,
    ) {
        lastNotificationUptimeMs = nowMs
        lastLayoutSignature = signature
        getSystemService(NotificationManager::class.java)
            ?.notify(
                DownloadNotifications.MODEL_PROGRESS_NOTIFICATION_ID,
                DownloadNotifications.buildModelProgress(this, active),
            )
    }

    private companion object {
        const val NOTIFICATION_THROTTLE_MS = 400L
    }
}
