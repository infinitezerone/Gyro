package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The single entry after schemes converged: every 'is this a remote playback URI' decision must go through [RemoteUri],
 * so the mapping covered here determines all behavior in playback, history, favorites and cache tiering.
 */
class RemoteUriSchemeTest {

    @Test
    fun typeResolvesEveryProtocolScheme() {
        assertEquals(RemoteSourceType.SMB, RemoteUri.type("gyrosmb://abc/movie.mkv"))
        assertEquals(RemoteSourceType.WEBDAV, RemoteUri.type("gyrodav://abc/movie.mkv"))
        assertEquals(RemoteSourceType.OPENLIST, RemoteUri.type("gyroopenlist://abc/movie.mkv"))
    }

    @Test
    fun typeIsCaseInsensitive() {
        assertEquals(RemoteSourceType.SMB, RemoteUri.type("GyroSMB://abc"))
        assertEquals(RemoteSourceType.WEBDAV, RemoteUri.type("GYRODAV://abc"))
    }

    @Test
    fun typeRejectsNonRemoteUris() {
        assertEquals(null, RemoteUri.type("https://example.com/a.mkv"))
        assertEquals(null, RemoteUri.type("content://media/external/video/1"))
        assertEquals(null, RemoteUri.type("/storage/emulated/0/a.mkv"))
        assertEquals(null, RemoteUri.type("gyrosmb:/missing-slash"))
    }

    @Test
    fun isRemoteUriMatchesType() {
        assertTrue(RemoteUri.isRemoteUri("gyrosmb://abc"))
        assertFalse(RemoteUri.isRemoteUri("file:///tmp/a.mkv"))
    }

    @Test
    fun buildRoundTripsTypeSourceAndPath() {
        RemoteSourceType.entries.forEach { type ->
            val uri = RemoteUri.build(type, "src-1", "/folder/a b.mkv")
            assertEquals(type, RemoteUri.type(uri))
            assertEquals("src-1", RemoteUri.sourceId(uri))
            assertEquals("/folder/a b.mkv", RemoteUri.path(uri))
        }
    }

    @Test
    fun uriPrefixMatchesBuildOutput() {
        RemoteSourceType.entries.forEach { type ->
            assertTrue(RemoteUri.build(type, "src", "/a").startsWith(type.uriPrefix))
        }
    }

    @Test
    fun playbackProgressTreatsRemoteUrisAsRemotePlayback() {
        RemoteSourceType.entries.forEach { type ->
            val progress = PlaybackProgress(
                uriString = RemoteUri.build(type, "src", "/a.mkv"),
                positionMs = 0L,
                durationMs = 0L,
                lastPlayedTimestamp = 0L,
            )
            assertTrue(progress.isRemotePlayback)
        }
        assertFalse(
            PlaybackProgress(
                uriString = "content://media/external/video/1",
                positionMs = 0L,
                durationMs = 0L,
                lastPlayedTimestamp = 0L,
            ).isRemotePlayback
        )
    }
}
