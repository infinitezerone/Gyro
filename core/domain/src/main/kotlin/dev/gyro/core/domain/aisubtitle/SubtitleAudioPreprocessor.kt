package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Strips DC/sub-80Hz rumble and boosts quiet speech segments toward a consistent
 * ASR operating level without amplifying digital silence or causing clipping.
 */
internal object SubtitleAudioPreprocessor {
    private const val HIGH_PASS_CUTOFF_HZ = 80.0
    private const val MIN_ACTIVE_RMS = 0.0005
    private const val TARGET_RMS = 0.08
    private const val MAX_GAIN = 8.0
    private const val PEAK_CEILING = 0.92
    private const val PCM16_SCALE = 32768.0
    private const val PCM16_MAX = 32767.0

    fun prepareForAsr(segment: AudioPcmSegment): AudioPcmSegment {
        if (segment.pcm16.size < 2 || segment.sampleRateHz <= 0 || segment.channels != 1) {
            return segment
        }
        val sampleCount = segment.pcm16.size / 2
        if (sampleCount <= 0) return segment

        val input = DoubleArray(sampleCount)
        val pcm = segment.pcm16
        for (i in 0 until sampleCount) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble()
            input[i] = sample / PCM16_SCALE
        }

        val dt = 1.0 / segment.sampleRateHz
        val rc = 1.0 / (2.0 * PI * HIGH_PASS_CUTOFF_HZ)
        val alpha = rc / (rc + dt)

        val filtered = DoubleArray(sampleCount)
        filtered[0] = input[0]
        var sumSq = filtered[0] * filtered[0]
        var peak = abs(filtered[0])
        for (i in 1 until sampleCount) {
            val y = alpha * (filtered[i - 1] + input[i] - input[i - 1])
            filtered[i] = y
            sumSq += y * y
            val absY = abs(y)
            if (absY > peak) peak = absY
        }

        val rms = sqrt(sumSq / sampleCount)
        val gain = if (rms < MIN_ACTIVE_RMS || rms >= TARGET_RMS || peak <= 0.0) {
            1.0
        } else {
            val rawGain = (TARGET_RMS / rms).coerceIn(1.0, MAX_GAIN)
            minOf(rawGain, PEAK_CEILING / peak).coerceAtLeast(1.0)
        }

        val encoded = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val scaled = (filtered[i] * gain).coerceIn(-1.0, 1.0)
            val intSample = (scaled * PCM16_MAX).roundToInt().coerceIn(-32768, 32767)
            encoded[i * 2] = (intSample and 0xFF).toByte()
            encoded[i * 2 + 1] = ((intSample ushr 8) and 0xFF).toByte()
        }
        return segment.copy(pcm16 = encoded)
    }
}
