package dev.gyro.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hosts the offline-download queue in a dataSync foreground service on every supported API.
 *
 * The service is request-driven: [DownloadRepository.enqueue]/resume start it and it stops itself
 * once no QUEUED/DOWNLOADING task remains. Android 15+ (target 35+) limits background dataSync
 * service time to 6h per 24h; [onTimeout] stops cleanly and the durable task row/files let the
 * next visit resume instead of losing progress.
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
        createNotificationChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(emptyList()),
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
                repository.recoverInterrupted()
                while (isActive) {
                    repository.runPending()
                    if (!repository.hasActiveDownloads()) break
                }
            } finally {
                stopSelf()
            }
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.download_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(tasks: List<DownloadTask>) {
        val active = tasks.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        if (active.isEmpty()) return
        getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildNotification(active))
    }

    private fun buildNotification(tasks: List<DownloadTask>): Notification {
        val downloading = tasks.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
        val queued = tasks.firstOrNull { it.status == DownloadStatus.QUEUED }
        val pct = downloading?.progressFraction?.let { (it * 100).toInt() }
        val text = when {
            downloading != null && pct != null ->
                getString(R.string.download_notification_progress_fmt, downloading.fileName, pct)
            downloading != null -> getString(R.string.download_notification_preparing)
            queued != null -> getString(R.string.download_notification_queued_fmt, queued.fileName)
            else -> getString(R.string.download_notification_preparing)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_arrow_downward)
            .setContentTitle(getString(R.string.download_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        launchPendingIntent()?.let(builder::setContentIntent)
        if (downloading != null) {
            if (pct != null) {
                builder.setProgress(100, pct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
        }
        return builder.build()
    }

    private fun launchPendingIntent(): PendingIntent? {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        intent.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private companion object {
        const val CHANNEL_ID = "offline_downloads"
        const val NOTIFICATION_ID = 0x47A1
    }
}
