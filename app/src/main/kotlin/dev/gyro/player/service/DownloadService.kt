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
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var worker: Job? = null

    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        DownloadNotifications.ensureChannel(this)
        ServiceCompat.startForeground(
            this,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, emptyList()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        serviceScope.launch {
            repository.observeTasks().collectLatest { tasks -> updateNotification(tasks) }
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
        stopSelf()
    }

    private fun startWorker() {
        if (worker?.isActive == true) return
        worker = serviceScope.launch {
            try {
                repository.requeueInterrupted()
                while (isActive) {
                    repository.runPending()
                    if (!repository.hasActiveDownloads()) {
                        delay(200)
                        if (!repository.hasActiveDownloads()) break
                    }
                }
            } finally {
                stopSelf()
            }
        }
    }

    private fun updateNotification(tasks: List<DownloadTask>) {
        val active = tasks.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        if (active.isEmpty()) return
        getSystemService(NotificationManager::class.java)
            ?.notify(DownloadNotifications.NOTIFICATION_ID, DownloadNotifications.build(this, active))
    }
}
