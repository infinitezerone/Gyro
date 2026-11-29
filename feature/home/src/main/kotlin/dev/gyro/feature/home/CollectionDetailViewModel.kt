package dev.gyro.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.domain.usecase.CreateFavoriteFolderUseCase
import dev.gyro.core.domain.usecase.DeleteFavoriteUseCase
import dev.gyro.core.domain.usecase.MoveFavoriteUseCase
import dev.gyro.core.domain.usecase.ObserveFavoriteChildrenUseCase
import dev.gyro.core.domain.usecase.ObserveFavoritesAllUseCase
import dev.gyro.core.domain.usecase.RenameFavoriteUseCase
import dev.gyro.core.model.FavoriteNode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CollectionDetailUiState(
    val title: String,
    val children: List<FavoriteNode> = emptyList(),
    val allFolders: List<FavoriteNode> = emptyList(),
    val childCounts: Map<String, Int> = emptyMap(),
    val isLoading: Boolean = false,
)

@HiltViewModel(assistedFactory = CollectionDetailViewModel.Factory::class)
class CollectionDetailViewModel @AssistedInject constructor(
    @Assisted("folderId") private val folderId: String,
    @Assisted("initialTitle") private val initialTitle: String,
    observeChildren: ObserveFavoriteChildrenUseCase,
    observeAll: ObserveFavoritesAllUseCase,
    private val createFolderUseCase: CreateFavoriteFolderUseCase,
    private val renameUseCase: RenameFavoriteUseCase,
    private val moveUseCase: MoveFavoriteUseCase,
    private val deleteUseCase: DeleteFavoriteUseCase,
) : ViewModel() {

    val state: StateFlow<CollectionDetailUiState> = combine(
        observeChildren(folderId),
        observeAll(),
    ) { children, all ->
        val currentTitle = all.firstOrNull { it.id == folderId }?.title ?: initialTitle
        CollectionDetailUiState(
            title = currentTitle,
            children = children,
            allFolders = all.filter { it.isFolder },
            childCounts = all.mapNotNull { it.parentId }.groupingBy { it }.eachCount(),
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CollectionDetailUiState(title = initialTitle, isLoading = true),
    )

    fun createFolder(title: String, onCreated: (FavoriteNode) -> Unit = {}) {
        viewModelScope.launch {
            onCreated(createFolderUseCase(folderId, title))
        }
    }

    fun rename(id: String, title: String) {
        viewModelScope.launch { renameUseCase(id, title) }
    }

    fun move(id: String, newParentId: String?) {
        viewModelScope.launch { moveUseCase(id, newParentId) }
    }

    fun delete(id: String) {
        viewModelScope.launch { deleteUseCase(id) }
    }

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

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("folderId") folderId: String,
            @Assisted("initialTitle") initialTitle: String,
        ): CollectionDetailViewModel
    }
}
