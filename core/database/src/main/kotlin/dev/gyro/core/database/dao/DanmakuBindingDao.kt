package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.DanmakuBindingEntity

@Dao
interface DanmakuBindingDao {

    @Query("SELECT * FROM danmaku_binding WHERE mediaUri = :mediaUri")
    suspend fun get(mediaUri: String): DanmakuBindingEntity?

    @Upsert
    suspend fun upsert(binding: DanmakuBindingEntity)

    @Query("DELETE FROM danmaku_binding WHERE mediaUri = :mediaUri")
    suspend fun delete(mediaUri: String)
}
