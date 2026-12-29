package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.CancellationException

/**
 * Keeps a bounded audio tail so a native Silero VAD failure can reopen the session once and replay
 * buffered speech without dropping or duplicating emitted spans. If reopening fails, the original
 * failure is thrown so the session surfaces a recoverable error instead of degrading to another VAD.
 */
internal class RecoveringStreamingVad(
    private var primary: StreamingVadSession,
    private val reopen: (suspend () -> StreamingVadSession?)? = null,
    private val onRecovered: (Throwable) -> Unit = {},
) : StreamingVadSession {
    private val history = ArrayDeque<AudioPcmSegment>()
    private var emittedUntilMs = 0L

    override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> {
        history.addLast(segment)
        val cutoff = segment.endMs - HISTORY_MS
        while (history.size > 1 && history.first().endMs <= cutoff) history.removeFirst()
        return try {
            accept(primary.feed(segment))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            recoverAndReplay(t)
        }
    }

    override suspend fun flush(): List<AudioPcmSegment> {
        val result = try {
            accept(primary.flush())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            recoverAndReplay(t) + accept(primary.flush())
        }
        history.clear()
        return result
    }

    override suspend fun reset() {
        history.clear()
        emittedUntilMs = 0L
        try {
            primary.reset()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            recover(t)
        }
    }

    override fun close() {
        runCatching { primary.close() }
        history.clear()
    }

    private suspend fun recoverAndReplay(error: Throwable): List<AudioPcmSegment> {
        recover(error)
        val replayed = mutableListOf<AudioPcmSegment>()
        for (segment in history) replayed += accept(primary.feed(segment))
        history.clear()
        return replayed
    }

    private suspend fun recover(error: Throwable) {
        runCatching { primary.close() }
        val replacement = try {
            reopen?.invoke()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } ?: throw error
        primary = replacement
        onRecovered(error)
    }

    private fun accept(spans: List<AudioPcmSegment>): List<AudioPcmSegment> {
        val result = mutableListOf<AudioPcmSegment>()
        for (span in spans) {
            if (span.endMs <= emittedUntilMs) continue
            val trimmed = if (span.startMs < emittedUntilMs) {
                val bytesPerMs = span.sampleRateHz * span.channels * 2 / 1000
                val offset = ((emittedUntilMs - span.startMs) * bytesPerMs)
                    .coerceIn(0L, span.pcm16.size.toLong()).toInt()
                span.copy(startMs = emittedUntilMs, pcm16 = span.pcm16.copyOfRange(offset, span.pcm16.size))
            } else span
            if (trimmed.pcm16.isEmpty()) continue
            result += trimmed
            emittedUntilMs = trimmed.endMs
        }
        return result
    }

    private companion object {
        const val HISTORY_MS = 10_000L
    }
}
