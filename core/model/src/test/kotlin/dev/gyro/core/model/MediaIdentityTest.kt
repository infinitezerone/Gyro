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
            "https://example.test/live.m3u8",
            MediaIdentity.fromStableReference("https://example.test/live.m3u8?token=abc"),
        )
        assertNull(MediaIdentity.fromStableReference("content://media/external/video/1"))
        assertNull(MediaIdentity.fromStableReference("file:///tmp/movie.mp4"))
    }

    @Test
    fun httpIdentity_stripsKnownSignatureParamsButKeepsRealParams() {
        assertEquals(
            "https://cdn.example.test/video.mp4?id=7&part=2",
            MediaIdentity.fromStableReference(
                "https://cdn.example.test/video.mp4?token=abc&id=7&expires=123&part=2&sign=xyz#frag",
            ),
        )
        assertEquals(
            "https://cdn.example.test/video.mp4",
            MediaIdentity.fromStableReference("https://cdn.example.test/video.mp4?signature=abc"),
        )
        assertEquals(
            "https://cdn.example.test/video.mp4?id=7",
            MediaIdentity.fromStableReference("https://cdn.example.test/video.mp4?id=7#chapter"),
        )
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
