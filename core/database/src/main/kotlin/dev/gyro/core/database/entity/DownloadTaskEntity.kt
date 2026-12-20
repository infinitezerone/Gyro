package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Durable offline download queue row. The remote reference is [sourceId] + [path] only; concrete
 * (and often expiring) download URLs are resolved on demand and never stored here.
 *
 * [etag] and [lastModified] are the HTTP validators captured with the partial file so a resume
 * can send `If-Range` and restart from zero when the remote file changed.
 */
@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val sourceType: String,
    val path: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: String,
    val localPath: String?,
    val errorMessage: String?,
    val etag: String?,
    val lastModified: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val completedAtMs: Long?,
    /** Display title, e.g. the M3U `#EXTINF` title for direct URL tasks. */
    val displayName: String? = null,
    /** Non-sensitive request headers (User-Agent, Referer) as JSON. Never put cookies here. */
    val requestHeadersJson: String? = null,
    /** Sensitive headers (Cookie/Authorization) JSON encrypted with RemoteCredentialsCipher. */
    val credentialHeadersCipher: String? = null,
)
