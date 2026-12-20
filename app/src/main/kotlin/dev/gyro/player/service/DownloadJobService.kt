package dev.gyro.player.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import androidx.annotation.RequiresApi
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
 * Android 14+ user-initiated data transfer job: the main download runner on modern devices.
 *
 * Unlike the legacy dataSync foreground service, these jobs are hosted by JobScheduler, are not
 * bound to the 6h/24h dataSync background budget and can show their notification in Task Manager.
 * The same durable queue/partial files back both runners, so a system stop simply means the next
 * onStartJob re-queues stale DOWNLOADING rows and resumes from the file offset.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class DownloadJobService : JobService() {

    @Inject
    lateinit var repository: DownloadRepository

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var worker: Job? = null
    private var notificationCollector: Job? = null
    private var activeParams: JobParameters? = null
    private var reportedTransferredBytes = 0L

    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        DownloadNotifications.ensureChannel(this)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (!params.isUserInitiatedJob) return false
        activeParams = params
        reportedTransferredBytes = 0L
        setNotification(
            params,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, emptyList()),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        notificationCollector = serviceScope.launch {
            repository.observeTasks().collectLatest { tasks -> applyProgress(params, tasks) }
        }
        worker = serviceScope.launch {
            try {
                repository.recoverInterrupted()
                while (isActive) {
                    repository.runPending()
                    if (!repository.hasActiveDownloads()) {
                        delay(200)
                        if (!repository.hasActiveDownloads()) break
                    }
                }
            } finally {
                notificationCollector?.cancel()
                if (activeParams === params) {
                    activeParams = null
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (activeParams === params) activeParams = null
        worker?.cancel()
        notificationCollector?.cancel()
        repository.abortActive()
        // Let JobScheduler retry after constraint/thermal stops. A user Task Manager stop kills
        // the process and the system ignores wantsReschedule by design.
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        repository.abortActive()
        super.onDestroy()
    }

    private fun applyProgress(params: JobParameters, tasks: List<DownloadTask>) {
        val active = tasks.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        if (active.isEmpty()) return
        setNotification(
            params,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, active),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        updateEstimatedNetworkBytes(params, remainingBytes(active), 0L)
        val transferred = tasks.sumOf { it.downloadedBytes }
            .coerceAtLeast(reportedTransferredBytes)
        reportedTransferredBytes = transferred
        updateTransferredNetworkBytes(params, transferred, 0L)
    }

    private fun remainingBytes(active: List<DownloadTask>): Long {
        var total = 0L
        for (task in active) {
            if (task.totalBytes <= 0L) return JobInfo.NETWORK_BYTES_UNKNOWN.toLong()
            total += (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
        }
        return total
    }
}
