package dev.gyro.core.data.repository

import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import kotlinx.coroutines.flow.Flow

/** Repository contract for the favorites virtual directory; Room is the SSOT. */
interface FavoritesRepository {

    /** Observes child nodes at one level (folders first, then by creation time). [parentId] null means the root. */
    fun observeChildren(parentId: String?): Flow<List<FavoriteNode>>

    fun observeNode(id: String): Flow<FavoriteNode?>

    /** All nodes in the tree; used for overview counts and 'move to' target selection. */
    fun observeAll(): Flow<List<FavoriteNode>>

    /** Observes folder nodes only (ascending creation time) so ordinary favorite changes do not recompose consumers. */
    fun observeFolders(): Flow<List<FavoriteNode>> =
        observeAll().let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { nodes -> emit(nodes.filter { it.isFolder }) }
            }
        }

    suspend fun getNode(id: String): FavoriteNode?

    suspend fun createFolder(parentId: String?, title: String): FavoriteNode

    /** Favorites a content shortcut; same URI under the same parent is deduplicated (returns the existing node). */
    suspend fun addItem(parentId: String?, targetUri: String, title: String): FavoriteNode

    /** Batch-imports entries under the same parent, preserving order and deduplicating existing URIs; returns the number actually added. */
    suspend fun addItems(parentId: String?, items: List<Pair<String, String>>): Int = 0

    suspend fun rename(id: String, title: String)

    /** Moves a node; rejects targets inside its own subtree (no-op). */
    suspend fun move(id: String, newParentId: String?)

    /** Deletes a node; folders cascade to their subtree via the foreign-key CASCADE. */
    suspend fun delete(id: String)

    /** Full-tree overview counts. */
    fun observeOverview(): Flow<FavoritesOverview>
}
