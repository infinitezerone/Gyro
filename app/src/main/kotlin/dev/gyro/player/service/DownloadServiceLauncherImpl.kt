package dev.gyro.player.service

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.util.NetworkMonitor
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Picks the platform runner: Android 14+ user-initiated data transfer job (JobScheduler hosted),
 * Android 13 and below a dataSync foreground service. Both drain the same durable queue.
 */
@Singleton
class DownloadServiceLauncherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val networkMonitor: NetworkMonitor,
    private val modelManagerProvider: Provider<AiSubtitleModelManager>,
) : DownloadServiceLauncher {

    private val _scheduleFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val scheduleFailures: Flow<Unit> = _scheduleFailures.asSharedFlow()

    override fun start() {
        val hasModelDownloads = modelManagerProvider.get().hasActiveDownloads()
        val wifiOnly = !hasModelDownloads && (settingsRepository.currentSettings?.downloadWifiOnly ?: false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            scheduleUserInitiatedJob(wifiOnly = wifiOnly, replaceExisting = hasModelDownloads)
        } else if (!(wifiOnly && networkMonitor.currentState().isMetered)) {
            startLegacyService()
        }
    }

    override fun startUnrestricted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            scheduleUserInitiatedJob(wifiOnly = false, replaceExisting = true)
        } else {
            startLegacyService()
        }
    }

    override fun onPolicyChanged() {
        if (modelManagerProvider.get().hasActiveDownloads()) return
        val wifiOnly = settingsRepository.currentSettings?.downloadWifiOnly ?: false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null || (wifiOnly && networkMonitor.currentState().isMetered)) {
                scheduleUserInitiatedJob(wifiOnly = wifiOnly, replaceExisting = true)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleUserInitiatedJob(wifiOnly: Boolean, replaceExisting: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (!replaceExisting && scheduler.getPendingJob(JOB_ID) != null) return
        val networkType = if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        val jobInfo = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(networkType)
            .build()
        if (scheduler.schedule(jobInfo) == JobScheduler.RESULT_FAILURE) {
            Log.w(TAG, "Unable to schedule user-initiated download job; trying fallback")
            if (!(wifiOnly && networkMonitor.currentState().isMetered) && !startLegacyService()) {
                _scheduleFailures.tryEmit(Unit)
            }
        }
    }

    private fun startLegacyService(): Boolean = runCatching {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }.onFailure { error ->
        Log.w(TAG, "Unable to start DownloadService fallback", error)
    }.isSuccess

    private companion object {
        const val TAG = "DownloadScheduler"
        const val JOB_ID = 0x4744
    }
}
