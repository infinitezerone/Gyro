package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerBufferingMetricsTest {

    @Test
    fun `returns null when neither percentage nor speed is meaningful`() {
        assertNull(formatBufferingMetrics(0, 0L))
        assertNull(formatBufferingMetrics(100, 0L))
        assertNull(formatBufferingMetrics(-5, -1L))
    }

    @Test
    fun `formats percentage only when speed is zero`() {
        assertEquals("45%", formatBufferingMetrics(45, 0L))
    }

    @Test
    fun `formats speed units cleanly`() {
        assertEquals("512 B/s", formatBufferingMetrics(0, 512L))
        assertEquals("512 KB/s", formatBufferingMetrics(0, 512L * 1024L))
        assertEquals("3.5 MB/s", formatBufferingMetrics(100, 3_670_016L))
    }

    @Test
    fun `joins percentage and speed with middle dot`() {
        assertEquals("62% · 3.5 MB/s", formatBufferingMetrics(62, 3_670_016L))
    }
}
