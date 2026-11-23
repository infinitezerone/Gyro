package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.MediaItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaItemDao {

    /** What the home screen renders: visible rows only, newest first. */
    @Query("SELECT * FROM media_item WHERE isVisible = 1 ORDER BY dateModified DESC")
    fun observeVisible(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_item WHERE source = :source")
    suspend fun getBySource(source: String): List<MediaItemEntity>

    @Upsert
    suspend fun upsertAll(items: List<MediaItemEntity>)

    /**
     * Soft delete for rows a sync no longer found. Kept as a row so history and favorites still have
     * metadata to render; only the library stops listing it.
     */
    @Query("UPDATE media_item SET isVisible = 0, metadataUpdatedAt = :now WHERE uri IN (:uris)")
    suspend fun markInvisible(uris: List<String>, now: Long)

    /** Hard delete, used when the user removes a file from inside the app. */
    @Query("DELETE FROM media_item WHERE uri IN (:uris)")
    suspend fun delete(uris: List<String>)

    @Query("SELECT COUNT(*) FROM media_item WHERE isVisible = 1")
    suspend fun countVisible(): Int
}
