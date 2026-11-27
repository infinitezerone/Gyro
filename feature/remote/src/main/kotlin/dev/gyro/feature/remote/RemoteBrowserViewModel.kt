package dev.gyro.feature.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gyro.core.domain.usecase.BrowseRemoteDirectoryUseCase
import dev.gyro.core.domain.usecase.GetRemoteSourceUseCase
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 远程目录列表排序；文件夹恒在文件之前，目录内按所选序排列。 */
enum class RemoteSortOrder { NAME_ASC, NAME_DESC, LATEST_DESC }

data class RemoteBrowserUiState(
    val source: RemoteSource? = null,
    /** 目录栈：栈顶为当前目录；根目录为空栈。 */
    val pathStack: List<String> = emptyList(),
    val entries: List<RemoteFileEntry> = emptyList(),
    val isLoading: Boolean = false,
    /** 用户下拉刷新进行中：列表保持可见，刷新交给下拉指示器表达。 */
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val sortOrder: RemoteSortOrder = RemoteSortOrder.NAME_ASC,
) {
    val currentPath: String get() = pathStack.lastOrNull().orEmpty()

    /** 面包屑显示的路径标签。 */
    val pathLabel: String
        get() = if (pathStack.isEmpty()) "/" else "/" + pathStack.joinToString("/") { it.trim('/') }

    /** 当前目录名（顶栏标题用；根目录回退为来源名）。 */
    val currentFolderName: String
        get() = currentPath.trim('/').substringAfterLast('/')
}

@HiltViewModel(assistedFactory = RemoteBrowserViewModel.Factory::class)
class RemoteBrowserViewModel @AssistedInject constructor(
    private val browseDirectory: BrowseRemoteDirectoryUseCase,
    private val getSource: GetRemoteSourceUseCase,
    @Assisted("sourceId") val sourceId: String,
    @Assisted("initialPath") initialPath: String?,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("sourceId") sourceId: String,
            @Assisted("initialPath") initialPath: String?,
        ): RemoteBrowserViewModel
    }

    private val _state = MutableStateFlow(
        RemoteBrowserUiState(pathStack = initialPath.toPathStack())
    )
    val state: StateFlow<RemoteBrowserUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // source 必须进 state：播放 URI 的 scheme（gyrodav/gyrosmb）取自它的 type，
            // 拿不到时 UI 会回退成 SMB，把 WebDAV 源误路由进 SMB 中继。
            val source = getSource(sourceId)
            _state.update { it.copy(source = source) }
            showCachedThenRefresh()
        }
    }

    /** 收藏夹目录快捷方式直达：把初始路径展开成完整目录栈。 */
    private fun String?.toPathStack(): List<String> {
        val segments = orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return emptyList()
        return segments.indices.map { i -> "/" + segments.take(i + 1).joinToString("/") }
    }

    fun navigateTo(path: String) {
        _state.update { it.copy(pathStack = it.pathStack + path) }
        showCachedThenRefresh()
    }

    fun goUp() {
        _state.update { it.copy(pathStack = it.pathStack.dropLast(1)) }
        showCachedThenRefresh()
    }

    /** 切换排序：立即对现有列表重排（不必重新请求远端）。 */
    fun setSortOrder(order: RemoteSortOrder) {
        _state.update { it.copy(sortOrder = order, entries = sortEntries(it.entries, order)) }
    }

    /** 用户下拉刷新：远端目录内容可能已变化，重列当前目录；失败时保留现有列表。 */
    fun refreshFromUser() = refreshInternal(userInitiated = true)

    /**
     * 秒开路径：有缓存先渲染（不闪加载态），随后后台静默刷新；无缓存才走全屏加载。
     * 静默刷新失败保留缓存渲染的列表——手里的内容仍然有效。
     */
    private fun showCachedThenRefresh() {
        viewModelScope.launch {
            val cached = browseDirectory.peek(sourceId, _state.value.currentPath)
            if (cached != null) {
                _state.update { it.copy(entries = cached, isLoading = false, errorMessage = null) }
                refreshInternal(userInitiated = false, silent = true)
            } else {
                refreshInternal(userInitiated = false)
            }
        }
    }

    fun refresh() = refreshInternal(userInitiated = false)

    private fun refreshInternal(userInitiated: Boolean, silent: Boolean = false) {
        if (sourceId.isEmpty()) return
        viewModelScope.launch {
            _state.update {
                when {
                    silent -> it.copy(errorMessage = null)
                    userInitiated -> it.copy(isRefreshing = true, errorMessage = null)
                    else -> it.copy(isLoading = true, errorMessage = null)
                }
            }
            try {
                val entries = browseDirectory(sourceId, _state.value.currentPath)
                _state.update {
                    it.copy(
                        entries = sortEntries(entries, it.sortOrder),
                        isLoading = false,
                        isRefreshing = false,
                    )
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        // 下拉/静默刷新失败不清空列表——用户手里已有的目录内容仍然有效。
                        entries = if (userInitiated || silent) it.entries else emptyList(),
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = t.message ?: t.javaClass.simpleName,
                    )
                }
            }
        }
    }

    private companion object {
        fun sortEntries(entries: List<RemoteFileEntry>, order: RemoteSortOrder): List<RemoteFileEntry> {
            val (folders, files) = entries.partition { it.isDirectory }
            val comparator: Comparator<RemoteFileEntry> = when (order) {
                RemoteSortOrder.NAME_ASC -> compareBy { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.NAME_DESC -> compareByDescending { it.name.lowercase(Locale.ROOT) }
                RemoteSortOrder.LATEST_DESC -> compareByDescending { it.lastModifiedMs }
            }
            return folders.sortedWith(comparator) + files.sortedWith(comparator)
        }
    }
}
