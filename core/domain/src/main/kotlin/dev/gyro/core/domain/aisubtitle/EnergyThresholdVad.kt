package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * 纯 Kotlin 轻量能量阈值语音活动检测（VAD）：
 * - 跳过纯静音/极低底噪片段，减少无效云端 ASR 请求；
 * - 按最小静音时长切分自然语句，并在两侧保留少量前后缀缓冲以避免截断字头字尾。
 */
class EnergyThresholdVad(
    private val frameDurationMs: Int = 20,
    private val rmsThreshold: Double = 0.015,
    private val minSpeechDurationMs: Long = 240L,
    private val minSilenceDurationMs: Long = 500L,
    private val speechPaddingMs: Long = 160L,
) : SpeechActivityDetector {

    private data class FrameRange(val startFrame: Int, val endFrameExclusive: Int)

    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> {
        val sampleRate = segment.sampleRateHz
        val channels = segment.channels
        val bytesPerSampleFrame = channels * 2
        if (sampleRate <= 0 || channels <= 0 || segment.endMs <= segment.startMs) {
            return emptyList()
        }
        val totalSampleFrames = segment.pcm16.size / bytesPerSampleFrame
        if (totalSampleFrames <= 0) return emptyList()

        val samplesPerVadFrame = ((sampleRate * frameDurationMs) / 1_000).coerceAtLeast(1)
        val activeFrames = classifyFrames(
            pcm16 = segment.pcm16,
            totalSampleFrames = totalSampleFrames,
            channels = channels,
            samplesPerVadFrame = samplesPerVadFrame,
        )
        if (activeFrames.none { it }) return emptyList()

        val minSilenceFrames = floor(minSilenceDurationMs.toDouble() / frameDurationMs).toInt().coerceAtLeast(0)
        val minSpeechFrames = ceil(minSpeechDurationMs.toDouble() / frameDurationMs).toInt().coerceAtLeast(1)
        val paddingFrames = ceil(speechPaddingMs.toDouble() / frameDurationMs).toInt().coerceAtLeast(0)

        val bridged = bridgeShortSilence(activeFrames, minSilenceFrames)
        val rawRuns = extractActiveRuns(bridged).filter {
            (it.endFrameExclusive - it.startFrame) >= minSpeechFrames
        }
        if (rawRuns.isEmpty()) return emptyList()

        val paddedRuns = mergeOverlappingRuns(
            rawRuns.map { run ->
                FrameRange(
                    startFrame = (run.startFrame - paddingFrames).coerceAtLeast(0),
                    endFrameExclusive = (run.endFrameExclusive + paddingFrames).coerceAtMost(activeFrames.size),
                )
            },
        )

        return paddedRuns.mapNotNull { run ->
            sliceSegment(
                segment = segment,
                run = run,
                samplesPerVadFrame = samplesPerVadFrame,
                totalSampleFrames = totalSampleFrames,
                bytesPerSampleFrame = bytesPerSampleFrame,
            )
        }
    }

    private fun classifyFrames(
        pcm16: ByteArray,
        totalSampleFrames: Int,
        channels: Int,
        samplesPerVadFrame: Int,
    ): BooleanArray {
        val frameCount = ceil(totalSampleFrames.toDouble() / samplesPerVadFrame).toInt()
        val result = BooleanArray(frameCount)
        val bytesPerSampleFrame = channels * 2

        for (frameIdx in 0 until frameCount) {
            val startSampleFrame = frameIdx * samplesPerVadFrame
            val endSampleFrame = minOf(startSampleFrame + samplesPerVadFrame, totalSampleFrames)
            var sumSq = 0.0
            var sampleCount = 0

            for (sf in startSampleFrame until endSampleFrame) {
                val frameByteOffset = sf * bytesPerSampleFrame
                for (ch in 0 until channels) {
                    val byteIndex = frameByteOffset + ch * 2
                    val low = pcm16[byteIndex].toInt() and 0xFF
                    val high = pcm16[byteIndex + 1].toInt()
                    val sample = ((high shl 8) or low).toShort().toDouble() / PCM16_MAX_AMPLITUDE
                    sumSq += sample * sample
                    sampleCount++
                }
            }
            val rms = if (sampleCount > 0) sqrt(sumSq / sampleCount) else 0.0
            result[frameIdx] = rms >= rmsThreshold
        }
        return result
    }

    private fun bridgeShortSilence(
        activeFrames: BooleanArray,
        minSilenceFrames: Int,
    ): BooleanArray {
        if (minSilenceFrames <= 0) return activeFrames.copyOf()
        val out = activeFrames.copyOf()
        var idx = 0
        while (idx < out.size) {
            if (out[idx]) {
                idx++
                continue
            }
            val silenceStart = idx
            while (idx < out.size && !out[idx]) {
                idx++
            }
            val silenceLength = idx - silenceStart
            val hasSpeechBefore = silenceStart > 0
            val hasSpeechAfter = idx < out.size
            if (hasSpeechBefore && hasSpeechAfter && silenceLength <= minSilenceFrames) {
                for (fill in silenceStart until idx) {
                    out[fill] = true
                }
            }
        }
        return out
    }

    private fun extractActiveRuns(activeFrames: BooleanArray): List<FrameRange> {
        val runs = mutableListOf<FrameRange>()
        var idx = 0
        while (idx < activeFrames.size) {
            if (!activeFrames[idx]) {
                idx++
                continue
            }
            val start = idx
            while (idx < activeFrames.size && activeFrames[idx]) {
                idx++
            }
            runs.add(FrameRange(start, idx))
        }
        return runs
    }

    private fun mergeOverlappingRuns(runs: List<FrameRange>): List<FrameRange> {
        if (runs.isEmpty()) return emptyList()
        val merged = mutableListOf<FrameRange>()
        var current = runs.first()
        for (i in 1 until runs.size) {
            val next = runs[i]
            if (next.startFrame <= current.endFrameExclusive) {
                current = FrameRange(
                    startFrame = current.startFrame,
                    endFrameExclusive = maxOf(current.endFrameExclusive, next.endFrameExclusive),
                )
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    private fun sliceSegment(
        segment: AudioPcmSegment,
        run: FrameRange,
        samplesPerVadFrame: Int,
        totalSampleFrames: Int,
        bytesPerSampleFrame: Int,
    ): AudioPcmSegment? {
        val startSampleFrame = (run.startFrame * samplesPerVadFrame).coerceIn(0, totalSampleFrames)
        val endSampleFrame = (run.endFrameExclusive * samplesPerVadFrame).coerceIn(startSampleFrame, totalSampleFrames)
        if (endSampleFrame <= startSampleFrame) return null

        val startByte = startSampleFrame * bytesPerSampleFrame
        val endByte = endSampleFrame * bytesPerSampleFrame
        val durationMs = segment.endMs - segment.startMs
        val startMs = segment.startMs + (startSampleFrame.toLong() * durationMs) / totalSampleFrames
        val endMs = segment.startMs + (endSampleFrame.toLong() * durationMs) / totalSampleFrames
        val clampedEndMs = endMs.coerceIn(startMs, segment.endMs)
        if (clampedEndMs <= startMs) return null

        return AudioPcmSegment(
            startMs = startMs,
            endMs = clampedEndMs,
            sampleRateHz = segment.sampleRateHz,
            channels = segment.channels,
            pcm16 = segment.pcm16.copyOfRange(startByte, endByte),
        )
    }

    private companion object {
        const val PCM16_MAX_AMPLITUDE = 32_768.0
    }
}
