package dev.gyro.core.data.thumbnail

import android.net.TestUri
import dev.gyro.core.data.repository.isLocalThumbnailScheme
import dev.gyro.core.data.repository.isLocalThumbnailUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteThumbnailPolicyTest {

    @Test
    fun localThumbnailSchemes_areAllowlisted() {
        assertEquals(true, isLocalThumbnailScheme("content"))
        assertEquals(true, isLocalThumbnailScheme("FILE"))
        assertEquals(true, isLocalThumbnailScheme("android.resource"))
        assertEquals(true, isLocalThumbnailScheme("asset"))

        assertEquals(false, isLocalThumbnailScheme("http"))
        assertEquals(false, isLocalThumbnailScheme("https"))
        assertEquals(false, isLocalThumbnailScheme("rtsp"))
        assertEquals(false, isLocalThumbnailScheme("rtmp"))
        assertEquals(false, isLocalThumbnailScheme("gyrodav"))
        assertEquals(false, isLocalThumbnailScheme("gyrosmb"))
        assertEquals(false, isLocalThumbnailScheme("gyroopenlist"))
        assertEquals(false, isLocalThumbnailScheme(null))
    }

    @Test
    fun localThumbnailUri_acceptsOnlyLocallyDecodableSources() {
        assertEquals(true, isLocalThumbnailUri(TestUri("content://media/external/video/media/1")))
        assertEquals(true, isLocalThumbnailUri(TestUri("file:///storage/emulated/0/movie.mp4")))
        assertEquals(true, isLocalThumbnailUri(TestUri("/storage/emulated/0/movie.mp4")))
        assertEquals(false, isLocalThumbnailUri(TestUri("https://example.com/movie.mp4")))
        assertEquals(false, isLocalThumbnailUri(TestUri("gyrodav://source/movie.mp4")))
        assertEquals(false, isLocalThumbnailUri(null))
    }

    @Test
    fun remoteImagePolicy_acceptsOnlySmallImages() {
        assertNull(remoteImageRejectionReason("image/jpeg", 1024L, 4096L))
        assertNull(remoteImageRejectionReason("image/png; charset=binary", 1024L, 4096L))
        assertNull(remoteImageRejectionReason("application/octet-stream", 1024L, 4096L))
        assertNull(remoteImageRejectionReason(null, -1L, 4096L))

        assertNotNull(remoteImageRejectionReason("video/mp4", 1024L, 4096L))
        assertNotNull(remoteImageRejectionReason("text/html", 1024L, 4096L))
        assertNotNull(remoteImageRejectionReason("application/json", 1024L, 4096L))
        assertNotNull(remoteImageRejectionReason("image/jpeg", 4097L, 4096L))
    }
}
