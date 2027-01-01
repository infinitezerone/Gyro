package dev.gyro.core.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Values come from real MediaStore rows on a Pixel 10 / Android 17 emulator: `RELATIVE_PATH` has a trailing slash,
 * the root is `/`, and `BUCKET_DISPLAY_NAME` holds only the leaf name.
 */
class MediaStoreFolderKeyTest {

    @Test
    fun `two folders sharing a leaf name stay distinct`() {
        val showOne = mediaStoreFolderKey(relativePath = "Movies/Show1/S1/", bucketId = -1871790485L)
        val showTwo = mediaStoreFolderKey(relativePath = "Movies/Show2/S1/", bucketId = -1871760694L)

        assertEquals("ms:Movies/Show1/S1", showOne)
        assertEquals("ms:Movies/Show2/S1", showTwo)
        assertNotEquals(showOne, showTwo)
    }

    @Test
    fun `a root level file falls back to the bucket id`() {
        // The root RELATIVE_PATH is '/', which is empty after trimming, so it can only fall back to the bucket id.
        assertEquals("ms:bucket:1389444597", mediaStoreFolderKey("/", 1389444597L))
        assertEquals("ms:bucket:1389444597", mediaStoreFolderKey("", 1389444597L))
        assertEquals("ms:bucket:1389444597", mediaStoreFolderKey(null, 1389444597L))
    }

    @Test
    fun `a provider without both columns yields no key`() {
        assertNull(mediaStoreFolderKey(relativePath = null, bucketId = 0L))
        assertNull(mediaStoreFolderKey(relativePath = "  ", bucketId = 0L))
    }
}
