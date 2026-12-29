package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveringStreamingVadTest {
    @Test
    fun nativeFailureReopensSessionAndReplaysBufferedAudioWithoutRepeatingEmittedSpeech() = runTest {
        val primary = object : StreamingVadSession {
            private var calls = 0
            override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> {
                if (++calls == 2) error("native failure")
                return listOf(segment)
            }
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val replacement = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = listOf(segment)
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val recovered = mutableListOf<Throwable>()
        var reopenCalls = 0
        val vad = RecoveringStreamingVad(
            primary = primary,
            reopen = {
                reopenCalls++
                replacement
            },
            onRecovered = { recovered += it },
        )
        val first = AudioPcmSegment(0, 1000, pcm16 = ByteArray(32_000))
        val second = AudioPcmSegment(1000, 2000, pcm16 = ByteArray(32_000))
        assertEquals(listOf(first), vad.feed(first))
        assertEquals(listOf(second), vad.feed(second))
        assertEquals(1, reopenCalls)
        assertEquals(listOf("IllegalStateException"), recovered.map { it.diagnosticName() })
        vad.close()
    }

    @Test
    fun failedReopenPropagatesOriginalFailure() = runTest {
        val failing = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> =
                error("native failure")
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val vad = RecoveringStreamingVad(
            primary = failing,
            reopen = { null },
        )
        val error = runCatching {
            vad.feed(AudioPcmSegment(0, 1000, pcm16 = ByteArray(32_000)))
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals("native failure", error?.message)
        vad.close()
    }
}
