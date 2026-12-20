package dev.gyro.core.data.repository

/** JNI bridge for streaming bzip2/tar model extraction. */
internal object ModelArchiveNative {
    val available: Boolean by lazy {
        try {
            System.loadLibrary("gyro_engine")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    @JvmStatic
    external fun extract(source: String, destination: String, progress: ModelArchiveProgress): Boolean
}

internal class ModelArchiveProgress(private val update: (Long, Long) -> Boolean) {
    fun onProgress(read: Long, total: Long): Boolean = update(read, total)
}
