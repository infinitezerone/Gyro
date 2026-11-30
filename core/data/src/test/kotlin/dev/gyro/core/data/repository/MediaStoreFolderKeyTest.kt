package dev.gyro.core.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 取值来自 Pixel 10 / Android 17 模拟器上的真实 MediaStore 行：`RELATIVE_PATH` 带尾斜杠，
 * 根目录是 `/`，`BUCKET_DISPLAY_NAME` 只有叶子名。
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
        // 根目录的 RELATIVE_PATH 是 "/"，trim 后为空，只能退到 bucket id。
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
