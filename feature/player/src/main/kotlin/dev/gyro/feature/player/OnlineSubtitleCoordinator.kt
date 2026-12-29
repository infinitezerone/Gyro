package dev.gyro.feature.player

import android.net.Uri
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.feature.player.component.sheet.OnlineSubtitleUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates online subtitle search, cache download, active-URI staleness guards, and UI state
 * for the Player subtitle sheet.
 */
internal class OnlineSubtitleCoordinator(
    private val repository: OnlineSubtitleRepository,
    private val scope: CoroutineScope,
    private val activeUriProvider: () -> Uri?,
    private val effectiveTitleProvider: () -> String?,
    private val durationMsProvider: () -> Long = { 0L },
    private val httpHeadersProvider: () -> String? = { null },
    private val applySubtitle: suspend (Uri, String?) -> Boolean,
) {
    private val _state = MutableStateFlow(OnlineSubtitleUiState())
    val state: StateFlow<OnlineSubtitleUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var downloadJob: Job? = null
    private var trackedMediaUri: Uri? = null

    fun prepareSearch() {
        val current = activeUriProvider()
        if (current != trackedMediaUri) {
            trackedMediaUri = current
            reset()
        }
    }

    fun search(query: String) {
        val trimmed = query.trim()
        searchJob?.cancel()
        if (trimmed.isBlank()) {
            _state.update {
                it.copy(
                    query = "",
                    isSearching = false,
                    results = emptyList(),
                    hasSearched = false,
                    errorMessage = null,
                    downloadFailed = false,
                    downloadError = null,
                )
            }
            return
        }
        val activeUri = activeUriProvider()
        trackedMediaUri = activeUri
        searchJob = scope.launch {
            _state.update {
                it.copy(
                    query = trimmed,
                    isSearching = true,
                    errorMessage = null,
                    downloadFailed = false,
                    downloadError = null,
                )
            }
            val result = repository.search(
                query = trimmed,
                mediaTitle = effectiveTitleProvider(),
                mediaUri = activeUri?.toString(),
                mediaDurationMs = durationMsProvider(),
                httpHeadersRaw = httpHeadersProvider(),
            )
            applySearchResult(result)
        }
    }

    fun downloadAndApply(item: OnlineSubtitleItem) {
        downloadJob?.cancel()
        val targetUri = activeUriProvider()
        downloadJob = scope.launch {
            _state.update {
                it.copy(
                    downloadingId = item.id,
                    downloadFailed = false,
                    downloadError = null,
                )
            }
            val cacheResult = repository.downloadToCacheResult(item, mediaTitle = effectiveTitleProvider())
            if (activeUriProvider() != targetUri) {
                _state.update { it.copy(downloadingId = null) }
                return@launch
            }
            val cachedUri = cacheResult.getOrNull()
            val applied = cachedUri != null && applySubtitle(cachedUri, item.title)
            val failureMessage = cacheResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
            _state.update {
                it.copy(
                    downloadingId = null,
                    loadedId = if (applied) item.id else it.loadedId,
                    loadedItem = if (applied) item else it.loadedItem,
                    downloadFailed = !applied,
                    downloadError = if (applied) null else failureMessage,
                )
            }
        }
    }

    fun reset() {
        searchJob?.cancel()
        downloadJob?.cancel()
        _state.value = OnlineSubtitleUiState()
    }

    private fun applySearchResult(result: OnlineSubtitleSearchResult) {
        _state.update { current ->
            when (result) {
                is OnlineSubtitleSearchResult.Success -> current.copy(
                    isSearching = false,
                    results = result.items,
                    sourceStatuses = result.sourceStatuses,
                    hasSearched = true,
                    usedKeywordSearch = result.usedKeywordSearch,
                    noEnabledSources = false,
                    errorMessage = null,
                )
                is OnlineSubtitleSearchResult.Error -> current.copy(
                    isSearching = false,
                    results = emptyList(),
                    sourceStatuses = emptyList(),
                    hasSearched = true,
                    noEnabledSources = false,
                    errorMessage = result.message,
                )
                OnlineSubtitleSearchResult.NoEnabledSources -> current.copy(
                    isSearching = false,
                    results = emptyList(),
                    sourceStatuses = emptyList(),
                    hasSearched = true,
                    noEnabledSources = true,
                    errorMessage = null,
                )
            }
        }
    }
}
