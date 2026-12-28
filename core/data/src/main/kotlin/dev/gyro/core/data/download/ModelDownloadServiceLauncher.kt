package dev.gyro.core.data.download

/**
 * Platform seam: asks the app layer to host active AI model downloads in a dedicated background
 * runner (`ModelDownloadJobService` on Android 14+, `ModelDownloadService` on Android 13-).
 *
 * Kept separate from [DownloadServiceLauncher] so video and AI model downloads never share a
 * `JobScheduler` ID, policy constraints, or stop/cancellation lifecycle.
 */
fun interface ModelDownloadServiceLauncher {
    fun start()
}
