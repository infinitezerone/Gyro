package dev.gyro.core.data.download

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Platform seam: asks the app layer to host queued downloads in its dataSync foreground service.
 * The data layer calls it after enqueue/resume/recovery; it never touches Android Service APIs.
 */
fun interface DownloadServiceLauncher {
    fun start()

    /**
     * Requests the background download runner without applying the video Wi-Fi-only constraint
     * (used for explicit user-initiated AI model downloads).
     */
    fun startUnrestricted() {
        start()
    }

    /** Emits when the platform refuses to schedule a background download runner. */
    val scheduleFailures: Flow<Unit>
        get() = emptyFlow()

    /** Refreshes pending job constraints after user policy changes (e.g. Wi-Fi only toggle). */
    fun onPolicyChanged() {}
}

