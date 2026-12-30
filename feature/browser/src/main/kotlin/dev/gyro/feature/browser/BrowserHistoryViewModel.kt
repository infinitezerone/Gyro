package dev.gyro.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.model.BrowserHistoryEntry
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Transient confirmation events emitted after mutating browser history. */
enum class BrowserHistoryNotice {
    REMOVED,
    CLEARED,
}

/**
 * ViewModel for the standalone browser visit history screen.
 */
@HiltViewModel
class BrowserHistoryViewModel @Inject constructor(
    private val browserHistoryRepository: BrowserHistoryRepository,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _notices = Channel<BrowserHistoryNotice>(Channel.BUFFERED)
    val notices: Flow<BrowserHistoryNotice> = _notices.receiveAsFlow()

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val entries: StateFlow<List<BrowserHistoryEntry>> =
        _searchQuery
            .map { it.trim() }
            .distinctUntilChanged()
            .debounce { query -> if (query.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
            .flatMapLatest { trimmed ->
                if (trimmed.isEmpty()) {
                    browserHistoryRepository.observeHistory()
                } else {
                    browserHistoryRepository.searchHistory(trimmed)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun deleteItem(url: String) {
        viewModelScope.launch {
            browserHistoryRepository.deleteByUrl(url)
            _notices.send(BrowserHistoryNotice.REMOVED)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            browserHistoryRepository.clearAll()
            _notices.send(BrowserHistoryNotice.CLEARED)
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 200L
    }
}
