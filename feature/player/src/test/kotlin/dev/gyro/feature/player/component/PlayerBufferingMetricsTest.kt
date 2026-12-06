package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerBufferingMetricsTest {

    @Test
    fun `formatBufferingPercent returns null outside 1 to 99`() {
        assertNull(formatBufferingPercent(0))
        assertNull(formatBufferingPercent(100))
        assertNull(formatBufferingPercent(-5))
    }

    @Test
    fun `formatBufferingPercent formats percentage inside 1 to 99`() {
        assertEquals("5%", formatBufferingPercent(5))
        assertEquals("45%", formatBufferingPercent(45))
    }

    @Test
    fun `formatBufferingSpeed returns null when speed is non-positive`() {
        assertNull(formatBufferingSpeed(0L))
        assertNull(formatBufferingSpeed(-1L))
    }

    @Test
    fun `formatBufferingSpeed formats bytes kilobytes and megabytes`() {
        assertEquals("512 B/s", formatBufferingSpeed(512L))
        assertEquals("512 KB/s", formatBufferingSpeed(512L * 1024L))
        assertEquals("3.5 MB/s", formatBufferingSpeed(3_670_016L))
    }
}
