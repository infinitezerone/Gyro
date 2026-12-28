package dev.gyro.player.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.OnDeviceModelInstallState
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
    lateinit var modelManager: AiSubtitleModelManager

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var worker: Job? = null
    private var notificationCollector: Job? = null
    private var activeParams: JobParameters? = null
    private val transferTracker = DownloadJobTransferTracker()
    private val notificationTracker = DownloadNotificationTracker()
    private var reportedTransferredBytes = 0L
    private var lastNotificationUptimeMs = 0L
    private var lastLayoutSignature: String = ""
    private var pendingFlushJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        serviceScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        DownloadNotifications.ensureChannel(this)
    }

    override fun onStartJob(params: JobParameters): Boolean {
        if (!params.isUserInitiatedJob) return false
        activeParams = params
        transferTracker.reset()
        notificationTracker.reset()
        reportedTransferredBytes = 0L
        lastNotificationUptimeMs = 0L
        lastLayoutSignature = ""
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        setNotification(
            params,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, emptyList()),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        notificationCollector = serviceScope.launch {
            combine(
                repository.observeTasks(),
                modelManager.modelStates,
                modelManager.translationModelStates,
            ) { tasks, asrModels, translationModels ->
                tasks to collectModelNotificationItems(asrModels, translationModels)
            }.collectLatest { (tasks, models) -> applyProgress(params, tasks, models) }
        }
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
                pendingFlushJob?.cancel()
                pendingFlushJob = null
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
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        notificationCollector?.cancel()
        repository.abortActive()
        modelManager.cancelAllDownloads()
        // Let JobScheduler retry after constraint/thermal stops. A user Task Manager stop kills
        // the process and the system ignores wantsReschedule by design.
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        repository.abortActive()
        super.onDestroy()
    }

    private fun applyProgress(
        params: JobParameters,
        tasks: List<DownloadTask>,
        models: List<ModelDownloadNotificationItem>,
    ) {
        val results = notificationTracker.onTasksUpdated(tasks)
        DownloadNotifications.notifyResults(this, results)
        val modelResults = notificationTracker.onModelsUpdated(models)
        DownloadNotifications.notifyModelResults(this, modelResults)
        val transferred = transferTracker.record(tasks)
        if (transferred > reportedTransferredBytes) {
            reportedTransferredBytes = transferred
            updateTransferredNetworkBytes(params, transferred, 0L)
        }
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
            pushProgressNotification(params, summary, signature, nowMs)
        } else {
            pendingFlushJob?.cancel()
            val delayMs = (NOTIFICATION_THROTTLE_MS - elapsed).coerceAtLeast(1L)
            pendingFlushJob = serviceScope.launch {
                delay(delayMs)
                if (activeParams === params) {
                    pushProgressNotification(params, summary, signature, android.os.SystemClock.uptimeMillis())
                }
            }
        }
    }

    private fun pushProgressNotification(
        params: JobParameters,
        summary: ActiveDownloadNotificationSummary,
        signature: String,
        nowMs: Long,
    ) {
        lastNotificationUptimeMs = nowMs
        lastLayoutSignature = signature
        setNotification(
            params,
            DownloadNotifications.NOTIFICATION_ID,
            DownloadNotifications.build(this, summary),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        updateEstimatedNetworkBytes(params, remainingBytes(summary), 0L)
    }

    private fun remainingBytes(summary: ActiveDownloadNotificationSummary): Long {
        var total = 0L
        for (task in summary.activeTasks) {
            if (task.totalBytes <= 0L) return JobInfo.NETWORK_BYTES_UNKNOWN.toLong()
            total += (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
        }
        for (model in summary.activeModels) {
            val st = model.state as? OnDeviceModelInstallState.Downloading ?: continue
            if (st.totalBytes <= 0L) return JobInfo.NETWORK_BYTES_UNKNOWN.toLong()
            total += (st.totalBytes - st.downloadedBytes).coerceAtLeast(0L)
        }
        return total
    }

    private companion object {
        const val NOTIFICATION_THROTTLE_MS = 400L
    }
}
