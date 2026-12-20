package dev.gyro.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask

/** Shared notification channel/builder for the download foreground service and UIDT job. */
internal object DownloadNotifications {

    const val CHANNEL_ID = "offline_downloads"
    const val NOTIFICATION_ID = 0x47A1

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.download_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { setShowBadge(false) }
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, tasks: List<DownloadTask>): Notification {
        val downloading = tasks.firstOrNull { it.status == DownloadStatus.DOWNLOADING }
        val queued = tasks.firstOrNull { it.status == DownloadStatus.QUEUED }
        val pct = downloading?.progressFraction?.let { (it * 100).toInt() }
        val text = when {
            downloading != null && pct != null ->
                context.getString(R.string.download_notification_progress_fmt, downloading.fileName, pct)
            downloading != null -> context.getString(R.string.download_notification_preparing)
            queued != null -> context.getString(R.string.download_notification_queued_fmt, queued.fileName)
            else -> context.getString(R.string.download_notification_preparing)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_arrow_downward)
            .setContentTitle(context.getString(R.string.download_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        launchPendingIntent(context)?.let(builder::setContentIntent)
        if (downloading != null) {
            if (pct != null) {
                builder.setProgress(100, pct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
        }
        return builder.build()
    }

    private fun launchPendingIntent(context: Context): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        intent.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
