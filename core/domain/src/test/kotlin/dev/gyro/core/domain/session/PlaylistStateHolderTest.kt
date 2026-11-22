package dev.gyro.core.domain.session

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
}
