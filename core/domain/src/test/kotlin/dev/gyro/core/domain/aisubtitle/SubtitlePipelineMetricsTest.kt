package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlePipelineMetricsTest {
    @Test
    fun vadAggregatesAndFlushesOnDiscontinuity() {
        val logs = mutableListOf<String>()
        val metrics = SubtitlePipelineMetrics(logs::add, { 0L })
        metrics.vad(0, 1_000, 2_000_000, 0, 3_000_000)
        metrics.vad(1_000, 5_000, 4_000_000, 2, 5_000_000)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("elapsed_ms=6 audio_read_ms=8 spans_emitted=2"))
        metrics.vad(5_000, 6_000, 1_000_000, 0)
        metrics.vad(0, 1_000, 1_000_000, 1)
        assertEquals(2, logs.size)
        metrics.flushVad()
        assertEquals(3, logs.size)
        metrics.flushVad()
        assertEquals(3, logs.size)
    }

    @Test
    fun reportsTimingAndCountsWithoutSubtitleText() {
        val logs = mutableListOf<String>()
        val metrics = SubtitlePipelineMetrics(logs::add, { 2_000L }, { 10_000_000L })
        metrics.asr(1_000, 1_500, 7_000_000, 0, "empty")
        metrics.translation(3_000, 5_000_000, 2, 1, "ok")
        metrics.published(listOf(LiveSubtitleCue(3_000, 4_000, "private dialogue")))
        assertTrue(logs[0].contains("elapsed_ms=3 status=empty cues=0"))
        assertTrue(logs[0].contains("lead_ms=-1000"))
        assertTrue(logs[1].contains("requested=2 completed=1"))
        assertTrue(logs[2].contains("stage=publish"))
        assertFalse(logs.any { it.contains("private dialogue") })
    }
}
