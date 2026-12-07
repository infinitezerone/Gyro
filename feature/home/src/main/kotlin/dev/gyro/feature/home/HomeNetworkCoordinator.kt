package dev.gyro.feature.home

import android.net.Uri
import androidx.core.net.toUri
import dev.gyro.core.data.remote.RemoteConnectionStatus
import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.domain.usecase.DeleteRemoteSourceUseCase
import dev.gyro.core.domain.usecase.TestRemoteSourceUseCase
import dev.gyro.core.model.M3uEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

sealed interface ResolvedStreamMedia {
    data class Single(
        val uri: Uri,
        val headers: Map<String, String> = emptyMap(),
    ) : ResolvedStreamMedia

    data class Playlist(
        val entries: List<M3uEntry>,
        val items: List<VideoMediaItem>,
        val firstHeaders: Map<String, String>,
    ) : ResolvedStreamMedia
}

/**
 * 首页远程媒体与直链/M3U 解析协调器：负责远程服务器连通性刷新与流/本地播单解析。
 */
class HomeNetworkCoordinator @Inject constructor(
    private val remoteSourceRepository: RemoteSourceRepository,
    private val deleteRemoteSourceUseCase: DeleteRemoteSourceUseCase,
    private val testRemoteSourceUseCase: TestRemoteSourceUseCase,
    private val m3uImportRepository: M3uImportRepository,
    remoteConnectionStatusStore: RemoteConnectionStatusStore = RemoteConnectionStatusStore(),
) {
    val remoteConnectionStatuses: StateFlow<Map<String, RemoteConnectionStatus>> =
        remoteConnectionStatusStore.statuses

    private val _isRefreshingRemoteSources = MutableStateFlow(false)
    val isRefreshingRemoteSources: StateFlow<Boolean> = _isRefreshingRemoteSources.asStateFlow()

    private val _isResolvingStream = MutableStateFlow(false)
    val isResolvingStream: StateFlow<Boolean> = _isResolvingStream.asStateFlow()

    fun remoteSources(scope: CoroutineScope): StateFlow<List<RemoteSource>> =
        remoteSourceRepository.observeSources()
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

    suspend fun deleteRemoteSource(id: String) {
        deleteRemoteSourceUseCase(id)
    }

    suspend fun testRemoteSource(source: RemoteSource) {
        try {
            testRemoteSourceUseCase(source, preserveExistingPassword = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 状态已由 TestRemoteSourceUseCase 写入 statusStore
        }
    }

    suspend fun refreshRemoteSources(sources: List<RemoteSource>, includeLocal: Boolean = true) {
        if (_isRefreshingRemoteSources.value) return
        val targets = sources.filter { includeLocal || !it.isLocalAddress }
        if (targets.isEmpty()) return
        _isRefreshingRemoteSources.value = true
        try {
            supervisorScope {
                targets.map { source ->
                    async { testRemoteSource(source) }
                }.awaitAll()
            }
        } finally {
            _isRefreshingRemoteSources.value = false
        }
    }

    /**
     * 解析用户输入的网络直链或 M3U/M3U8 地址。
     * 返回 `null` 表示当前已有解析任务在进行中，调用方应忽略重复提交。
     */
    suspend fun resolveNetworkLink(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ResolvedStreamMedia? {
        val targetUri = url.toUri()
        if (!StreamUrlParser.isLikelyPlaylistUrl(url)) {
            return ResolvedStreamMedia.Single(uri = targetUri, headers = headers)
        }
        if (_isResolvingStream.value) return null
        _isResolvingStream.value = true
        return try {
            val doc = runCatching {
                m3uImportRepository.loadFromUrl(url, headers)
            }.getOrNull()
            val entries = doc?.parsed?.entries.orEmpty()
            if (entries.isNotEmpty() && !doc!!.parsed.isHlsMediaPlaylist) {
                ResolvedStreamMedia.Playlist(
                    entries = entries,
                    items = entries.map { it.toPlaylistMediaItem() },
                    firstHeaders = entries.first().httpHeaders.ifEmpty { headers },
                )
            } else {
                ResolvedStreamMedia.Single(uri = targetUri, headers = headers)
            }
        } finally {
            _isResolvingStream.value = false
        }
    }

    suspend fun resolveLocalFileUri(uri: Uri, displayName: String? = null): ResolvedStreamMedia {
        if (!isPlaylistFile(uri, displayName)) {
            return ResolvedStreamMedia.Single(uri = uri)
        }
        val doc = runCatching { m3uImportRepository.loadFromUri(uri) }.getOrNull()
        val entries = doc?.parsed?.entries.orEmpty()
        return if (entries.isNotEmpty() && !doc!!.parsed.isHlsMediaPlaylist) {
            ResolvedStreamMedia.Playlist(
                entries = entries,
                items = entries.map { it.toPlaylistMediaItem() },
                firstHeaders = entries.first().httpHeaders,
            )
        } else {
            ResolvedStreamMedia.Single(uri = uri)
        }
    }

    companion object {
        internal fun isPlaylistFile(uri: Uri, displayName: String? = null): Boolean {
            val fileName = (displayName ?: uri.lastPathSegment ?: uri.toString())
                .substringAfterLast('/')
                .lowercase()
            return fileName.endsWith(".m3u") || fileName.endsWith(".m3u8")
        }
    }
}

private fun M3uEntry.toPlaylistMediaItem(): VideoMediaItem = VideoMediaItem(
    id = url.hashCode().toLong(),
    uriString = url,
    displayName = title,
    durationMs = 0L,
    sizeBytes = 0L,
    width = 0,
    height = 0,
    dateModified = 0L,
    folderName = groupTitle.orEmpty(),
)
