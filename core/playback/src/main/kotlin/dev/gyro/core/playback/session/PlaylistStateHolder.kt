package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Mutable application-scoped queue holder owned by `:core:domain`.
 *
 * External modules depend only on the read-only [Playlist] view; all mutators are `internal` to
 * `:core:domain` so every queue change passes through [DefaultPlaybackSession].
 */
internal class PlaylistStateHolder : Playlist, QueueController {

    private val _items = MutableStateFlow<List<VideoMediaItem>>(emptyList())
    override val items: StateFlow<List<VideoMediaItem>> = _items.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    override val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _repeatMode = MutableStateFlow(PlaylistRepeatMode.SEQUENTIAL)
    override val repeatMode: StateFlow<PlaylistRepeatMode> = _repeatMode.asStateFlow()

    @Synchronized
    internal fun setRepeatMode(mode: PlaylistRepeatMode) {
        _repeatMode.value = mode
    }

    override val hasAutoAdvanceTarget: Boolean
        @Synchronized get() = when (_repeatMode.value) {
            PlaylistRepeatMode.STOP -> false
            PlaylistRepeatMode.SEQUENTIAL -> hasNext
            PlaylistRepeatMode.LOOP_ALL -> currentItem != null
            PlaylistRepeatMode.LOOP_ONE -> currentItem != null
        }

    @Synchronized
    internal fun setPlaylist(newItems: List<VideoMediaItem>, startIndex: Int) {
        _items.value = newItems
        _currentIndex.value = startIndex.coerceIn(-1, newItems.size - 1)
    }

    override val currentItem: VideoMediaItem?
        @Synchronized get() {
            val idx = _currentIndex.value
            val list = _items.value
            return if (idx in list.indices) list[idx] else null
        }

    override val hasPrevious: Boolean
        @Synchronized get() = _currentIndex.value > 0

    override val hasNext: Boolean
        @Synchronized get() {
            val idx = _currentIndex.value
            val list = _items.value
            return idx >= 0 && idx < list.size - 1
        }

    @Synchronized
    internal fun playNext(): VideoMediaItem? {
        val list = _items.value
        val idx = _currentIndex.value
        if (list.isEmpty() || idx < 0) return null
        if (idx < list.size - 1) {
            _currentIndex.value = idx + 1
            return currentItem
        }
        // Manual 'next' wraps to the beginning in playlist loop; single-track loop still advances to the next episode.
        if (_repeatMode.value == PlaylistRepeatMode.LOOP_ALL) {
            _currentIndex.value = 0
            return currentItem
        }
        return null
    }

    /** Auto-advance after finishing: single returns null, single-track loop replays current, the rest call playNext. */
    @Synchronized
    internal fun autoAdvance(): VideoMediaItem? = when (_repeatMode.value) {
        PlaylistRepeatMode.STOP -> null
        PlaylistRepeatMode.LOOP_ONE -> currentItem
        PlaylistRepeatMode.SEQUENTIAL,
        PlaylistRepeatMode.LOOP_ALL -> playNext()
    }

    @Synchronized
    internal fun playPrevious(): VideoMediaItem? {
        if (!hasPrevious) return null
        _currentIndex.value -= 1
        return currentItem
    }

    @Synchronized
    internal fun playAtIndex(index: Int): VideoMediaItem? {
        val list = _items.value
        if (index !in list.indices) return null
        _currentIndex.value = index
        return list[index]
    }

    @Synchronized
    internal fun setSingle(
        uriString: String,
        displayName: String,
        thumbnailUrl: String? = null,
        httpHeaders: Map<String, String> = emptyMap(),
    ) {
        val item = VideoMediaItem(
            id = System.currentTimeMillis(),
            uriString = uriString,
            displayName = displayName,
            durationMs = 0L,
            sizeBytes = 0L,
            width = 0,
            height = 0,
            dateModified = 0L,
            folderName = "",
            thumbnailUrl = thumbnailUrl,
            httpHeaders = httpHeaders,
        )
        _items.value = listOf(item)
        _currentIndex.value = 0
    }

    @Synchronized
    internal fun setSingle(
        uri: Uri,
        displayName: String,
        thumbnailUrl: String? = null,
        httpHeaders: Map<String, String> = emptyMap(),
    ) {
        setSingle(uri.toString(), displayName, thumbnailUrl, httpHeaders)
    }

    @Synchronized
    override fun insertNext(item: VideoMediaItem): Boolean {
        val currentList = _items.value
        val cur = _currentIndex.value
        val updated = currentList.toMutableList()
        if (currentList.isEmpty() || cur !in currentList.indices) {
            updated.add(item)
        } else {
            updated.add(cur + 1, item)
        }
        _items.value = updated
        return true
    }

    @Synchronized
    override fun enqueue(item: VideoMediaItem): Boolean {
        _items.value = _items.value + item
        return true
    }

    @Synchronized
    override fun removeAt(index: Int): Boolean {
        val currentList = _items.value
        val cur = _currentIndex.value
        if (index !in currentList.indices || index == cur) {
            return false
        }
        val updated = currentList.toMutableList()
        updated.removeAt(index)
        _items.value = updated
        if (index < cur) {
            _currentIndex.value = cur - 1
        }
        return true
    }

    @Synchronized
    override fun moveItem(fromIndex: Int, toIndex: Int): Boolean {
        val currentList = _items.value
        if (fromIndex !in currentList.indices || toIndex !in currentList.indices) {
            return false
        }
        if (fromIndex == toIndex) {
            return true
        }
        val updated = currentList.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        _items.value = updated

        val cur = _currentIndex.value
        _currentIndex.value = when {
            cur == fromIndex -> toIndex
            fromIndex < cur && cur <= toIndex -> cur - 1
            toIndex <= cur && cur < fromIndex -> cur + 1
            else -> cur
        }
        return true
    }

    @Synchronized
    internal fun clear() {
        _items.value = emptyList()
        _currentIndex.value = -1
    }
}
