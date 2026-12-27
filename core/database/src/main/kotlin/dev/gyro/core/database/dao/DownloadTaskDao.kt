package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.DownloadTaskEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {

    @Query("SELECT * FROM download_tasks ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun getById(id: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE sourceId = :sourceId AND path = :path LIMIT 1")
    suspend fun findByRemote(sourceId: String, path: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE localPath = :localPath LIMIT 1")
    suspend fun findByLocalPath(localPath: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun getCompleted(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE status = :status ORDER BY createdAtMs ASC LIMIT 1")
    suspend fun nextByStatus(status: String): DownloadTaskEntity?

    @Query(
        "UPDATE download_tasks SET status = 'DOWNLOADING', errorMessage = NULL, updatedAtMs = :now " +
            "WHERE id = :id AND status = 'QUEUED'"
    )
    suspend fun claimQueued(id: String, now: Long): Int

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING')")
    suspend fun activeCount(): Int

    @Upsert
    suspend fun upsert(task: DownloadTaskEntity)

    @Query("UPDATE download_tasks SET status = :status, errorMessage = NULL, updatedAtMs = :now WHERE id = :id")
    suspend fun setStatus(id: String, status: String, now: Long)

    @Query("UPDATE download_tasks SET status = :status, errorMessage = :message, updatedAtMs = :now WHERE id = :id")
    suspend fun setStatusWithError(id: String, status: String, message: String?, now: Long)

    @Query(
        "UPDATE download_tasks SET downloadedBytes = :downloadedBytes, totalBytes = :totalBytes, " +
            "etag = :etag, lastModified = :lastModified, updatedAtMs = :now WHERE id = :id"
    )
    suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        totalBytes: Long,
        etag: String?,
        lastModified: String?,
        now: Long,
    )

    @Query(
        "UPDATE download_tasks SET status = 'COMPLETED', totalBytes = :totalBytes, " +
            "downloadedBytes = :downloadedBytes, localPath = :localPath, errorMessage = NULL, " +
            "completedAtMs = :now, updatedAtMs = :now " +
            "WHERE id = :id"
    )
    suspend fun markCompleted(
        id: String,
        totalBytes: Long,
        downloadedBytes: Long,
        localPath: String,
        now: Long,
    )

    @Query(
        "UPDATE download_tasks SET status = 'QUEUED', errorMessage = NULL, completedAtMs = NULL, " +
            "updatedAtMs = :now WHERE id = :id"
    )
    suspend fun requeue(id: String, now: Long)

    @Query("UPDATE download_tasks SET downloadedBytes = :downloadedBytes, updatedAtMs = :now WHERE id = :id")
    suspend fun updateDownloadedBytes(id: String, downloadedBytes: Long, now: Long)

    @Query(
        "UPDATE download_tasks SET displayName = :displayName, updatedAtMs = :now " +
            "WHERE id = :id AND (displayName IS NULL OR TRIM(displayName) = '')"
    )
    suspend fun fillDisplayName(id: String, displayName: String, now: Long)

    @Query(
        "UPDATE download_tasks SET localPath = :localPath, displayName = :displayName, " +
            "updatedAtMs = :now WHERE id = :id"
    )
    suspend fun updateCompletedFile(id: String, localPath: String, displayName: String, now: Long)

    @Query("UPDATE download_tasks SET status = 'QUEUED', updatedAtMs = :now WHERE status = 'DOWNLOADING'")
    suspend fun recoverInterrupted(now: Long): Int

    @Query("UPDATE download_tasks SET status = 'PAUSED', updatedAtMs = :now WHERE status = 'DOWNLOADING'")
    suspend fun pauseInterrupted(now: Long): Int

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun deleteCompleted()
}
