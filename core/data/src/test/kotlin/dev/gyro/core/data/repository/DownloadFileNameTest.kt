package dev.gyro.core.data.repository

import org.junit.Assert.assertEquals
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
}
