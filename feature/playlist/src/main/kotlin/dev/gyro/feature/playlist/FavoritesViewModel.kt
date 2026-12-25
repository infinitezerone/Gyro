package dev.gyro.feature.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.model.FavoriteNode
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 收藏夹浏览页状态。
 */
data class FavoritesUiState(
    /** 文件夹栈：栈顶为当前目录；根目录为空栈。 */
    val stack: List<FavoritesViewModel.StackNode> = emptyList(),
    val children: List<FavoriteNode> = emptyList(),
    /** 全树节点；供合集全库搜索与同级队列构造使用。 */
    val allNodes: List<FavoriteNode> = emptyList(),
    /** 全树文件夹；「移动到」目标选择的候选。 */
    val allFolders: List<FavoriteNode> = emptyList(),
    /** 每个播单文件夹下的直接子项数量。 */
    val childCounts: Map<String, Int> = emptyMap(),
    val isLoading: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FavoritesViewModel @Inject constructor(
    private val favoritesRepository: FavoritesRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    data class StackNode(val id: String, val title: String)

    private val stack = MutableStateFlow<List<StackNode>>(emptyList())

    val state: StateFlow<FavoritesUiState> = combine(
        stack.flatMapLatest { nodes -> favoritesRepository.observeChildren(nodes.lastOrNull()?.id) },
        favoritesRepository.observeAll(),
        stack,
    ) { children, all, stackNodes ->
        FavoritesUiState(
            stack = stackNodes,
            children = children,
            allNodes = all,
            allFolders = all.filter { it.isFolder },
            childCounts = all.mapNotNull { it.parentId }.groupingBy { it }.eachCount(),
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FavoritesUiState(isLoading = true),
    )

    val currentParentId: String?
        get() = stack.value.lastOrNull()?.id

    val viewMode: StateFlow<PlaylistViewMode> = settingsRepository.settings
        .map { PlaylistViewMode.fromSettingsValue(it.playlistViewMode) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { PlaylistViewMode.fromSettingsValue(it.playlistViewMode) }
                ?: PlaylistViewMode.LIST,
        )

    val sortOrder: StateFlow<PlaylistSortOrder> = settingsRepository.settings
        .map { PlaylistSortOrder.fromSettingsValue(it.playlistSortOrder) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = settingsRepository.currentSettings
                ?.let { PlaylistSortOrder.fromSettingsValue(it.playlistSortOrder) }
                ?: PlaylistSortOrder(),
        )

    fun setViewMode(mode: PlaylistViewMode) {
        viewModelScope.launch {
            settingsRepository.setPlaylistViewMode(mode.toSettingsValue())
        }
    }

    fun setSortOrder(order: PlaylistSortOrder) {
        viewModelScope.launch {
            settingsRepository.setPlaylistSortOrder(order.toSettingsValue())
        }
    }

    fun navigateTo(node: FavoriteNode) {
        stack.update { it + StackNode(node.id, node.title) }
    }

    fun goUp() {
        stack.update { it.dropLast(1) }
    }

    fun createFolder(title: String, onCreated: (FavoriteNode) -> Unit = {}) {
        viewModelScope.launch {
            onCreated(favoritesRepository.createFolder(currentParentId, title))
        }
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch { favoritesRepository.rename(id, title) }
    }

    fun move(id: String, newParentId: String?) {
        viewModelScope.launch { favoritesRepository.move(id, newParentId) }
    }

    fun moveNodes(ids: Collection<String>, newParentId: String?) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            for (id in ids) {
                favoritesRepository.move(id, newParentId)
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { favoritesRepository.delete(id) }
    }

    fun deleteNodes(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            for (id in ids) {
                favoritesRepository.delete(id)
            }
        }
    }

    /** 「移动到」候选文件夹：排除自身与其整棵子树（仓库层也有环兜底，这里只管展示）。 */
    fun movableFoldersFor(nodeId: String, allFolders: List<FavoriteNode>): List<FavoriteNode> =
        movableFoldersFor(listOf(nodeId), allFolders)

    fun movableFoldersFor(nodeIds: Collection<String>, allFolders: List<FavoriteNode>): List<FavoriteNode> {
        val childrenMap = allFolders.groupBy { it.parentId }
        val excluded = nodeIds.toMutableSet()
        val queue = ArrayDeque(nodeIds)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            childrenMap[current].orEmpty().forEach { child ->
                if (excluded.add(child.id)) queue += child.id
            }
        }
        return allFolders.filter { it.id !in excluded }
    }
}
