package dev.gyro.core.data.repository

import dev.gyro.core.data.download.RangeReaderSnapshot
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadFileNameTest {

    @Test
    fun safeDownloadFileName_stripsDirectoryAndReservedCharacters() {
        assertEquals("movie.mkv", safeDownloadFileName("/Movies/movie.mkv"))
        assertEquals("a_b_c_.mkv", safeDownloadFileName("/dir/a:b?c*.mkv"))
        assertEquals("download", safeDownloadFileName("/dir/"))
        assertEquals("download", safeDownloadFileName("/dir/.."))
        assertEquals(180, safeDownloadFileName("/" + "x".repeat(300)).length)
        assertEquals("movie.mp4", safeDownloadFileName("https://example.test/movie.mp4?token=secret"))
        assertEquals("clip.mp4", safeDownloadFileName("https://example.test/clip.mp4#frag"))
    }

    @Test
    fun resolveLocalFileName_prefersHeaderNameThenUrlThenDisplayThenGeneric() {
        val withHeader = RangeReaderSnapshot(
            totalBytes = 1,
            suggestedFileName = "clip",
            suggestedExtension = "mp4",
        )
        assertEquals(
            "clip.mp4",
            resolveLocalFileName("HTTP_URL", "https://host/?fid=1", "Title", withHeader),
        )
        assertEquals(
            "movie.mp4",
            resolveLocalFileName(
                "HTTP_URL",
                "https://host/movie.mp4?token=x",
                "Title",
                RangeReaderSnapshot(totalBytes = 1),
            ),
        )
        assertEquals(
            "Title.mp4",
            resolveLocalFileName(
                "HTTP_URL",
                "https://host/?fid=1",
                "Title",
                RangeReaderSnapshot(totalBytes = 1, suggestedExtension = "mp4"),
            ),
        )
        assertEquals(
            "video.mp4",
            resolveLocalFileName(
                "HTTP_URL",
                "https://host/?fid=1",
                null,
                RangeReaderSnapshot(totalBytes = 1, suggestedExtension = "mp4"),
            ),
        )
        assertEquals(
            "movie.mkv",
            resolveLocalFileName("WEBDAV", "/Movies/movie.mkv", null, withHeader),
        )
    }

    @Test
    fun isMeaningfulDisplayName_rejectsUrlsAndQueryFragments() {
        assertTrue(isMeaningfulDisplayName("Demo Entry"))
        assertTrue(isMeaningfulDisplayName("电影"))
        assertFalse(isMeaningfulDisplayName(null))
        assertFalse(isMeaningfulDisplayName(""))
        assertFalse(isMeaningfulDisplayName("?fid=abc&sign=xyz"))
        assertFalse(isMeaningfulDisplayName("https://example.test/movie.mp4"))
        assertFalse(isMeaningfulDisplayName("a=1&b=2&c=3&d=4&e=5&f=6&g=7&h=8"))
    }

    @Test
    fun ensureVideoExtension_appendsKnownExtensionOnlyWhenMissing() {
        assertEquals("clip.mkv", ensureVideoExtension("clip", "mkv"))
        assertEquals("clip.mp4", ensureVideoExtension("clip.mp4", "mkv"))
        assertEquals("clip", ensureVideoExtension("clip", null))
        assertTrue(hasVideoExtension("clip.MKV"))
        assertFalse(hasVideoExtension("clip"))
    }

    @Test
    fun inferVideoExtension_detectsCommonContainers() {
        val mp4 = tempFile(byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray() + ByteArray(16))
        val mkv = tempFile(
            byteArrayOf(0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte()) + ByteArray(16),
        )
        val avi = tempFile("RIFF".toByteArray() + ByteArray(4) + "AVI ".toByteArray() + ByteArray(8))
        val flv = tempFile("FLV".toByteArray() + ByteArray(16))
        val ts = tempFile(ByteArray(400).also { it[0] = 0x47; it[188] = 0x47 })
        val unknown = tempFile("not a video".toByteArray())

        assertEquals("mp4", inferVideoExtension(mp4))
        assertEquals("mkv", inferVideoExtension(mkv))
        assertEquals("avi", inferVideoExtension(avi))
        assertEquals("flv", inferVideoExtension(flv))
        assertEquals("ts", inferVideoExtension(ts))
        assertNull(inferVideoExtension(unknown))
    }

    private fun tempFile(bytes: ByteArray): File =
        File.createTempFile("gyro_download_name_", "").apply {
            writeBytes(bytes)
            deleteOnExit()
        }
}
