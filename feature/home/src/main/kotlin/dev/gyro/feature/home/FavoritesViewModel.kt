package dev.gyro.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.domain.usecase.CreateFavoriteFolderUseCase
import dev.gyro.core.domain.usecase.DeleteFavoriteUseCase
import dev.gyro.core.domain.usecase.MoveFavoriteUseCase
import dev.gyro.core.domain.usecase.ObserveFavoriteChildrenUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesAllUseCase
import dev.gyro.core.domain.usecase.RenameFavoriteUseCase
import dev.gyro.core.model.FavoriteNode
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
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
    /** 全树文件夹；「移动到」目标选择的候选。 */
    val allFolders: List<FavoriteNode> = emptyList(),
)

@HiltViewModel
class FavoritesViewModel @Inject constructor(
    observeChildren: ObserveFavoriteChildrenUseCase,
    observeAll: ObserveFavoritesAllUseCase,
    private val createFolder: CreateFavoriteFolderUseCase,
    private val rename: RenameFavoriteUseCase,
    private val move: MoveFavoriteUseCase,
    private val delete: DeleteFavoriteUseCase,
) : ViewModel() {

    data class StackNode(val id: String, val title: String)

    private val stack = MutableStateFlow<List<StackNode>>(emptyList())

    val state: StateFlow<FavoritesUiState> = combine(
        stack.flatMapLatest { nodes -> observeChildren(nodes.lastOrNull()?.id) },
        observeAll(),
        stack,
    ) { children, all, stackNodes ->
        FavoritesUiState(
            stack = stackNodes,
            children = children,
            allFolders = all.filter { it.isFolder },
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FavoritesUiState(),
    )

    val currentParentId: String?
        get() = stack.value.lastOrNull()?.id

    fun navigateTo(node: FavoriteNode) {
        stack.update { it + StackNode(node.id, node.title) }
    }

    fun goUp() {
        stack.update { it.dropLast(1) }
    }

    fun createFolder(title: String, onCreated: (FavoriteNode) -> Unit = {}) {
        viewModelScope.launch {
            onCreated(createFolder(currentParentId, title))
        }
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch { rename(id, title) }
    }

    fun move(id: String, newParentId: String?) {
        viewModelScope.launch { move(id, newParentId) }
    }

    fun delete(id: String) {
        viewModelScope.launch { delete(id) }
    }

    /** 「移动到」候选文件夹：排除自身与其整棵子树（仓库层也有环兜底，这里只管展示）。 */
    fun movableFoldersFor(nodeId: String, allFolders: List<FavoriteNode>): List<FavoriteNode> {
        val childrenMap = allFolders.groupBy { it.parentId }
        val excluded = mutableSetOf(nodeId)
        val queue = ArrayDeque(listOf(nodeId))
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            childrenMap[current].orEmpty().forEach { child ->
                if (excluded.add(child.id)) queue += child.id
            }
        }
        return allFolders.filter { it.id !in excluded }
    }
}
