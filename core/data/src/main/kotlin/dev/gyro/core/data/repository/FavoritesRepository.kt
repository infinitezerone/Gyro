package dev.gyro.core.data.repository

import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import kotlinx.coroutines.flow.Flow

/** 收藏夹虚拟目录的仓库契约；Room 为 SSOT。 */
interface FavoritesRepository {

    /** 观察某层子节点（文件夹在前，其余按创建时间）。[parentId] 为 null 即根目录。 */
    fun observeChildren(parentId: String?): Flow<List<FavoriteNode>>

    fun observeNode(id: String): Flow<FavoriteNode?>

    /** 全树节点；供概览计数与「移动到」目标选择用。 */
    fun observeAll(): Flow<List<FavoriteNode>>

    /** 仅观察文件夹节点（按创建时间升序），避免普通收藏项变更触发消费方重组。 */
    fun observeFolders(): Flow<List<FavoriteNode>> =
        observeAll().let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { nodes -> emit(nodes.filter { it.isFolder }) }
            }
        }

    suspend fun getNode(id: String): FavoriteNode?

    suspend fun createFolder(parentId: String?, title: String): FavoriteNode

    /** 收藏一条内容快捷方式；同一父目录下同 URI 自动去重（返回已存在节点）。 */
    suspend fun addItem(parentId: String?, targetUri: String, title: String): FavoriteNode

    /** 批量导入条目到同一父目录，保留顺序并对已有 URI 去重，返回实际新增条数。 */
    suspend fun addItems(parentId: String?, items: List<Pair<String, String>>): Int = 0

    suspend fun rename(id: String, title: String)

    /** 移动节点；目标为自身子树时拒绝（no-op）。 */
    suspend fun move(id: String, newParentId: String?)

    /** 删除节点；文件夹经外键 CASCADE 级联清空子树。 */
    suspend fun delete(id: String)

    /** 全树概览计数。 */
    fun observeOverview(): Flow<FavoritesOverview>
}
