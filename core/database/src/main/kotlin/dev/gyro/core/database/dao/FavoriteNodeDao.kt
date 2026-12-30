package dev.gyro.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import dev.gyro.core.database.entity.FavoriteNodeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoriteNodeDao {

    @Query("SELECT * FROM favorite_nodes WHERE id = :id")
    suspend fun getById(id: String): FavoriteNodeEntity?

    @Query("SELECT * FROM favorite_nodes WHERE id = :id")
    fun observeById(id: String): Flow<FavoriteNodeEntity?>

    /** 文件夹在前，其余按创建时间升序；[parentId] 为 null 即根目录（`IS` 才能命中 NULL）。 */
    @Query(
        "SELECT * FROM favorite_nodes WHERE parentId IS :parentId " +
            "ORDER BY isFolder DESC, createdAtEpochMs ASC",
    )
    fun observeChildren(parentId: String?): Flow<List<FavoriteNodeEntity>>

    @Query(
        "SELECT * FROM favorite_nodes WHERE parentId IS :parentId " +
            "ORDER BY isFolder DESC, createdAtEpochMs ASC",
    )
    suspend fun getChildren(parentId: String?): List<FavoriteNodeEntity>

    @Query("SELECT * FROM favorite_nodes")
    fun observeAll(): Flow<List<FavoriteNodeEntity>>

    @Query("SELECT * FROM favorite_nodes WHERE isFolder = 1 ORDER BY createdAtEpochMs ASC")
    fun observeFolders(): Flow<List<FavoriteNodeEntity>>

    @Query("SELECT * FROM favorite_nodes ORDER BY isFolder DESC, createdAtEpochMs ASC")
    suspend fun getAll(): List<FavoriteNodeEntity>

    /** 同一父目录下的同 URI 收藏去重用。 */
    @Query("SELECT * FROM favorite_nodes WHERE parentId IS :parentId AND targetUri = :targetUri LIMIT 1")
    suspend fun findByUri(parentId: String?, targetUri: String): FavoriteNodeEntity?

    /** Identity-based duplicate check for the same parent. */
    @Query("SELECT * FROM favorite_nodes WHERE parentId IS :parentId AND identity = :identity LIMIT 1")
    suspend fun findByIdentity(parentId: String?, identity: String): FavoriteNodeEntity?

    @Upsert
    suspend fun upsert(entity: FavoriteNodeEntity)

    @Upsert
    suspend fun upsertAll(entities: List<FavoriteNodeEntity>)

    @Query("DELETE FROM favorite_nodes WHERE id = :id")
    suspend fun deleteById(id: String)
}
