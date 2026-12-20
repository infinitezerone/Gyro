package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.CancellationException

/** Keeps a bounded audio tail so a native VAD failure can fall back without dropping buffered speech. */
internal class RecoveringStreamingVad(
    private var primary: StreamingVadSession?,
    private val onLog: (String) -> Unit,
    private val fallback: StreamingVadSession = BufferedEnergyStreamingVad(),
) : StreamingVadSession {
    private val history = ArrayDeque<AudioPcmSegment>()
    private var emittedUntilMs = 0L

    override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> {
        val active = primary ?: return accept(fallback.feed(segment))
        history.addLast(segment)
        val cutoff = segment.endMs - HISTORY_MS
        while (history.size > 1 && history.first().endMs <= cutoff) history.removeFirst()
        return try {
            accept(active.feed(segment))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            switchToFallback(t)
            replayHistory()
        }
    }

    override suspend fun flush(): List<AudioPcmSegment> {
        val active = primary ?: return accept(fallback.flush())
        val result = try {
            accept(active.flush())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            switchToFallback(t)
            val replayed = replayHistory()
            replayed + accept(fallback.flush())
        }
        history.clear()
        return result
    }

    override suspend fun reset() {
        history.clear()
        emittedUntilMs = 0L
        val active = primary
        if (active == null) {
            fallback.reset()
        } else {
            try {
                active.reset()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                switchToFallback(t)
                fallback.reset()
            }
        }
    }

    override fun close() {
        runCatching { primary?.close() }
        primary = null
        fallback.close()
        history.clear()
    }

    private fun switchToFallback(error: Throwable) {
        onLog("stream vad fallback: ${error::class.simpleName}: ${error.message}")
        runCatching { primary?.close() }
        primary = null
    }

    private suspend fun replayHistory(): List<AudioPcmSegment> {
        val result = mutableListOf<AudioPcmSegment>()
        for (segment in history) result += accept(fallback.feed(segment))
        history.clear()
        return result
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
