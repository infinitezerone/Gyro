package dev.gyro.core.domain.aisubtitle

/** Timing and counts only. Never include audio, text, media URLs, or credentials. */
internal class SubtitlePipelineMetrics(
    private val onLog: (String) -> Unit,
    private val playheadMs: () -> Long,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val lock = Any()
    private val startedNanos = nanoTime()
    private var ended = false

    private var vadStart: Long? = null
    private var vadEnd = 0L
    private var vadWindowNanos = 0L
    private var audioReadWindowNanos = 0L
    private var vadWindowSpans = 0

    private var totalVadNanos = 0L
    private var totalAudioReadNanos = 0L
    private var totalVadSpans = 0
    private var vadFlushes = 0
    private var streamVadFallbacks = 0
    private var asrOk = 0
    private var asrEmpty = 0
    private var asrError = 0
    private var asrRetries = 0
    private var totalAsrNanos = 0L
    private var publishedCues = 0
    private var publishEvents = 0
    private var translationOk = 0
    private var translationEmpty = 0
    private var translationError = 0
    private var translationRequested = 0
    private var translationCompleted = 0
    private var totalTranslationNanos = 0L

    fun now(): Long = nanoTime()

    fun vad(startMs: Long, endMs: Long, elapsedNanos: Long, spans: Int, readNanos: Long = 0L) {
        val safeElapsed = elapsedNanos.coerceAtLeast(0L)
        val safeRead = readNanos.coerceAtLeast(0L)
        val safeSpans = spans.coerceAtLeast(0)
        val lines = synchronized(lock) {
            val output = mutableListOf<String>()
            val start = vadStart
            if (start != null && (startMs < vadEnd || startMs > vadEnd + 1_000L)) {
                drainVadWindowLocked()?.let(output::add)
            }
            if (vadStart == null) vadStart = startMs
            vadEnd = endMs
            vadWindowNanos += safeElapsed
            audioReadWindowNanos += safeRead
            vadWindowSpans += safeSpans
            totalVadNanos += safeElapsed
            totalAudioReadNanos += safeRead
            totalVadSpans += safeSpans
            if (vadEnd - (vadStart ?: vadEnd) >= VAD_LOG_WINDOW_MS) {
                drainVadWindowLocked()?.let(output::add)
            }
            output
        }
        lines.forEach(onLog)
    }

    fun flushVad() {
        val line = synchronized(lock) { drainVadWindowLocked() }
        if (line != null) onLog(line)
    }

    fun vadFlush(cursorMs: Long, started: Long, spans: Int) {
        val elapsed = (now() - started).coerceAtLeast(0L)
        val safeSpans = spans.coerceAtLeast(0)
        val line = synchronized(lock) {
            if (safeSpans > 0) vadFlushes++
            totalVadNanos += elapsed
            totalVadSpans += safeSpans
            if (safeSpans == 0) {
                null
            } else {
                "subtitle_metric stage=vad_flush cursor_ms=$cursorMs elapsed_ms=${millis(elapsed)} spans_emitted=$safeSpans"
            }
        }
        if (line != null) onLog(line)
    }

    fun asr(
        startMs: Long,
        endMs: Long,
        started: Long,
        count: Int,
        status: String,
        errorClass: String? = null,
    ) {
        val elapsed = (now() - started).coerceAtLeast(0L)
        val playhead = playheadMs()
        val line = synchronized(lock) {
            totalAsrNanos += elapsed
            when (status) {
                "ok" -> asrOk++
                "empty" -> asrEmpty++
                "error" -> asrError++
            }
            buildString {
                append("subtitle_metric stage=asr start_ms=$startMs end_ms=$endMs")
                append(" elapsed_ms=${millis(elapsed)} status=$status cues=$count")
                append(" playhead_ms=$playhead lead_ms=${startMs - playhead}")
                if (!errorClass.isNullOrBlank()) append(" error=$errorClass")
            }
        }
        onLog(line)
    }

    fun asrRetry(
        startMs: Long,
        attempt: Int,
        maxAttempts: Int,
        reason: String,
        errorClass: String? = null,
    ) {
        synchronized(lock) { asrRetries++ }
        val fields = mutableListOf(
            "start_ms" to startMs.toString(),
            "attempt" to attempt.toString(),
            "max_attempts" to maxAttempts.toString(),
            "reason" to reason,
        )
        if (!errorClass.isNullOrBlank()) fields += "error" to errorClass
        event("asr_retry", *fields.toTypedArray())
    }

    fun translation(
        startMs: Long,
        started: Long,
        requested: Int,
        completed: Int,
        status: String,
        errorClass: String? = null,
    ) {
        val elapsed = (now() - started).coerceAtLeast(0L)
        val playhead = playheadMs()
        val line = synchronized(lock) {
            totalTranslationNanos += elapsed
            translationRequested += requested.coerceAtLeast(0)
            translationCompleted += completed.coerceAtLeast(0)
            when (status) {
                "ok" -> translationOk++
                "empty" -> translationEmpty++
                "error" -> translationError++
            }
            buildString {
                append("subtitle_metric stage=translation start_ms=$startMs")
                append(" elapsed_ms=${millis(elapsed)} status=$status")
                append(" requested=$requested completed=$completed")
                append(" playhead_ms=$playhead lead_ms=${startMs - playhead}")
                if (!errorClass.isNullOrBlank()) append(" error=$errorClass")
            }
        }
        onLog(line)
    }

    fun published(cues: List<dev.gyro.core.model.LiveSubtitleCue>) {
        if (cues.isEmpty()) return
        val first = cues.minOf { it.startMs }
        val playhead = playheadMs()
        synchronized(lock) {
            publishedCues += cues.size
            publishEvents++
        }
        onLog(
            "subtitle_metric stage=publish start_ms=$first end_ms=${cues.maxOf { it.endMs }} " +
                "cues=${cues.size} playhead_ms=$playhead lead_ms=${first - playhead}",
        )
    }

    fun streamOpened(startMs: Long, vad: String, source: String = "unknown") {
        onLog("subtitle_metric stage=stream status=ok start_ms=$startMs vad=$vad source=$source")
    }

    fun streamOpenFailed() {
        onLog("subtitle_metric stage=stream status=open_failed fallback=legacy")
    }

    fun streamReadFailed(attempt: Int, limit: Int) {
        onLog("subtitle_metric stage=stream status=read_failed attempt=$attempt limit=$limit")
    }

    fun vadSelected(vad: String, path: String) {
        event("vad_selected", "vad" to vad, "path" to path)
    }

    fun vadFallback(
        from: String,
        to: String = "energy",
        reason: String? = null,
        errorClass: String? = null,
    ) {
        synchronized(lock) { streamVadFallbacks++ }
        val fields = mutableListOf("from" to from, "to" to to)
        if (!reason.isNullOrBlank()) fields += "reason" to reason
        if (!errorClass.isNullOrBlank()) fields += "error" to errorClass
        event("vad_fallback", *fields.toTypedArray())
    }

    fun event(name: String, vararg fields: Pair<String, String>) {
        val line = buildString {
            append("subtitle_metric stage=event event=").append(name)
            for ((key, value) in fields) append(' ').append(key).append('=').append(value)
        }
        onLog(line)
    }

    fun sessionEnd(reason: String, errorClass: String? = null) {
        val elapsed = (now() - startedNanos).coerceAtLeast(0L)
        val lines = synchronized(lock) {
            if (ended) {
                emptyList()
            } else {
                ended = true
                val output = mutableListOf<String>()
                drainVadWindowLocked()?.let(output::add)
                output += buildString {
                    append("subtitle_metric stage=session_end reason=").append(reason)
                    if (!errorClass.isNullOrBlank()) append(" error=").append(errorClass)
                    append(" elapsed_ms=${millis(elapsed)}")
                    append(" vad_spans=$totalVadSpans vad_flushes=$vadFlushes")
                    append(" stream_vad_fallbacks=$streamVadFallbacks")
                    append(" asr_ok=$asrOk asr_empty=$asrEmpty asr_error=$asrError asr_retries=$asrRetries")
                    append(" cues_published=$publishedCues publish_events=$publishEvents")
                    append(" translation_ok=$translationOk translation_empty=$translationEmpty")
                    append(" translation_error=$translationError")
                    append(" translation_requested=$translationRequested translation_completed=$translationCompleted")
                    append(" vad_ms=${millis(totalVadNanos)} asr_ms=${millis(totalAsrNanos)}")
                    append(" translation_ms=${millis(totalTranslationNanos)}")
                    append(" audio_read_ms=${millis(totalAudioReadNanos)}")
                }
                output
            }
        }
        lines.forEach(onLog)
    }

    private fun drainVadWindowLocked(): String? {
        val start = vadStart ?: return null
        val line =
            "subtitle_metric stage=vad start_ms=$start end_ms=$vadEnd elapsed_ms=${millis(vadWindowNanos)} " +
                "audio_read_ms=${millis(audioReadWindowNanos)} spans_emitted=$vadWindowSpans"
        vadStart = null
        vadWindowNanos = 0L
        audioReadWindowNanos = 0L
        vadWindowSpans = 0
        return line
    }

    private fun millis(nanos: Long): Long = nanos.coerceAtLeast(0L) / 1_000_000L

    private companion object {
        const val VAD_LOG_WINDOW_MS = 5_000L
    }
}

internal fun Throwable.diagnosticName(): String =
    javaClass.simpleName.takeIf { it.isNotBlank() }
        ?: javaClass.name.substringAfterLast('.').takeIf { it.isNotBlank() }
        ?: "Throwable"
