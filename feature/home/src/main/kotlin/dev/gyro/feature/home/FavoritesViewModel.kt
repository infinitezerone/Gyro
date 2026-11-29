package dev.gyro.feature.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.domain.usecase.CreateFavoriteFolderUseCase
import dev.gyro.core.domain.usecase.DeleteFavoriteUseCase
import dev.gyro.core.domain.usecase.ImportM3uPlaylistUseCase
import dev.gyro.core.domain.usecase.ImportM3uResult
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
    /** 每个播单文件夹下的直接子项数量。 */
    val childCounts: Map<String, Int> = emptyMap(),
    val isLoading: Boolean = false,
)

data class M3uImportUiState(
    val isImporting: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class FavoritesViewModel @Inject constructor(
    observeChildren: ObserveFavoriteChildrenUseCase,
    observeAll: ObserveFavoritesAllUseCase,
    private val createFolder: CreateFavoriteFolderUseCase,
    private val rename: RenameFavoriteUseCase,
    private val move: MoveFavoriteUseCase,
    private val delete: DeleteFavoriteUseCase,
    private val importM3uPlaylist: ImportM3uPlaylistUseCase,
) : ViewModel() {

    private val _m3uImportState = MutableStateFlow(M3uImportUiState())
    val m3uImportState: StateFlow<M3uImportUiState> = _m3uImportState.asStateFlow()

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

    fun clearM3uImportError() {
        _m3uImportState.update { it.copy(errorMessage = null) }
    }

    fun importM3uFromUrl(
        url: String,
        playlistTitle: String?,
        onSuccess: (ImportM3uResult) -> Unit,
    ) {
        runM3uImport(
            playlistTitle = playlistTitle,
            block = { importM3uPlaylist.fromUrl(url, playlistTitle) },
            onSuccess = onSuccess,
        )
    }

    fun importM3uFromUri(
        uri: Uri,
        playlistTitle: String?,
        onSuccess: (ImportM3uResult) -> Unit,
    ) {
        runM3uImport(
            playlistTitle = playlistTitle,
            block = { importM3uPlaylist.fromUri(uri, playlistTitle) },
            onSuccess = onSuccess,
        )
    }

    private fun runM3uImport(
        playlistTitle: String?,
        block: suspend () -> Result<ImportM3uResult>,
        onSuccess: (ImportM3uResult) -> Unit,
    ) {
        if (_m3uImportState.value.isImporting) return
        viewModelScope.launch {
            _m3uImportState.value = M3uImportUiState(isImporting = true, errorMessage = null)
            block().fold(
                onSuccess = { result ->
                    _m3uImportState.value = M3uImportUiState()
                    onSuccess(result)
                },
                onFailure = { error ->
                    _m3uImportState.value = M3uImportUiState(
                        isImporting = false,
                        errorMessage = error.message ?: error.javaClass.simpleName,
                    )
                },
            )
        }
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
