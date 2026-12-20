package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.database.entity.SkipProfileEntity

/**
 * Atomic transactional helper for restoring user-owned database tables from a backup.
 */
@Dao
interface BackupDao {

    @Query("DELETE FROM playback_history")
    suspend fun deleteAllHistory()

    @Query("DELETE FROM remote_sources")
    suspend fun deleteAllRemoteSources()

    @Query("DELETE FROM favorite_nodes")
    suspend fun deleteAllFavorites()

    @Query("DELETE FROM skip_profile")
    suspend fun deleteAllSkipProfiles()

    @Upsert
    suspend fun upsertHistory(entries: List<PlaybackHistoryEntity>)

    @Upsert
    suspend fun upsertRemoteSources(entries: List<RemoteSourceEntity>)

    @Upsert
    suspend fun upsertFavorites(entries: List<FavoriteNodeEntity>)

    @Upsert
    suspend fun upsertSkipProfiles(entries: List<SkipProfileEntity>)

    /**
     * Replaces all backed-up tables atomically. [favorites] must be pre-ordered parent-before-child
     * to satisfy the self-referencing foreign key on `favorite_nodes.parentId`.
     */
    @Transaction
    suspend fun replaceAll(
        history: List<PlaybackHistoryEntity>,
        remoteSources: List<RemoteSourceEntity>,
        favorites: List<FavoriteNodeEntity>,
        skipProfiles: List<SkipProfileEntity>,
    ) {
        deleteAllHistory()
        deleteAllRemoteSources()
        deleteAllFavorites()
        deleteAllSkipProfiles()

        if (history.isNotEmpty()) upsertHistory(history)
        if (remoteSources.isNotEmpty()) upsertRemoteSources(remoteSources)
        if (favorites.isNotEmpty()) upsertFavorites(favorites)
        if (skipProfiles.isNotEmpty()) upsertSkipProfiles(skipProfiles)
    }
}
