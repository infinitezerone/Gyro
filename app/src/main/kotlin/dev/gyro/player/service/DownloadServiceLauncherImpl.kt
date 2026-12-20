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
import dev.gyro.core.data.download.DownloadServiceLauncher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Picks the platform runner: Android 14+ user-initiated data transfer job (JobScheduler hosted),
 * Android 13 and below a dataSync foreground service. Both drain the same durable queue.
 */
@Singleton
class DownloadServiceLauncherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DownloadServiceLauncher {

    override fun start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            scheduleUserInitiatedJob()
        } else {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleUserInitiatedJob() {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val jobInfo = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        if (scheduler.schedule(jobInfo) == JobScheduler.RESULT_FAILURE) {
            Log.w(TAG, "Unable to schedule user-initiated download job")
        }
    }

    private companion object {
        const val TAG = "DownloadScheduler"
        const val JOB_ID = 0x4744
    }
}
