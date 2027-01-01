package dev.gyro.feature.player

import android.net.Uri
import dev.gyro.core.data.repository.DanmakuRepository
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMatch
import dev.gyro.core.model.DanmakuResult
import dev.gyro.core.model.DanmakuSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DanmakuUiState(
    val isLoading: Boolean = false,
    val items: List<DanmakuItem> = emptyList(),
    val match: DanmakuMatch? = null,
    val sourceType: DanmakuSourceType = DanmakuSourceType.NONE,
    val sourceLabel: String = "",
    val timeOffsetMs: Long = 0L,
    val lastQuery: String = "",
    val errorMessage: String? = null,
)

/** Coordinates player danmaku loading, manual search, candidate episode switching, local XML import and stale-URI protection. */
internal class DanmakuCoordinator(
    private val repository: DanmakuRepository?,
    private val scope: CoroutineScope,
    private val activeUriProvider: () -> Uri?,
    private val effectiveTitleProvider: () -> String?,
) {
    private val _state = MutableStateFlow(DanmakuUiState())
    val state: StateFlow<DanmakuUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadedMediaUri: Uri? = null
    private var loadedConfig: DanmakuConfig? = null

    fun syncForMedia(
        uri: Uri?,
        enabled: Boolean,
        config: DanmakuConfig,
    ) {
        if (uri == null) {
            if (loadedMediaUri != null) {
                loadedMediaUri = null
                loadedConfig = null
                loadJob?.cancel()
                _state.value = DanmakuUiState()
            }
            return
        }
        val configChanged = config != loadedConfig &&
            _state.value.sourceType != DanmakuSourceType.LOCAL_XML
        if (uri != loadedMediaUri) {
            loadJob?.cancel()
            loadedConfig = null
            _state.value = DanmakuUiState()
            if (!enabled) {
                loadedMediaUri = null
                return
            }
        } else if (!enabled || (!configChanged && (_state.value.isLoading || _state.value.sourceType != DanmakuSourceType.NONE))) {
            return
        } else if (configChanged) {
            loadJob?.cancel()
        }

        if (repository == null) return
        loadedMediaUri = uri
        loadedConfig = config
        val uriString = uri.toString()
        val title = effectiveTitleProvider()
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repository.loadForMedia(
                mediaUri = uriString,
                mediaTitle = title,
                config = config,
            )
            applyResultIfCurrent(uri, result, query = title.orEmpty())
        }
    }

    fun search(query: String, config: DanmakuConfig) {
        val clean = query.trim()
        val targetUri = activeUriProvider() ?: return
        val repo = repository ?: return
        if (clean.isEmpty()) return

        loadJob?.cancel()
        loadedMediaUri = targetUri
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, lastQuery = clean, errorMessage = null) }
            val result = repo.searchAndLoad(
                mediaUri = targetUri.toString(),
                query = clean,
                config = config,
            )
            applyResultIfCurrent(targetUri, result, query = clean)
        }
    }

    fun selectCandidate(candidate: DanmakuEpisodeCandidate, config: DanmakuConfig) {
        val targetUri = activeUriProvider() ?: return
        val repo = repository ?: return
        val allCandidates = _state.value.match?.candidates.orEmpty().ifEmpty { listOf(candidate) }

        loadJob?.cancel()
        loadedMediaUri = targetUri
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repo.loadFromCandidate(
                mediaUri = targetUri.toString(),
                candidate = candidate,
                allCandidates = allCandidates,
                config = config,
            )
            applyResultIfCurrent(targetUri, result, query = candidate.animeTitle)
        }
    }

    fun loadXmlUri(xmlUri: Uri) {
        val targetUri = activeUriProvider() ?: return
        val repo = repository ?: return

        loadJob?.cancel()
        loadedMediaUri = targetUri
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            val result = repo.loadFromXmlUri(
                xmlUri = xmlUri.toString(),
                mediaUri = targetUri.toString(),
            )
            applyResultIfCurrent(targetUri, result, query = _state.value.lastQuery)
        }
    }

    suspend fun loadXmlUriAndReport(xmlUri: Uri): Int {
        val targetUri = activeUriProvider() ?: return -1
        val repo = repository ?: return -1
        loadJob?.cancel()
        loadedMediaUri = targetUri
        _state.update { it.copy(isLoading = true, errorMessage = null) }
        val result = repo.loadFromXmlUri(
            xmlUri = xmlUri.toString(),
            mediaUri = targetUri.toString(),
        )
        applyResultIfCurrent(targetUri, result, query = _state.value.lastQuery)
        return if (result.errorMessage == null) result.items.size else -1
    }

    fun setTimeOffset(offsetMs: Long) {
        val targetUri = activeUriProvider()
        val clamped = offsetMs.coerceIn(-60_000L, 60_000L)
        _state.update { it.copy(timeOffsetMs = clamped) }
        if (targetUri != null && repository != null) {
            scope.launch {
                repository.saveTimeOffset(targetUri.toString(), clamped)
            }
        }
    }

    fun adjustTimeOffset(deltaMs: Long) = setTimeOffset(_state.value.timeOffsetMs + deltaMs)

    fun resetTimeOffset() = setTimeOffset(0L)

    fun clearBindingAndReload(config: DanmakuConfig) {
        val targetUri = activeUriProvider() ?: return
        val repo = repository ?: return
        loadJob?.cancel()
        loadedMediaUri = targetUri
        val title = effectiveTitleProvider()
        loadJob = scope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            repo.clearBinding(targetUri.toString())
            val result = repo.loadForMedia(
                mediaUri = targetUri.toString(),
                mediaTitle = title,
                config = config,
            )
            applyResultIfCurrent(targetUri, result, query = title.orEmpty())
        }
    }

    private fun applyResultIfCurrent(
        expectedUri: Uri,
        result: DanmakuResult,
        query: String,
    ) {
        if (activeUriProvider() != expectedUri) {
            _state.update { it.copy(isLoading = false) }
            return
        }
        _state.value = DanmakuUiState(
            isLoading = false,
            items = result.items,
            match = result.match,
            sourceType = result.sourceType,
            sourceLabel = result.sourceLabel,
            timeOffsetMs = result.timeOffsetMs,
            lastQuery = query,
            errorMessage = result.errorMessage,
        )
    }
}
