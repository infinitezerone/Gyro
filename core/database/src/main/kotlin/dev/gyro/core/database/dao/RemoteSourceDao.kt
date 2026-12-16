package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.RemoteSourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RemoteSourceDao {

    @Query("SELECT * FROM remote_sources ORDER BY createdAtEpochMs ASC")
    fun observeAll(): Flow<List<RemoteSourceEntity>>

    @Query("SELECT * FROM remote_sources ORDER BY createdAtEpochMs ASC")
    suspend fun getAll(): List<RemoteSourceEntity>

    @Query("SELECT * FROM remote_sources WHERE id = :id")
    suspend fun getById(id: String): RemoteSourceEntity?

    @Upsert
    suspend fun upsert(entity: RemoteSourceEntity)

    @Query("DELETE FROM remote_sources WHERE id = :id")
    suspend fun deleteById(id: String)
}
