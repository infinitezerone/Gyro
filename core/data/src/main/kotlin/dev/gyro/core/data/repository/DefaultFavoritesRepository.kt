package dev.gyro.core.data.repository

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DefaultFavoritesRepository @Inject constructor(
    private val dao: FavoriteNodeDao,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : FavoritesRepository {

    override fun observeChildren(parentId: String?): Flow<List<FavoriteNode>> =
        dao.observeChildren(parentId).map { list -> list.map { it.toModel() } }

    override fun observeNode(id: String): Flow<FavoriteNode?> =
        dao.observeById(id).map { it?.toModel() }

    override fun observeAll(): Flow<List<FavoriteNode>> =
        dao.observeAll().map { list -> list.map { it.toModel() } }

    override suspend fun getNode(id: String): FavoriteNode? = withContext(ioDispatcher) {
        dao.getById(id)?.toModel()
    }

    override suspend fun createFolder(parentId: String?, title: String): FavoriteNode =
        withContext(ioDispatcher) {
            val entity = FavoriteNodeEntity(
                id = UUID.randomUUID().toString(),
                parentId = parentId,
                isFolder = true,
                title = title.trim(),
                targetUri = "",
                createdAtEpochMs = System.currentTimeMillis(),
            )
            dao.upsert(entity)
            entity.toModel()
        }

    override suspend fun addItem(parentId: String?, targetUri: String, title: String): FavoriteNode =
        withContext(ioDispatcher) {
            val trimmedUri = targetUri.trim()
            // 同一父目录下同 URI 已收藏过：直接返回既有节点，不产生重复条目。
            dao.findByUri(parentId, trimmedUri)?.toModel() ?: run {
                val entity = FavoriteNodeEntity(
                    id = UUID.randomUUID().toString(),
                    parentId = parentId,
                    isFolder = false,
                    title = title.trim().ifEmpty { trimmedUri },
                    targetUri = trimmedUri,
                    createdAtEpochMs = System.currentTimeMillis(),
                )
                dao.upsert(entity)
                entity.toModel()
            }
        }

    override suspend fun rename(id: String, title: String): Unit = withContext(ioDispatcher) {
        val node = dao.getById(id) ?: return@withContext
        val trimmed = title.trim()
        if (trimmed.isNotEmpty() && trimmed != node.title) dao.upsert(node.copy(title = trimmed))
    }

    override suspend fun move(id: String, newParentId: String?): Unit = withContext(ioDispatcher) {
        val node = dao.getById(id) ?: return@withContext
        // 环检测：目标祖先链上出现自身即拒绝（不能把文件夹移进自己或自己的子树）。
        var cursor = newParentId
        while (cursor != null) {
            if (cursor == id) return@withContext
            cursor = dao.getById(cursor)?.parentId
        }
        if (node.parentId != newParentId) dao.upsert(node.copy(parentId = newParentId))
    }

    override suspend fun delete(id: String): Unit = withContext(ioDispatcher) {
        dao.deleteById(id)
    }

    override fun observeOverview(): Flow<FavoritesOverview> = dao.observeAll().map { all ->
        FavoritesOverview(
            folderCount = all.count { it.isFolder },
            itemCount = all.count { !it.isFolder },
        )
    }

    private fun FavoriteNodeEntity.toModel() = FavoriteNode(
        id = id,
        parentId = parentId,
        isFolder = isFolder,
        title = title,
        targetUri = targetUri,
        createdAtEpochMs = createdAtEpochMs,
    )
}
