package dev.gyro.core.playback.session

import dev.gyro.core.model.VideoMediaItem

/**
 * Dynamic playback queue editor exposed through [PlaybackSession.queue].
 */
interface QueueController {
    /** Inserts [item] immediately after the current playing item, or appends when idle. */
    fun insertNext(item: VideoMediaItem): Boolean

    /** Appends [item] to the end of the queue without changing the current playing item. */
    fun enqueue(item: VideoMediaItem): Boolean

    /** Removes the item at [index], refusing to remove the currently playing item. */
    fun removeAt(index: Int): Boolean

    /** Moves an item from [fromIndex] to [toIndex] while keeping the current item selected. */
    fun moveItem(fromIndex: Int, toIndex: Int): Boolean
}
