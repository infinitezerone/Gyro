package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.SkipProfileEntity

@Dao
interface SkipProfileDao {

    @Query("SELECT * FROM skip_profile WHERE scopeKey = :scopeKey")
    suspend fun get(scopeKey: String): SkipProfileEntity?

    /** Loads both scopes matching the current media (episode + series) at once; the caller decides precedence. */
    @Query("SELECT * FROM skip_profile WHERE scopeKey IN (:scopeKeys)")
    suspend fun getAll(scopeKeys: List<String>): List<SkipProfileEntity>

    @Query("SELECT * FROM skip_profile")
    suspend fun getAllProfiles(): List<SkipProfileEntity>

    @Upsert
    suspend fun upsert(profile: SkipProfileEntity)

    @Query("DELETE FROM skip_profile WHERE scopeKey = :scopeKey")
    suspend fun delete(scopeKey: String)
}
