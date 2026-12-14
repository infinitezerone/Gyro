package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyThresholdVadTest {

    private val vad = EnergyThresholdVad()
    private val sampleRate = 16_000

    @Test
    fun detectSpeechSpans_returnsEmptyForEmptyOrSilentAudio() = runBlocking {
        assertTrue(vad.detectSpeechSpans(AudioPcmSegment(0L, 1_000L, pcm16 = ByteArray(0))).isEmpty())

        val silence = AudioPcmSegment(
            startMs = 0L,
            endMs = 2_000L,
            pcm16 = silentPcm(2_000),
        )
        assertTrue(vad.detectSpeechSpans(silence).isEmpty())
    }

    @Test
    fun detectSpeechSpans_splitsTwoUtterancesSeparatedByLongSilence() = runBlocking {
        // 0..1000ms speech, 1000..2200ms silence (1200ms > 500ms), 2200..3200ms speech
        val pcm = concat(
            tonePcm(1_000, amplitude = 0.2),
            silentPcm(1_200),
            tonePcm(1_000, amplitude = 0.2),
        )
        val segment = AudioPcmSegment(startMs = 10_000L, endMs = 13_200L, pcm16 = pcm)

        val spans = vad.detectSpeechSpans(segment)
        assertEquals(2, spans.size)
        assertTrue(spans[0].startMs == 10_000L)
        assertTrue(spans[0].endMs in 11_000L..11_300L)
        assertTrue(spans[1].startMs in 11_950L..12_200L)
        assertEquals(13_200L, spans[1].endMs)
    }

    @Test
    fun detectSpeechSpans_rejectsShortTransientBurst() = runBlocking {
        // 100ms burst (< 240ms minSpeechDurationMs)
        val pcm = concat(
            silentPcm(500),
            tonePcm(100, amplitude = 0.25),
            silentPcm(500),
        )
        val segment = AudioPcmSegment(startMs = 0L, endMs = 1_100L, pcm16 = pcm)
        assertTrue(vad.detectSpeechSpans(segment).isEmpty())
    }

    @Test
    fun detectSpeechSpans_bridgesShortIntraUtterancePause() = runBlocking {
        // 500ms speech, 200ms pause (< 500ms minSilenceDurationMs), 500ms speech
        val pcm = concat(
            tonePcm(500, amplitude = 0.2),
            silentPcm(200),
            tonePcm(500, amplitude = 0.2),
        )
        val segment = AudioPcmSegment(startMs = 0L, endMs = 1_200L, pcm16 = pcm)

        val spans = vad.detectSpeechSpans(segment)
        assertEquals(1, spans.size)
        assertEquals(0L, spans[0].startMs)
        assertEquals(1_200L, spans[0].endMs)
    }

    private fun silentPcm(durationMs: Int): ByteArray =
        ByteArray((sampleRate * durationMs / 1_000) * 2)

    private fun tonePcm(durationMs: Int, amplitude: Double): ByteArray {
        val sampleCount = sampleRate * durationMs / 1_000
        val out = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val value = (sin(2.0 * PI * 440.0 * i / sampleRate) * amplitude * 32_767.0).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun concat(vararg chunks: ByteArray): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(out, offset)
            offset += chunk.size
        }
        return out
    }
}
