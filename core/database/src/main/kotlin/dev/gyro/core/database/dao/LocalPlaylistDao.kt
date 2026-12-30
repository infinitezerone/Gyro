package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import dev.gyro.core.database.entity.LocalPlaylistEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalPlaylistDao {

    @Query("SELECT * FROM local_playlist ORDER BY dateModified DESC")
    fun observeAll(): Flow<List<LocalPlaylistEntity>>

    @Upsert
    suspend fun upsertAll(items: List<LocalPlaylistEntity>)

    @Query("DELETE FROM local_playlist")
    suspend fun clearAll()

    @Query("DELETE FROM local_playlist WHERE uriString = :uriString")
    suspend fun deleteByUri(uriString: String)

    @Transaction
    suspend fun replaceAll(items: List<LocalPlaylistEntity>) {
        clearAll()
        if (items.isNotEmpty()) {
            upsertAll(items)
        }
    }
}
