package dev.gyro.core.data.download

/**
 * Platform seam: asks the app layer to host queued downloads in its dataSync foreground service.
 * The data layer calls it after enqueue/resume/recovery; it never touches Android Service APIs.
 */
fun interface DownloadServiceLauncher {
    fun start()
}

