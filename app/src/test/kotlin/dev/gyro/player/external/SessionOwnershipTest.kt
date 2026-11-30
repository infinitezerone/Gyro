package dev.gyro.player.external

import dev.gyro.core.model.VideoMediaItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionOwnershipTest {

    private fun item(uri: String) = VideoMediaItem(
        id = 1L,
        uriString = uri,
        displayName = uri.substringAfterLast('/'),
        durationMs = 1_000L,
        sizeBytes = 0L,
        width = 0,
        height = 0,
        dateModified = 0L,
        folderName = "test",
    )

    @Test
    fun `a single-item request owns the session while its uri is present`() {
        val uri = "content://media/external/video/media/269"
        assertTrue(playlistContainsUri(listOf(item(uri)), uri))
        assertFalse(playlistContainsUri(emptyList(), uri))
    }

    @Test
    fun `a playlist request still owns the session after advancing within it`() {
        val first = "content://media/external/video/media/269"
        val second = "content://media/external/video/media/482"
        // 请求以 first 为入口，换集后列表里仍含 first —— 归属不变。
        assertTrue(playlistContainsUri(listOf(item(first), item(second)), first))
    }

    @Test
    fun `another app taking over the singleton session loses ownership`() {
        val ours = "content://media/external/video/media/269"
        val theirs = "content://media/external/video/media/482"
        assertFalse(playlistContainsUri(listOf(item(theirs)), ours))
    }

    @Test
    fun `a blank uri never claims ownership`() {
        assertFalse(playlistContainsUri(listOf(item("content://x")), null))
        assertFalse(playlistContainsUri(listOf(item("content://x")), " "))
    }
}
