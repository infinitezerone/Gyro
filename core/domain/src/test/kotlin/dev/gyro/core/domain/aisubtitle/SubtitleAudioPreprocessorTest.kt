package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleAudioPreprocessorTest {

    @Test
    fun boostsQuietSpeechTowardTargetRmsWithoutClipping() {
        val quiet = sineSegment(frequencyHz = 440.0, amplitude = 0.03)
        val out = SubtitleAudioPreprocessor.prepareForAsr(quiet)

        val (rms, peak) = measureRmsAndPeak(out.pcm16)
        assertTrue("expected boosted rms > 0.07, got $rms", rms > 0.07)
        assertTrue("expected peak <= 0.93, got $peak", peak <= 0.93)
    }

    @Test
    fun doesNotAmplifyLoudSpeech() {
        val loud = sineSegment(frequencyHz = 440.0, amplitude = 0.5)
        val (origRms, _) = measureRmsAndPeak(loud.pcm16)
        val out = SubtitleAudioPreprocessor.prepareForAsr(loud)
        val (outRms, outPeak) = measureRmsAndPeak(out.pcm16)

        assertEquals(origRms, outRms, 0.02)
        assertTrue("expected no clipping, peak=$outPeak", outPeak <= 0.55)
    }

    @Test
    fun doesNotAmplifyNearSilence() {
        val silence = sineSegment(frequencyHz = 440.0, amplitude = 0.0001)
        val out = SubtitleAudioPreprocessor.prepareForAsr(silence)
        val (outRms, _) = measureRmsAndPeak(out.pcm16)

        assertTrue("expected near-silence not amplified, got rms=$outRms", outRms < 0.001)
    }

    @Test
    fun attenuatesDcOffsetWhilePassingSpeechFrequencies() {
        val sampleRate = 16_000
        val sampleCount = 16_000
        val dcOnly = ByteArray(sampleCount * 2)
        val dcVal = (0.4 * 32767.0).roundToInt().toShort()
        for (i in 0 until sampleCount) {
            dcOnly[i * 2] = (dcVal.toInt() and 0xFF).toByte()
            dcOnly[i * 2 + 1] = ((dcVal.toInt() ushr 8) and 0xFF).toByte()
        }
        val dcSegment = AudioPcmSegment(0L, 1_000L, sampleRateHz = sampleRate, channels = 1, pcm16 = dcOnly)
        val dcOut = SubtitleAudioPreprocessor.prepareForAsr(dcSegment)
        val (dcRms, _) = measureRmsAndPeak(dcOut.pcm16)
        assertTrue("expected DC offset strongly attenuated, got rms=$dcRms", dcRms < 0.05)

        val tone500 = sineSegment(frequencyHz = 500.0, amplitude = 0.2, sampleRate = sampleRate, sampleCount = sampleCount)
        val (toneInRms, _) = measureRmsAndPeak(tone500.pcm16)
        val toneOut = SubtitleAudioPreprocessor.prepareForAsr(tone500)
        val (toneOutRms, _) = measureRmsAndPeak(toneOut.pcm16)
        assertTrue("expected 500 Hz tone preserved, in=$toneInRms out=$toneOutRms", toneOutRms > toneInRms * 0.85)
    }

    @Test
    fun returnsEmptyOrMultiChannelSegmentsUnchanged() {
        val empty = AudioPcmSegment(0L, 100L, sampleRateHz = 16_000, channels = 1, pcm16 = ByteArray(0))
        assertArrayEquals(empty.pcm16, SubtitleAudioPreprocessor.prepareForAsr(empty).pcm16)

        val stereo = AudioPcmSegment(0L, 100L, sampleRateHz = 16_000, channels = 2, pcm16 = byteArrayOf(1, 2, 3, 4))
        assertArrayEquals(stereo.pcm16, SubtitleAudioPreprocessor.prepareForAsr(stereo).pcm16)
    }

    private fun sineSegment(
        frequencyHz: Double,
        amplitude: Double,
        sampleRate: Int = 16_000,
        sampleCount: Int = 16_000,
    ): AudioPcmSegment {
        val pcm = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val sample = (amplitude * sin(2.0 * PI * frequencyHz * i / sampleRate) * 32767.0)
                .roundToInt()
                .coerceIn(-32768, 32767)
            pcm[i * 2] = (sample and 0xFF).toByte()
            pcm[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return AudioPcmSegment(
            startMs = 0L,
            endMs = (sampleCount * 1000L) / sampleRate,
            sampleRateHz = sampleRate,
            channels = 1,
            pcm16 = pcm,
        )
    }

    private fun measureRmsAndPeak(pcm16: ByteArray): Pair<Double, Double> {
        val n = pcm16.size / 2
        if (n == 0) return 0.0 to 0.0
        var sumSq = 0.0
        var peak = 0.0
        for (i in 0 until n) {
            val lo = pcm16[i * 2].toInt() and 0xFF
            val hi = pcm16[i * 2 + 1].toInt()
            val v = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            sumSq += v * v
            val a = abs(v)
            if (a > peak) peak = a
        }
        return sqrt(sumSq / n) to peak
    }
}
