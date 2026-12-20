package dev.gyro.core.model

/**
 * Lifecycle of an offline download task. Persisted by name, so the strings are part of the schema.
 */
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

/**
 * One offline download. [sourceId] and [path] are the stable remote reference: the concrete
 * URL is resolved again on every resume because signed/expiring URLs must never be persisted.
 *
 * [totalBytes] is -1 while the size is unknown; [downloadedBytes] is the durable byte offset of
 * the partial file. [localPath] is only set once the download completed.
 */
data class DownloadTask(
    val id: String,
    val sourceId: String,
    val sourceType: RemoteSourceType,
    val path: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val localPath: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val completedAtMs: Long?,
) {
    /** Stable application-owned remote URI; also the playback identity for the source file. */
    val remoteUri: String
        get() = RemoteUri.build(sourceType, sourceId, path)

    val fileName: String
        get() = path.substringAfterLast('/').ifEmpty { path }

    /** 0..1 when the total is known, else null (indeterminate progress). */
    val progressFraction: Float?
        get() = totalBytes.takeIf { it > 0L }?.let { total ->
            (downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}
