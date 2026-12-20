package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaIdentityTest {

    @Test
    fun stableReference_canonicalizesRemoteUrisAndKeepsHttpUrls() {
        assertEquals(
            RemoteUri.build(RemoteSourceType.WEBDAV, "nas-1", "/Movies/Demo.mkv"),
            MediaIdentity.fromStableReference(RemoteUri.build(RemoteSourceType.WEBDAV, "nas-1", "/Movies/Demo.mkv")),
        )
        assertEquals(
            "https://example.test/live.m3u8?token=abc",
            MediaIdentity.fromStableReference("https://example.test/live.m3u8?token=abc"),
        )
        assertNull(MediaIdentity.fromStableReference("content://media/external/video/1"))
        assertNull(MediaIdentity.fromStableReference("file:///tmp/movie.mp4"))
    }

    @Test
    fun fingerprintIdentity_isStableAndDistinctFromUris() {
        val fingerprint = VideoFingerprint(
            fileSizeBytes = 1234L,
            openSubtitlesHash = "0123456789abcdef",
            thunderCid = "abcdef0123456789",
        )
        val identity = MediaIdentity.fromFingerprint(fingerprint)
        assertEquals("local:1234:0123456789abcdef:abcdef0123456789", identity)
        assertTrue(MediaIdentity.isLocalFingerprint(identity!!))
        assertFalse(MediaIdentity.isLocalFingerprint("https://example.test/video.mp4"))
        assertNull(MediaIdentity.fromFingerprint(VideoFingerprint(fileSizeBytes = 1L)))
    }
}

