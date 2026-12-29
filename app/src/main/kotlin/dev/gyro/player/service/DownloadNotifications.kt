package dev.gyro.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.platform.formatDownloadErrorMessage
import dev.gyro.core.designsystem.component.platform.hasNotificationPermission
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.player.MainActivity
import java.util.Locale

/** Shared notification channels/builders for the download foreground service and UIDT job. */
internal object DownloadNotifications {

    const val CHANNEL_ID = "offline_downloads"
    const val RESULT_CHANNEL_ID = "offline_downloads_results"
    const val NOTIFICATION_ID = 0x47A1
    const val COMPLETED_NOTIFICATION_ID = 0x47A2
    const val FAILED_NOTIFICATION_ID = 0x47A3
    const val MODEL_COMPLETED_NOTIFICATION_ID = 0x47A4
    const val MODEL_FAILED_NOTIFICATION_ID = 0x47A5
    const val MODEL_PROGRESS_NOTIFICATION_ID = 0x47A6
    const val NOTIFICATION_GROUP = "gyro_downloads"
    const val ACTION_OPEN_DOWNLOADS = "dev.gyro.player.action.OPEN_DOWNLOADS"
    const val ACTION_OPEN_AI_SUBTITLE_SETTINGS = "dev.gyro.player.action.OPEN_AI_SUBTITLE_SETTINGS"

    private const val REQUEST_CODE_OPEN = 0
    private const val REQUEST_CODE_PAUSE_SINGLE = 1
    private const val REQUEST_CODE_PAUSE_ALL = 2
    private const val REQUEST_CODE_RETRY_FAILED = 3
    private const val REQUEST_CODE_OPEN_AI_SETTINGS = 4
    private const val REQUEST_CODE_CANCEL_MODEL = 5
    private const val REQUEST_CODE_CANCEL_ALL_MODELS = 6

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val progressChannel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.download_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.download_notification_channel_desc)
            setShowBadge(false)
        }
        val resultChannel = NotificationChannel(
            RESULT_CHANNEL_ID,
            context.getString(R.string.download_notification_result_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.download_notification_result_channel_desc)
            setShowBadge(true)
        }
        manager.createNotificationChannel(progressChannel)
        manager.createNotificationChannel(resultChannel)
    }

    fun build(
        context: Context,
        summary: ActiveDownloadNotificationSummary,
    ): Notification {
        val active = summary.activeTasks
        val downloading = active.filter { it.status == DownloadStatus.DOWNLOADING }
        val queued = active.firstOrNull { it.status == DownloadStatus.QUEUED }
        val pct = summary.progressPercent
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(GyroIcons.Res.ArrowDownward)
            .setContentTitle(notificationTitle(context, summary))
            .setContentText(notificationText(context, summary, downloading, queued, pct))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setShowWhen(false)
            .setGroup(NOTIFICATION_GROUP)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(launchPendingIntent(context))

        applyProgress(builder, summary.downloadingCount, pct)
        applyPauseActions(builder, context, active, downloading)
        return builder.build()
    }

    /** Builds the dedicated progress notification for active AI subtitle model downloads. */
    fun buildModelProgress(
        context: Context,
        activeModels: List<ModelDownloadNotificationItem>,
    ): Notification {
        val metrics = computeModelProgressMetrics(activeModels)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(GyroIcons.Res.ArrowDownward)
            .setContentTitle(modelProgressTitle(context, activeModels.size))
            .setContentText(modelProgressText(context, activeModels, metrics))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setShowWhen(false)
            .setGroup(NOTIFICATION_GROUP)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openAiSettingsPendingIntent(context))

        applyProgress(builder, activeModels.size, metrics.percent)
        applyModelCancelActions(builder, context, activeModels)
        return builder.build()
    }

    private fun computeModelProgressMetrics(
        activeModels: List<ModelDownloadNotificationItem>,
    ): ModelProgressMetrics {
        val pctValues = activeModels.mapNotNull { modelInstallProgressPercent(it.state) }
        val pct = if (pctValues.isNotEmpty()) pctValues.average().toInt().coerceIn(0, 100) else null
        val downloading = activeModels.mapNotNull { it.state as? OnDeviceModelInstallState.Downloading }
        val speedBytes = downloading.sumOf { it.bytesPerSecond.coerceAtLeast(0L) }
        val allKnown = activeModels.none { it.isExtracting } &&
            downloading.isNotEmpty() &&
            downloading.all { it.totalBytes > 0L }
        val etaSeconds = if (allKnown && speedBytes > 0L) {
            downloading.sumOf { (it.totalBytes - it.downloadedBytes).coerceAtLeast(0L) } / speedBytes
        } else {
            null
        }
        return ModelProgressMetrics(pct, speedBytes, etaSeconds)
    }

    private fun modelProgressTitle(context: Context, count: Int): String =
        if (count > 1) {
            context.getString(R.string.download_notification_multi_title_fmt, count)
        } else {
            context.getString(R.string.download_notification_title)
        }

    private fun modelProgressText(
        context: Context,
        activeModels: List<ModelDownloadNotificationItem>,
        metrics: ModelProgressMetrics,
    ): String {
        val baseText = modelProgressBaseText(context, activeModels, metrics.percent)
        val singleExtracting = activeModels.size == 1 && activeModels[0].isExtracting
        if (singleExtracting || metrics.speedBytes <= 0L || activeModels.isEmpty()) return baseText
        val speedText = Formatter.formatShortFileSize(context, metrics.speedBytes)
        val suffix = if (metrics.etaSeconds != null) {
            context.getString(
                R.string.download_notification_speed_eta_fmt,
                speedText,
                formatDuration(metrics.etaSeconds),
            )
        } else {
            context.getString(R.string.downloads_speed_fmt, speedText)
        }
        return "$baseText · $suffix"
    }

    private fun modelProgressBaseText(
        context: Context,
        activeModels: List<ModelDownloadNotificationItem>,
        pct: Int?,
    ): String {
        val count = activeModels.size
        if (count > 1 && pct != null) {
            return context.getString(R.string.download_notification_multi_progress_fmt, pct)
        }
        val model = activeModels.singleOrNull() ?: return context.getString(R.string.download_notification_preparing)
        return when (model.state) {
            is OnDeviceModelInstallState.Extracting -> if (pct != null) {
                context.getString(R.string.download_notification_extracting_pct_fmt, model.title, pct)
            } else {
                context.getString(R.string.download_notification_extracting_fmt, model.title)
            }
            is OnDeviceModelInstallState.Downloading -> if (pct != null) {
                context.getString(R.string.download_notification_progress_fmt, model.title, pct)
            } else {
                context.getString(R.string.download_notification_preparing)
            }
            else -> context.getString(R.string.download_notification_preparing)
        }
    }

    private fun applyModelCancelActions(
        builder: NotificationCompat.Builder,
        context: Context,
        activeModels: List<ModelDownloadNotificationItem>,
    ) {
        when {
            activeModels.size == 1 -> builder.addAction(
                GyroIcons.Res.Close,
                context.getString(R.string.download_notification_action_cancel),
                cancelModelPendingIntent(context, activeModels[0].kind, activeModels[0].idName),
            )
            activeModels.size > 1 -> builder.addAction(
                GyroIcons.Res.Close,
                context.getString(R.string.download_notification_action_cancel),
                cancelAllModelsPendingIntent(context),
            )
        }
    }

    private data class ModelProgressMetrics(
        val percent: Int?,
        val speedBytes: Long,
        val etaSeconds: Long?,
    )

    private fun notificationTitle(
        context: Context,
        summary: ActiveDownloadNotificationSummary,
    ): String = if (summary.downloadingCount > 1) {
        context.getString(R.string.download_notification_multi_title_fmt, summary.downloadingCount)
    } else {
        context.getString(R.string.download_notification_title)
    }

    private fun notificationText(
        context: Context,
        summary: ActiveDownloadNotificationSummary,
        downloading: List<DownloadTask>,
        queued: DownloadTask?,
        pct: Int?,
    ): String {
        val baseText = notificationBaseText(context, summary, downloading, queued, pct)
        val speedSuffix = notificationSpeedSuffix(context, summary)
        return if (speedSuffix != null && summary.downloadingCount > 0) {
            "$baseText · $speedSuffix"
        } else {
            baseText
        }
    }

    private fun notificationBaseText(
        context: Context,
        summary: ActiveDownloadNotificationSummary,
        downloading: List<DownloadTask>,
        queued: DownloadTask?,
        pct: Int?,
    ): String = when {
        summary.downloadingCount > 1 && pct != null ->
            context.getString(R.string.download_notification_multi_progress_fmt, pct)
        summary.downloadingCount > 1 ->
            context.getString(R.string.download_notification_preparing)
        downloading.size == 1 && pct != null ->
            context.getString(R.string.download_notification_progress_fmt, downloading[0].fileName, pct)
        downloading.size == 1 ->
            context.getString(R.string.download_notification_preparing)
        queued != null ->
            context.getString(R.string.download_notification_queued_fmt, queued.fileName)
        else -> context.getString(R.string.download_notification_preparing)
    }

    private fun notificationSpeedSuffix(
        context: Context,
        summary: ActiveDownloadNotificationSummary,
    ): String? {
        if (summary.bytesPerSecond <= 0L) return null
        val speedText = Formatter.formatShortFileSize(context, summary.bytesPerSecond)
        val eta = summary.etaSeconds
        return if (eta != null) {
            context.getString(R.string.download_notification_speed_eta_fmt, speedText, formatDuration(eta))
        } else {
            context.getString(R.string.downloads_speed_fmt, speedText)
        }
    }

    private fun applyProgress(
        builder: NotificationCompat.Builder,
        downloadingCount: Int,
        pct: Int?,
    ) {
        if (downloadingCount <= 0) return
        if (pct != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            val style = NotificationCompat.ProgressStyle()
                .setStyledByProgress(true)
                .setProgress(pct.coerceIn(0, 100))
                .setProgressSegments(
                    listOf(NotificationCompat.ProgressStyle.Segment(100)),
                )
            builder
                .setStyle(style)
                .setShortCriticalText("${pct.coerceIn(0, 100)}%")
                .setRequestPromotedOngoing(true)
        } else if (pct != null) {
            builder.setProgress(100, pct.coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
    }

    private fun applyPauseActions(
        builder: NotificationCompat.Builder,
        context: Context,
        active: List<DownloadTask>,
        downloading: List<DownloadTask>,
    ) {
        if (active.size == 1 && downloading.size == 1) {
            builder.addAction(
                GyroIcons.Res.Pause,
                context.getString(R.string.download_notification_action_pause),
                pauseTaskPendingIntent(context, downloading[0].id),
            )
        } else if (active.size > 1) {
            builder.addAction(
                GyroIcons.Res.Pause,
                context.getString(R.string.download_notification_action_pause_all),
                pauseAllPendingIntent(context),
            )
        }
    }

    fun build(context: Context, tasks: List<DownloadTask>): Notification {
        val downloading = tasks.filter { it.status == DownloadStatus.DOWNLOADING }
        val pct = downloading.firstOrNull()?.progressFraction?.let { (it * 100).toInt() }
        return build(
            context,
            ActiveDownloadNotificationSummary(
                activeTasks = tasks,
                downloadingCount = downloading.size,
                queuedCount = tasks.count { it.status == DownloadStatus.QUEUED },
                progressPercent = pct,
                bytesPerSecond = 0L,
                etaSeconds = null,
            ),
        )
    }

    fun notifyResults(context: Context, results: DownloadResultSummary) {
        if (!results.hasNewCompleted && !results.hasNewFailed) return
        if (!hasNotificationPermission(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (results.hasNewCompleted) {
            val content = if (results.completedCount == 1 && !results.lastCompletedName.isNullOrBlank()) {
                results.lastCompletedName
            } else {
                context.getString(R.string.download_notification_completed_multi_fmt, results.completedCount)
            }
            val notification = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setSmallIcon(GyroIcons.Res.Check)
                .setContentTitle(context.getString(R.string.download_notification_completed_title))
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(launchPendingIntent(context))
                .build()
            runCatching { manager.notify(COMPLETED_NOTIFICATION_ID, notification) }
        }
        if (results.hasNewFailed) {
            val content = if (results.failedCount == 1 && !results.lastFailedName.isNullOrBlank()) {
                val err = formatDownloadErrorMessage(context, results.lastFailedError)
                if (!err.isNullOrBlank()) {
                    context.getString(R.string.download_notification_failed_detail_fmt, results.lastFailedName, err)
                } else {
                    results.lastFailedName
                }
            } else {
                context.getString(R.string.download_notification_failed_multi_fmt, results.failedCount)
            }
            val notification = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setSmallIcon(GyroIcons.Res.Error)
                .setContentTitle(context.getString(R.string.download_notification_failed_title))
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setContentIntent(launchPendingIntent(context))
                .addAction(
                    GyroIcons.Res.Replay,
                    context.getString(R.string.downloads_action_retry),
                    retryFailedPendingIntent(context),
                )
                .build()
            runCatching { manager.notify(FAILED_NOTIFICATION_ID, notification) }
        }
    }

    fun notifyModelResults(context: Context, results: DownloadResultSummary) {
        if (!results.hasNewCompleted && !results.hasNewFailed) return
        if (!hasNotificationPermission(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (results.hasNewCompleted) {
            val content = if (results.completedCount == 1 && !results.lastCompletedName.isNullOrBlank()) {
                results.lastCompletedName
            } else {
                context.getString(R.string.download_notification_completed_multi_fmt, results.completedCount)
            }
            val notification = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setSmallIcon(GyroIcons.Res.Check)
                .setContentTitle(context.getString(R.string.download_notification_completed_title))
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(openAiSettingsPendingIntent(context))
                .build()
            runCatching { manager.notify(MODEL_COMPLETED_NOTIFICATION_ID, notification) }
        }
        if (results.hasNewFailed) {
            val content = if (results.failedCount == 1 && !results.lastFailedName.isNullOrBlank()) {
                val err = results.lastFailedError
                if (!err.isNullOrBlank()) {
                    context.getString(R.string.download_notification_failed_detail_fmt, results.lastFailedName, err)
                } else {
                    results.lastFailedName
                }
            } else {
                context.getString(R.string.download_notification_failed_multi_fmt, results.failedCount)
            }
            val notification = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setSmallIcon(GyroIcons.Res.Error)
                .setContentTitle(context.getString(R.string.download_notification_failed_title))
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setContentIntent(openAiSettingsPendingIntent(context))
                .build()
            runCatching { manager.notify(MODEL_FAILED_NOTIFICATION_ID, notification) }
        }
    }

    private fun launchPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_DOWNLOADS
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun openAiSettingsPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_AI_SUBTITLE_SETTINGS
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_AI_SETTINGS,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun cancelModelPendingIntent(context: Context, kind: String, idName: String): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_CANCEL_MODEL
            putExtra(DownloadActionReceiver.EXTRA_MODEL_KIND, kind)
            putExtra(DownloadActionReceiver.EXTRA_MODEL_ID, idName)
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_CANCEL_MODEL,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun cancelAllModelsPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_CANCEL_ALL_MODELS
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_CANCEL_ALL_MODELS,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun pauseTaskPendingIntent(context: Context, taskId: String): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_PAUSE_TASK
            putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PAUSE_SINGLE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun pauseAllPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_PAUSE_ALL
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PAUSE_ALL,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun retryFailedPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_RETRY_FAILED
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_RETRY_FAILED,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun formatDuration(totalSeconds: Long): String {
        val seconds = totalSeconds.coerceAtLeast(0L)
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val secs = seconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, secs)
        }
    }
}
