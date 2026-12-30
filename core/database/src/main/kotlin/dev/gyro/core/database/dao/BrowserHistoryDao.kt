package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.BrowserHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BrowserHistoryDao {

    @Query("SELECT * FROM browser_history ORDER BY visitedAtMs DESC")
    fun observeAll(): Flow<List<BrowserHistoryEntity>>

    @Query("SELECT * FROM browser_history ORDER BY visitedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<BrowserHistoryEntity>>

    @Query(
        "SELECT * FROM browser_history " +
            "WHERE title LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR url LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR host LIKE '%' || :query || '%' ESCAPE '\\' " +
            "ORDER BY visitedAtMs DESC"
    )
    fun search(query: String): Flow<List<BrowserHistoryEntity>>

    @Upsert
    suspend fun upsert(entry: BrowserHistoryEntity)

    @Query("DELETE FROM browser_history WHERE url = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM browser_history")
    suspend fun clearAll()
}
