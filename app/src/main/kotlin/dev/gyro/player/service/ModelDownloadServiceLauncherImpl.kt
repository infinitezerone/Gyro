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
import dev.gyro.core.data.download.ModelDownloadServiceLauncher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hosts AI subtitle model downloads in their own JobScheduler slot ([JOB_ID]) with
 * `NETWORK_TYPE_ANY`, completely isolated from video offline downloads.
 *
 * Enqueuing a second model while a job is already scheduled/running is a no-op because the
 * running job observes [dev.gyro.core.data.repository.AiSubtitleModelManager] flows directly.
 */
@Singleton
class ModelDownloadServiceLauncherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : ModelDownloadServiceLauncher {

    override fun start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            scheduleUserInitiatedJob()
        } else {
            startLegacyService()
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleUserInitiatedJob() {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        // Never replace an already-pending/running job: doing so cancels the active JobService.
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val jobInfo = JobInfo.Builder(
            JOB_ID,
            ComponentName(context, ModelDownloadJobService::class.java),
        )
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        if (scheduler.schedule(jobInfo) == JobScheduler.RESULT_FAILURE) {
            Log.w(TAG, "Unable to schedule AI model download job; trying fallback service")
            startLegacyService()
        }
    }

    private fun startLegacyService(): Boolean = runCatching {
        ContextCompat.startForegroundService(context, Intent(context, ModelDownloadService::class.java))
    }.onFailure { error ->
        Log.w(TAG, "Unable to start ModelDownloadService fallback", error)
    }.isSuccess

    private companion object {
        const val TAG = "ModelDownloadScheduler"
        const val JOB_ID = 0x4745
    }
}
