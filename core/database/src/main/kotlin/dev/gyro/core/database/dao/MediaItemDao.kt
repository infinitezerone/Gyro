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

    /** Folder identity (not the display name): different folders sharing a name must count separately. */
    @Query(
        """
        SELECT DISTINCT COALESCE(folderKey, 'legacy:' || folderName) AS folderId
        FROM media_item
        WHERE isVisible = 1
          AND (
            (:includeMediaStore = 0 AND source != 'mediastore')
            OR (
              :includeMediaStore = 1
              AND (
                source = 'mediastore'
                OR NOT EXISTS (
                  SELECT 1 FROM media_item AS ms
                  WHERE ms.source = 'mediastore'
                    AND ms.isVisible = 1
                    AND (
                      ms.uri = media_item.uri
                      OR (ms.displayName = media_item.displayName AND ms.sizeBytes = media_item.sizeBytes)
                    )
                )
              )
            )
          )
        ORDER BY folderId
        """
    )
    fun observeFolderIds(includeMediaStore: Boolean = true): Flow<List<String>>

    /**
     * Per-folder totals. The folder rows used to be derived from the whole library in memory, which
     * a paged list can no longer provide.
     */
    @Query(
        """
        SELECT COALESCE(folderKey, 'legacy:' || folderName) AS folderId,
               MIN(folderName) AS folderName,
               COUNT(*) AS videoCount,
               SUM(sizeBytes) AS totalSizeBytes,
               MAX(dateModified) AS latestModified,
               (SELECT m2.uri FROM media_item AS m2
                WHERE m2.isVisible = 1
                  AND (
                    (:includeMediaStore = 0 AND m2.source != 'mediastore')
                    OR (
                      :includeMediaStore = 1
                      AND (
                        m2.source = 'mediastore'
                        OR NOT EXISTS (
                          SELECT 1 FROM media_item AS ms2
                          WHERE ms2.source = 'mediastore'
                            AND ms2.isVisible = 1
                            AND (
                              ms2.uri = m2.uri
                              OR (ms2.displayName = m2.displayName AND ms2.sizeBytes = m2.sizeBytes)
                            )
                        )
                      )
                    )
                  )
                  AND COALESCE(m2.folderKey, 'legacy:' || m2.folderName)
                      = COALESCE(media_item.folderKey, 'legacy:' || media_item.folderName)
                ORDER BY m2.dateModified DESC LIMIT 1) AS previewUriString
        FROM media_item
        WHERE isVisible = 1
          AND (
            (:includeMediaStore = 0 AND source != 'mediastore')
            OR (
              :includeMediaStore = 1
              AND (
                source = 'mediastore'
                OR NOT EXISTS (
                  SELECT 1 FROM media_item AS ms
                  WHERE ms.source = 'mediastore'
                    AND ms.isVisible = 1
                    AND (
                      ms.uri = media_item.uri
                      OR (ms.displayName = media_item.displayName AND ms.sizeBytes = media_item.sizeBytes)
                    )
                )
              )
            )
          )
        GROUP BY COALESCE(folderKey, 'legacy:' || folderName)
        ORDER BY MIN(folderName) COLLATE NOCASE
        """
    )
    fun observeFolderAggregates(includeMediaStore: Boolean = true): Flow<List<MediaFolderAggregateRow>>

    /**
     * Filtered, ordered slice of the library. Both the filter and the order live in SQL so a search
     * keystroke does not pull the whole table into Kotlin to sort it; the `CASE` ladder is how a
     * dynamic ORDER BY is expressed without six near-identical queries.
     *
     * A `limit` of -1 means "no limit" in SQLite, which keeps the page size decision in the caller.
     */
    @Query(
        """
        SELECT * FROM media_item
        WHERE isVisible = 1
          AND (
            (:includeMediaStore = 0 AND source != 'mediastore')
            OR (
              :includeMediaStore = 1
              AND (
                source = 'mediastore'
                OR NOT EXISTS (
                  SELECT 1 FROM media_item AS ms
                  WHERE ms.source = 'mediastore'
                    AND ms.isVisible = 1
                    AND (
                      ms.uri = media_item.uri
                      OR (ms.displayName = media_item.displayName AND ms.sizeBytes = media_item.sizeBytes)
                    )
                )
              )
            )
          )
          AND (:folder IS NULL OR COALESCE(folderKey, 'legacy:' || folderName) = :folder)
          AND (:folder IS NOT NULL OR :hasExcludedFolders = 0 OR COALESCE(folderKey, 'legacy:' || folderName) NOT IN (:excludedFolders))
          AND (:search = '' OR displayName LIKE '%' || :search || '%' ESCAPE '\')
        ORDER BY
          CASE WHEN :sort = 0 THEN dateModified END DESC,
          CASE WHEN :sort = 1 THEN dateModified END ASC,
          CASE WHEN :sort = 2 THEN displayName COLLATE NOCASE END ASC,
          CASE WHEN :sort = 3 THEN displayName COLLATE NOCASE END DESC,
          CASE WHEN :sort = 4 THEN sizeBytes END DESC,
          CASE WHEN :sort = 5 THEN durationMs END DESC,
          CASE WHEN :sort = 6 THEN sizeBytes END ASC,
          CASE WHEN :sort = 7 THEN durationMs END ASC,
          uri
        LIMIT :limit OFFSET :offset
        """
    )
    fun observeFiltered(
        folder: String?,
        search: String,
        sort: Int,
        limit: Int,
        offset: Int,
        includeMediaStore: Boolean = true,
        excludedFolders: List<String> = listOf(""),
        hasExcludedFolders: Boolean = false,
    ): Flow<List<MediaItemEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM media_item
        WHERE isVisible = 1
          AND (
            (:includeMediaStore = 0 AND source != 'mediastore')
            OR (
              :includeMediaStore = 1
              AND (
                source = 'mediastore'
                OR NOT EXISTS (
                  SELECT 1 FROM media_item AS ms
                  WHERE ms.source = 'mediastore'
                    AND ms.isVisible = 1
                    AND (
                      ms.uri = media_item.uri
                      OR (ms.displayName = media_item.displayName AND ms.sizeBytes = media_item.sizeBytes)
                    )
                )
              )
            )
          )
          AND (:folder IS NULL OR COALESCE(folderKey, 'legacy:' || folderName) = :folder)
          AND (:folder IS NOT NULL OR :hasExcludedFolders = 0 OR COALESCE(folderKey, 'legacy:' || folderName) NOT IN (:excludedFolders))
          AND (:search = '' OR displayName LIKE '%' || :search || '%' ESCAPE '\')
        """
    )
    fun observeFilteredCount(
        folder: String?,
        search: String,
        includeMediaStore: Boolean = true,
        excludedFolders: List<String> = listOf(""),
        hasExcludedFolders: Boolean = false,
    ): Flow<Int>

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
