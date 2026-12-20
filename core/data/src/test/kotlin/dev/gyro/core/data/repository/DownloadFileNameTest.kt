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
    }
}

