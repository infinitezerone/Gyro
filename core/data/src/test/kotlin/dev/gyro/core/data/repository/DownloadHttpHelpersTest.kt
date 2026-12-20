package dev.gyro.core.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadHttpHelpersTest {

    @Test
    fun safeDownloadFileName_stripsDirectoryAndReservedCharacters() {
        assertEquals("movie.mkv", safeDownloadFileName("/Movies/movie.mkv"))
        assertEquals("a_b_c_.mkv", safeDownloadFileName("/dir/a:b?c*.mkv"))
        assertEquals("download", safeDownloadFileName("/dir/"))
        assertEquals("download", safeDownloadFileName("/dir/.."))
        assertEquals(180, safeDownloadFileName("/" + "x".repeat(300)).length)
    }

    @Test
    fun parseContentRange_readsStartAndTotal() {
        assertEquals(100L to 1000L, parseContentRange("bytes 100-199/1000"))
        assertEquals(0L to -1L, parseContentRange("bytes 0-99/*"))
        assertNull(parseContentRange("invalid"))
        assertNull(parseContentRange(null))
    }

    @Test
    fun ifRangeValidator_prefersStrongEtagAndFallsBackToLastModified() {
        assertEquals("\"abc\"", ifRangeValidator("\"abc\"", "Mon, 01 Jan 2024 00:00:00 GMT"))
        assertEquals("Mon, 01 Jan 2024 00:00:00 GMT", ifRangeValidator("W/\"abc\"", "Mon, 01 Jan 2024 00:00:00 GMT"))
        assertEquals("Mon, 01 Jan 2024 00:00:00 GMT", ifRangeValidator(null, "Mon, 01 Jan 2024 00:00:00 GMT"))
        assertNull(ifRangeValidator(null, null))
    }
}

