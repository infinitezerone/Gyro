package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.BrowserBookmarkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BrowserBookmarkDao {

    @Query("SELECT * FROM browser_bookmarks ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<BrowserBookmarkEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM browser_bookmarks WHERE url = :url)")
    fun observeIsBookmarked(url: String): Flow<Boolean>

    @Upsert
    suspend fun upsert(entry: BrowserBookmarkEntity)

    @Query("DELETE FROM browser_bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}
