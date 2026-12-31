package dev.gyro.feature.player

import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Coordinates player-initiated offline downloads and the HLS variant picker dialog lifecycle.
 *
 * Scoped to the Player ViewModel's coroutine scope; the actual transfer queue remains owned by
 * [DownloadRepository].
 */
internal class PlayerDownloadCoordinator(
    private val downloadRepository: DownloadRepository?,
    private val scope: CoroutineScope,
    private val playlistItemsProvider: () -> List<VideoMediaItem>,
) {
    private val _downloadEvents = Channel<PlayerDownloadEvent>(Channel.BUFFERED)
    val downloadEvents: Flow<PlayerDownloadEvent> = _downloadEvents.receiveAsFlow()

    private val _hlsDownloadPicker = MutableStateFlow<PlayerHlsDownloadPicker?>(null)
    val hlsDownloadPicker: StateFlow<PlayerHlsDownloadPicker?> = _hlsDownloadPicker

    private var hlsProbeJob: Job? = null

    /** Queue a downloadable playlist entry (direct HTTP(S) file or playable remote reference). */
    fun downloadPlaylistItem(index: Int) {
        val repository = downloadRepository ?: return
        val item = playlistItemsProvider().getOrNull(index) ?: return
        if (!isDownloadablePlaybackItem(item)) return
        if (StreamUrlParser.isHlsPlaylistUrl(item.uriString)) {
            startHlsDownloadProbe(repository, item)
            return
        }
        scope.launch {
            val result = runCatching { enqueuePlaylistItemDownload(repository, item) }
            if (result.isSuccess) {
                _downloadEvents.send(PlayerDownloadEvent.Queued)
            } else {
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    fun dismissHlsDownloadPicker() {
        hlsProbeJob?.cancel()
        hlsProbeJob = null
        _hlsDownloadPicker.value = null
    }

    fun selectHlsDownloadVariant(variant: HlsResolvedVariant) {
        val repository = downloadRepository ?: return
        val item = _hlsDownloadPicker.value?.item ?: return
        _hlsDownloadPicker.value = null
        scope.launch {
            try {
                repository.enqueueHlsUrl(
                    url = item.uriString,
                    variantUrl = variant.variant.url,
                    displayName = item.displayName,
                    estimatedBytes = variant.estimatedBytes ?: -1L,
                    headers = item.httpHeaders,
                )
                _downloadEvents.send(PlayerDownloadEvent.Queued)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    private fun startHlsDownloadProbe(repository: DownloadRepository, item: VideoMediaItem) {
        hlsProbeJob?.cancel()
        _hlsDownloadPicker.value = PlayerHlsDownloadPicker.Probing(item)
        hlsProbeJob = scope.launch {
            try {
                when (val probe = repository.probeHlsUrl(item.uriString, item.httpHeaders)) {
                    is HlsProbeResult.ReadySingle -> {
                        _hlsDownloadPicker.value = null
                        repository.enqueueHlsUrl(
                            url = item.uriString,
                            variantUrl = probe.targetUrl,
                            displayName = item.displayName,
                            estimatedBytes = probe.estimatedBytes ?: -1L,
                            headers = item.httpHeaders,
                        )
                        _downloadEvents.send(PlayerDownloadEvent.Queued)
                    }
                    is HlsProbeResult.ReadyMaster -> {
                        _hlsDownloadPicker.value = PlayerHlsDownloadPicker.Ready(item, probe.variants)
                    }
                    HlsProbeResult.LiveNotSupported -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.LiveUnsupported)
                    }
                    is HlsProbeResult.UnsupportedEncryption -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.UnsupportedEncryption(probe.method))
                    }
                    is HlsProbeResult.Failed -> {
                        _hlsDownloadPicker.value = null
                        _downloadEvents.send(PlayerDownloadEvent.ProbeFailed)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _hlsDownloadPicker.value = null
                _downloadEvents.send(PlayerDownloadEvent.Failed)
            }
        }
    }

    private suspend fun enqueuePlaylistItemDownload(
        repository: DownloadRepository,
        item: VideoMediaItem,
    ) {
        val uri = item.uriString
        if (StreamUrlParser.isDirectFileDownloadUrl(uri)) {
            repository.enqueueUrl(
                url = uri,
                displayName = item.displayName,
                totalBytes = item.sizeBytes.takeIf { it > 0L } ?: -1L,
                headers = item.httpHeaders,
            )
            return
        }
        val type = RemoteUri.type(uri) ?: error("Unsupported playlist download URI")
        val sourceId = RemoteUri.sourceId(uri) ?: error("Missing remote source id")
        val path = RemoteUri.path(uri) ?: error("Missing remote path")
        require(VideoFileTypes.isPlayableVideo(path.substringAfterLast('/'))) {
            "Not a playable remote video"
        }
        repository.enqueue(
            sourceId = sourceId,
            sourceType = type,
            path = path,
            totalBytes = item.sizeBytes.takeIf { it > 0L } ?: -1L,
        )
    }
}

sealed interface PlayerDownloadEvent {
    data object Queued : PlayerDownloadEvent
    data object LiveUnsupported : PlayerDownloadEvent
    data class UnsupportedEncryption(val method: String) : PlayerDownloadEvent
    data object ProbeFailed : PlayerDownloadEvent
    data object Failed : PlayerDownloadEvent
}

sealed interface PlayerHlsDownloadPicker {
    val item: VideoMediaItem

    data class Probing(override val item: VideoMediaItem) : PlayerHlsDownloadPicker
    data class Ready(
        override val item: VideoMediaItem,
        val variants: List<HlsResolvedVariant>,
    ) : PlayerHlsDownloadPicker
}
