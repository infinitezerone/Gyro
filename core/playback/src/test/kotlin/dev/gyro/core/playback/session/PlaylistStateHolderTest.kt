package dev.gyro.core.playback.session

import android.net.TestUri
import dev.gyro.core.model.VideoMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistStateHolderTest {

    private fun createItem(id: Long, name: String): VideoMediaItem {
        return VideoMediaItem(
            id = id,
            uriString = "content://media/external/video/media/$id",
            displayName = name,
            durationMs = 60_000L,
            sizeBytes = 1000L,
            width = 1920,
            height = 1080,
            dateModified = 1000L,
            folderName = "Anime"
        )
    }

    @Test
    fun testPlaylistNavigation() {
        val manager = PlaylistStateHolder()
        val items = listOf(
            createItem(1, "Episode 01.mkv"),
            createItem(2, "Episode 02.mkv"),
            createItem(3, "Episode 03.mkv")
        )

        manager.setPlaylist(items, 0)
        assertEquals(0, manager.currentIndex.value)
        assertEquals("Episode 01.mkv", manager.currentItem?.displayName)
        assertFalse(manager.hasPrevious)
        assertTrue(manager.hasNext)

        val next1 = manager.playNext()
        assertEquals("Episode 02.mkv", next1?.displayName)
        assertEquals(1, manager.currentIndex.value)
        assertTrue(manager.hasPrevious)
        assertTrue(manager.hasNext)

        val next2 = manager.playNext()
        assertEquals("Episode 03.mkv", next2?.displayName)
        assertEquals(2, manager.currentIndex.value)
        assertTrue(manager.hasPrevious)
        assertFalse(manager.hasNext)

        assertNull(manager.playNext())
        assertEquals(2, manager.currentIndex.value)

        val prev1 = manager.playPrevious()
        assertEquals("Episode 02.mkv", prev1?.displayName)
        assertEquals(1, manager.currentIndex.value)

        val jump = manager.playAtIndex(0)
        assertEquals("Episode 01.mkv", jump?.displayName)
        assertEquals(0, manager.currentIndex.value)
    }

    @Test
    fun testSetSingleAndClear() {
        val manager = PlaylistStateHolder()
        manager.setSingle(TestUri("content://doc/1"), "Single Movie.mp4")

        assertEquals(1, manager.items.value.size)
        assertEquals(0, manager.currentIndex.value)
        assertEquals("Single Movie.mp4", manager.currentItem?.displayName)
        assertFalse(manager.hasPrevious)
        assertFalse(manager.hasNext)

        manager.clear()
        assertTrue(manager.items.value.isEmpty())
        assertEquals(-1, manager.currentIndex.value)
        assertNull(manager.currentItem)
    }

    @Test
    fun testStopRepeatModeDoesNotAutoAdvance() {
        val manager = PlaylistStateHolder()
        val items = listOf(
            createItem(1, "Episode 01.mkv"),
            createItem(2, "Episode 02.mkv")
        )
        manager.setPlaylist(items, 0)
        manager.setRepeatMode(PlaylistRepeatMode.STOP)

        assertFalse(manager.hasAutoAdvanceTarget)
        assertNull("STOP mode should not auto advance to next episode", manager.autoAdvance())
        assertEquals("Current item stays unchanged on stopped auto advance", 0, manager.currentIndex.value)

        // Manual playNext still proceeds
        val next = manager.playNext()
        assertEquals("Episode 02.mkv", next?.displayName)
        assertEquals(1, manager.currentIndex.value)
    }

    @Test
    fun insertNext_insertsAfterCurrentIndexWithoutChangingCurrentIndex() {
        val manager = PlaylistStateHolder()
        val a = createItem(1, "Episode 01.mkv")
        val b = createItem(2, "Episode 02.mkv")
        val c = createItem(3, "Episode 03.mkv")
        val inserted = createItem(4, "Episode 04.mkv")
        manager.setPlaylist(listOf(a, b, c), startIndex = 1)

        assertTrue(manager.insertNext(inserted))

        assertEquals(listOf(a, b, inserted, c), manager.items.value)
        assertEquals(1, manager.currentIndex.value)
        assertEquals(b, manager.currentItem)
    }

    @Test
    fun insertNext_onEmptyQueueAppendsWithoutChangingCurrentIndex() {
        val manager = PlaylistStateHolder()
        val first = createItem(1, "Episode 01.mkv")

        assertTrue(manager.insertNext(first))

        assertEquals(listOf(first), manager.items.value)
        assertEquals(-1, manager.currentIndex.value)
    }

    @Test
    fun enqueue_appendsToEndWithoutChangingCurrentIndex() {
        val manager = PlaylistStateHolder()
        val a = createItem(1, "Episode 01.mkv")
        val b = createItem(2, "Episode 02.mkv")
        val tail = createItem(3, "Episode 03.mkv")
        manager.setPlaylist(listOf(a, b), startIndex = 0)

        assertTrue(manager.enqueue(tail))

        assertEquals(listOf(a, b, tail), manager.items.value)
        assertEquals(0, manager.currentIndex.value)
        assertEquals(a, manager.currentItem)
    }

    @Test
    fun removeAt_handlesBeforeCurrent_afterCurrent_onCurrent_andOutOfBounds() {
        val manager = PlaylistStateHolder()
        val a = createItem(1, "Episode 01.mkv")
        val b = createItem(2, "Episode 02.mkv")
        val c = createItem(3, "Episode 03.mkv")
        val d = createItem(4, "Episode 04.mkv")
        manager.setPlaylist(listOf(a, b, c, d), startIndex = 2) // current = c

        // Cannot remove currently playing item or out-of-bounds indices
        assertFalse(manager.removeAt(2))
        assertFalse(manager.removeAt(-1))
        assertFalse(manager.removeAt(4))
        assertEquals(listOf(a, b, c, d), manager.items.value)
        assertEquals(2, manager.currentIndex.value)

        // Removing after currentIndex preserves currentIndex
        assertTrue(manager.removeAt(3))
        assertEquals(listOf(a, b, c), manager.items.value)
        assertEquals(2, manager.currentIndex.value)
        assertEquals(c, manager.currentItem)

        // Removing before currentIndex decrements currentIndex
        assertTrue(manager.removeAt(0))
        assertEquals(listOf(b, c), manager.items.value)
        assertEquals(1, manager.currentIndex.value)
        assertEquals(c, manager.currentItem)
    }

    @Test
    fun moveItem_updatesCurrentIndexAcrossAllDirectionsAndGuardsInvalidMoves() {
        val manager = PlaylistStateHolder()
        val a = createItem(1, "Episode 01.mkv")
        val b = createItem(2, "Episode 02.mkv")
        val c = createItem(3, "Episode 03.mkv")
        val d = createItem(4, "Episode 04.mkv")
        manager.setPlaylist(listOf(a, b, c, d), startIndex = 1) // [a, b*, c, d]

        // Out-of-bounds returns false
        assertFalse(manager.moveItem(-1, 1))
        assertFalse(manager.moveItem(0, 4))

        // Same index is a no-op returning true
        assertTrue(manager.moveItem(1, 1))
        assertEquals(listOf(a, b, c, d), manager.items.value)
        assertEquals(1, manager.currentIndex.value)

        // Move item from after currentIndex (3) to before currentIndex (0): currentIndex shifts +1
        assertTrue(manager.moveItem(3, 0)) // [d, a, b*, c]
        assertEquals(listOf(d, a, b, c), manager.items.value)
        assertEquals(2, manager.currentIndex.value)
        assertEquals(b, manager.currentItem)

        // Move item from before currentIndex (0) to after currentIndex (3): currentIndex shifts -1
        assertTrue(manager.moveItem(0, 3)) // [a, b*, c, d]
        assertEquals(listOf(a, b, c, d), manager.items.value)
        assertEquals(1, manager.currentIndex.value)
        assertEquals(b, manager.currentItem)

        // Move current item itself (1 -> 3): currentIndex moves to toIndex (3)
        assertTrue(manager.moveItem(1, 3)) // [a, c, d, b*]
        assertEquals(listOf(a, c, d, b), manager.items.value)
        assertEquals(3, manager.currentIndex.value)
        assertEquals(b, manager.currentItem)
    }
}
