package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveringStreamingVadTest {
    @Test
    fun nativeFailureReplaysBufferedAudioWithoutRepeatingEmittedSpeech() = runTest {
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
        val fallback = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = listOf(segment)
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val fallbackErrors = mutableListOf<Throwable>()
        val vad = RecoveringStreamingVad(primary, { fallbackErrors += it }, fallback)
        val first = AudioPcmSegment(0, 1000, pcm16 = ByteArray(32_000))
        val second = AudioPcmSegment(1000, 2000, pcm16 = ByteArray(32_000))
        assertEquals(listOf(first), vad.feed(first))
        assertEquals(listOf(second), vad.feed(second))
        assertEquals(listOf("IllegalStateException"), fallbackErrors.map { it.diagnosticName() })
        vad.close()
    }
}
