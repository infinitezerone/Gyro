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

/** Where a download task gets its bytes from. Persisted by name in `download_tasks.sourceType`. */
enum class DownloadSourceKind {
    SMB,
    WEBDAV,
    OPENLIST,
    /** A direct HTTP(S) URL such as an M3U entry. The URL is persisted in [DownloadTask.path]. */
    HTTP_URL,
}

fun RemoteSourceType.toDownloadSourceKind(): DownloadSourceKind = when (this) {
    RemoteSourceType.SMB -> DownloadSourceKind.SMB
    RemoteSourceType.WEBDAV -> DownloadSourceKind.WEBDAV
    RemoteSourceType.OPENLIST -> DownloadSourceKind.OPENLIST
}

/**
 * One offline download. For remote sources [sourceId] and [path] are the stable reference whose
 * concrete URL is resolved again on every resume. For [DownloadSourceKind.HTTP_URL] tasks
 * (M3U entries) [sourceId] is empty and [path] is the entry URL itself: if it expires the task
 * fails and is retried by the user, by design (no M3U re-fetch).
 *
 * [totalBytes] is -1 while the size is unknown; [downloadedBytes] is the durable byte offset of
 * the partial file. [localPath] is only set once the download completed.
 */
data class DownloadTask(
    val id: String,
    val sourceId: String,
    val sourceKind: DownloadSourceKind,
    val path: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val localPath: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val completedAtMs: Long?,
    val displayName: String? = null,
) {
    /** Stable application-owned remote URI; also the playback identity for the source file. */
    val remoteUri: String
        get() = when (sourceKind) {
            DownloadSourceKind.HTTP_URL -> path
            DownloadSourceKind.SMB -> RemoteUri.build(RemoteSourceType.SMB, sourceId, path)
            DownloadSourceKind.WEBDAV -> RemoteUri.build(RemoteSourceType.WEBDAV, sourceId, path)
            DownloadSourceKind.OPENLIST -> RemoteUri.build(RemoteSourceType.OPENLIST, sourceId, path)
        }

    val fileName: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: run {
            val pathOnly = if (sourceKind == DownloadSourceKind.HTTP_URL) {
                path.substringBefore('#').substringBefore('?')
            } else {
                path
            }
            val name = pathOnly.substringAfterLast('/')
            if (name.isNotBlank()) {
                name
            } else if (sourceKind == DownloadSourceKind.HTTP_URL) {
                pathOnly.substringAfter("://").substringBefore('/').ifBlank { "download" }
            } else {
                path
            }
        }

    /** 0..1 when the total is known, else null (indeterminate progress). */
    val progressFraction: Float?
        get() = totalBytes.takeIf { it > 0L }?.let { total ->
            (downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}
