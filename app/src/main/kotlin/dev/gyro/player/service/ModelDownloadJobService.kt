package dev.gyro.player.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.AiSubtitleModelManager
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
 * Android 14+ user-initiated data transfer job dedicated to AI subtitle model downloads.
 *
 * Uses its own `JobScheduler` ID and notification ID under the shared Downloads channel so video
 * and model transfers never interfere with each other's lifecycle or constraints.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class ModelDownloadJobService : JobService() {

    @Inject
    lateinit var modelManager: AiSubtitleModelManager

    @Inject
    @Dispatcher(GyroDispatchers.MainImmediate)
    lateinit var mainDispatcher: CoroutineDispatcher

    private lateinit var serviceScope: CoroutineScope
    private var watcher: Job? = null
    private var notificationCollector: Job? = null
    private var activeParams: JobParameters? = null
    private val tracker = DownloadNotificationTracker()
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
        tracker.reset()
        lastNotificationUptimeMs = 0L
        lastLayoutSignature = ""
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        setNotification(
            params,
            DownloadNotifications.MODEL_PROGRESS_NOTIFICATION_ID,
            DownloadNotifications.buildModelProgress(this, emptyList()),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        notificationCollector = serviceScope.launch {
            combine(
                modelManager.modelStates,
                modelManager.translationModelStates,
            ) { asrModels, translationModels ->
                collectModelNotificationItems(asrModels, translationModels)
            }.collectLatest { items -> applyProgress(params, items) }
        }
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
        if (activeParams !== params) return false
        activeParams = null
        watcher?.cancel()
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        notificationCollector?.cancel()
        if (params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP) {
            modelManager.cancelAllDownloads()
        }
        return false
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun applyProgress(
        params: JobParameters,
        items: List<ModelDownloadNotificationItem>,
    ) {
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
            pushNotification(params, active, signature, nowMs)
        } else {
            pendingFlushJob?.cancel()
            val delayMs = (NOTIFICATION_THROTTLE_MS - elapsed).coerceAtLeast(1L)
            pendingFlushJob = serviceScope.launch {
                delay(delayMs)
                if (activeParams === params) {
                    pushNotification(params, active, signature, SystemClock.uptimeMillis())
                }
            }
        }
    }

    private fun pushNotification(
        params: JobParameters,
        active: List<ModelDownloadNotificationItem>,
        signature: String,
        nowMs: Long,
    ) {
        lastNotificationUptimeMs = nowMs
        lastLayoutSignature = signature
        setNotification(
            params,
            DownloadNotifications.MODEL_PROGRESS_NOTIFICATION_ID,
            DownloadNotifications.buildModelProgress(this, active),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        updateEstimatedNetworkBytes(params, remainingBytes(active), 0L)
    }

    private fun remainingBytes(active: List<ModelDownloadNotificationItem>): Long {
        var total = 0L
        for (model in active) {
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
