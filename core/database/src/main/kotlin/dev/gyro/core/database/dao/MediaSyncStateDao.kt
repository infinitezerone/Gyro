package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.MediaSyncStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaSyncStateDao {

    @Query("SELECT * FROM media_sync_state WHERE source = :source")
    suspend fun get(source: String): MediaSyncStateEntity?

    /** `null` until the first sync of this install has ever completed. */
    @Query("SELECT MAX(lastSyncedAt) FROM media_sync_state")
    fun observeLastSyncedAt(): Flow<Long?>

    @Upsert
    suspend fun upsert(state: MediaSyncStateEntity)
}
