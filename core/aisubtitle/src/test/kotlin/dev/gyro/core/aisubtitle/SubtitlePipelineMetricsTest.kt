package dev.gyro.core.aisubtitle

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

    @Test
    fun sessionEndEmitsCompleteSummaryOnceAndDrainsPendingVadWindow() {
        val logs = mutableListOf<String>()
        var clock = 0L
        val metrics = SubtitlePipelineMetrics(logs::add, { 2_000L }, { clock })

        metrics.vad(0, 1_000, 2_000_000, 2, 3_000_000)
        clock = 4_000_000L
        metrics.vadFlush(1_000, 0, 1)
        metrics.asr(1_000, 1_500, clock, 1, "ok")
        metrics.asr(2_000, 2_500, clock, 0, "empty")
        metrics.asr(3_000, 3_500, clock, 0, "error", errorClass = "IllegalStateException")
        metrics.asrRetry(3_000, 1, 2, reason = "error", errorClass = "IOException")
        metrics.translation(1_000, clock, 2, 2, "ok")
        metrics.translation(3_000, clock, 1, 0, "empty")
        metrics.translation(4_000, clock, 1, 0, "error", errorClass = "RuntimeException")
        metrics.published(
            listOf(
                LiveSubtitleCue(1_000, 1_500, "secret dialogue one"),
                LiveSubtitleCue(2_000, 2_500, "secret dialogue two"),
            ),
        )
        metrics.vadReopen("silero", errorClass = "IllegalStateException")
        clock = 50_000_000L

        metrics.sessionEnd("stopped")
        metrics.sessionEnd("worker_error", "LaterError")

        val summaries = logs.filter { it.contains("stage=session_end") }
        assertEquals(1, summaries.size)
        val summary = summaries.single()
        assertTrue(summary.contains("reason=stopped"))
        assertTrue(summary.contains("elapsed_ms=50"))
        assertTrue(summary.contains("vad_spans=3 vad_flushes=1 stream_vad_reopens=1"))
        assertTrue(summary.contains("asr_ok=1 asr_empty=1 asr_error=1 asr_retries=1"))
        assertTrue(summary.contains("cues_published=2 publish_events=1"))
        assertTrue(
            summary.contains(
                "translation_ok=1 translation_empty=1 translation_error=1 " +
                    "translation_requested=4 translation_completed=2",
            ),
        )
        assertFalse(summary.contains("LaterError"))
        assertTrue(logs.indexOfFirst { it.contains("stage=vad ") } < logs.indexOf(summary))
        assertTrue(logs.any { it.contains("stage=asr") && it.contains("status=error") && it.contains("error=IllegalStateException") })
        assertTrue(
            logs.any {
                it.contains("event=asr_retry") &&
                    it.contains("reason=error") &&
                    it.contains("error=IOException")
            },
        )
        assertTrue(logs.any { it.contains("event=vad_reopen") && it.contains("error=IllegalStateException") })
        assertFalse(logs.any { it.contains("secret dialogue") })
    }
}
