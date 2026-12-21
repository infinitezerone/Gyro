package dev.gyro.core.domain.aisubtitle

/** Timing and counts only. Never include audio, text, media URLs, or credentials. */
internal class SubtitlePipelineMetrics(
    private val onLog: (String) -> Unit,
    private val playheadMs: () -> Long,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var vadStart: Long? = null
    private var vadEnd = 0L
    private var vadNanos = 0L
    private var audioNanos = 0L
    private var vadSpans = 0

    fun now(): Long = nanoTime()

    fun vad(startMs: Long, endMs: Long, elapsedNanos: Long, spans: Int, readNanos: Long = 0L) {
        val start = vadStart
        if (start != null && (startMs < vadEnd || startMs > vadEnd + 1_000L)) flushVad()
        if (vadStart == null) vadStart = startMs
        vadEnd = endMs
        vadNanos += elapsedNanos.coerceAtLeast(0L)
        audioNanos += readNanos.coerceAtLeast(0L)
        vadSpans += spans
        if (vadEnd - (vadStart ?: vadEnd) >= VAD_LOG_WINDOW_MS) flushVad()
    }

    fun flushVad() {
        val start = vadStart ?: return
        onLog(
            "subtitle_metric stage=vad start_ms=$start end_ms=$vadEnd elapsed_ms=${millis(vadNanos)} " +
                "audio_read_ms=${millis(audioNanos)} spans_emitted=$vadSpans",
        )
        vadStart = null
        vadNanos = 0L
        audioNanos = 0L
        vadSpans = 0
    }

    fun vadFlush(cursorMs: Long, started: Long, spans: Int) {
        if (spans > 0) {
            onLog("subtitle_metric stage=vad_flush cursor_ms=$cursorMs elapsed_ms=${millis(now() - started)} spans_emitted=$spans")
        }
    }

    fun asr(startMs: Long, endMs: Long, started: Long, count: Int, status: String) {
        val playhead = playheadMs()
        onLog(
            "subtitle_metric stage=asr start_ms=$startMs end_ms=$endMs " +
                "elapsed_ms=${millis(now() - started)} status=$status cues=$count " +
                "playhead_ms=$playhead lead_ms=${startMs - playhead}",
        )
    }

    fun translation(startMs: Long, started: Long, requested: Int, completed: Int, status: String) {
        val playhead = playheadMs()
        onLog(
            "subtitle_metric stage=translation start_ms=$startMs elapsed_ms=${millis(now() - started)} " +
                "status=$status requested=$requested completed=$completed playhead_ms=$playhead lead_ms=${startMs - playhead}",
        )
    }

    fun published(cues: List<dev.gyro.core.model.LiveSubtitleCue>) {
        if (cues.isEmpty()) return
        val first = cues.minOf { it.startMs }
        val playhead = playheadMs()
        onLog(
            "subtitle_metric stage=publish start_ms=$first end_ms=${cues.maxOf { it.endMs }} " +
                "cues=${cues.size} playhead_ms=$playhead lead_ms=${first - playhead}",
        )
    }

    private fun millis(nanos: Long): Long = nanos.coerceAtLeast(0L) / 1_000_000L

    private companion object {
        const val VAD_LOG_WINDOW_MS = 5_000L
    }
}
