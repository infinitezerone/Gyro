package dev.gyro.core.playback.session

import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.flow.StateFlow

/**
 * Read-only view of the playback queue owned by `:core:domain`.
 *
 * Callers observe [items] and [currentIndex]; cursor mutations happen exclusively through
 * [PlaybackSession] (`load` / `navigate`)
 * so queue traversal and session resume logic never diverge.
 */
interface Playlist {
    val items: StateFlow<List<VideoMediaItem>>
    val currentIndex: StateFlow<Int>
    val currentItem: VideoMediaItem?
    val hasNext: Boolean
    val hasPrevious: Boolean
    val repeatMode: StateFlow<PlaylistRepeatMode>
    /** Whether there is a next action after finishing (including single-track loop / playlist loop). */
    val hasAutoAdvanceTarget: Boolean
}
