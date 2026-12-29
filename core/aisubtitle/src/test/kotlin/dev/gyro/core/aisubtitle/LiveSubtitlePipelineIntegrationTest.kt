package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSubtitlePipelineIntegrationTest {

    private val sampleRate = 16_000

    @Test
    fun pipeline_runsVadTranslationFallbackSeekRaceAndExportsConsistentSrt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val feeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? {
                    if (fromMs >= 10_000L) return null
                    // 1000ms speech, 1000ms silence, 1000ms speech
                    val pcm = concat(
                        tonePcm(1_000, 0.25),
                        silentPcm(1_000),
                        tonePcm(1_000, 0.25),
                    )
                    return AudioPcmSegment(
                        startMs = fromMs,
                        endMs = fromMs + 3_000L,
                        pcm16 = pcm,
                    )
                }
            }

            val asr = object : SpeechTranscriptionEngine {
                override val id: String = "fake-asr"
                override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                override fun isAvailable(): Boolean = true
                override suspend fun transcribe(
                    segment: AudioPcmSegment,
                    sourceLanguage: String,
                ): List<LiveSubtitleCue> = listOf(
                    LiveSubtitleCue(
                        startMs = segment.startMs,
                        endMs = segment.endMs,
                        originalText = "Speech at ${segment.startMs}",
                    ),
                )
            }

            val translatorCalls = AtomicInteger(0)
            val translator = object : SubtitleTranslationEngine {
                override val id: String = "flaky-translator"
                override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                override fun isAvailable(): Boolean = true
                override suspend fun translate(
                    cues: List<LiveSubtitleCue>,
                    contextHistory: List<LiveSubtitleCue>,
                    targetLanguage: String,
                ): List<LiveSubtitleCue> {
                    // First call fails -> degrades gracefully to original text; subsequent calls succeed.
                    if (translatorCalls.incrementAndGet() == 1) {
                        throw IOException("temporary translation timeout")
                    }
                    return cues.map { it.copy(translatedText = "译:${it.originalText}") }
                }
            }

            val orchestrator = LiveSubtitleOrchestrator(
                audioFeeder = feeder,
                vad = object : SpeechActivityDetector {
                    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> {
                        val third = segment.pcm16.size / 3
                        return listOf(
                            segment.copy(
                                endMs = segment.startMs + 1_000L,
                                pcm16 = segment.pcm16.copyOfRange(0, third),
                            ),
                            segment.copy(
                                startMs = segment.startMs + 2_000L,
                                pcm16 = segment.pcm16.copyOfRange(2 * third, segment.pcm16.size),
                            ),
                        )
                    }
                },
                scope = scope,
                workerDispatcher = Dispatchers.Default,
            )

            orchestrator.start(
                mediaUri = "file:///demo.mkv",
                transcriptionEngine = asr,
                translationEngine = translator,
                config = AiSubtitleConfig(
                    sourceLanguage = "en",
                    targetLanguage = "zh-CN",
                    lookaheadWindowMs = 6_000L,
                    chunkDurationMs = 3_000L,
                ),
                initialPositionMs = 0L,
            )

            withTimeout(10_000L) {
                while (orchestrator.snapshotCues().none { !it.translatedText.isNullOrBlank() }) delay(20)
            }
            val state = orchestrator.state.value as AiSubtitleSessionState.Running
            assertTrue(state.processedCuesCount >= 2)
            val srt = orchestrator.exportSrt(bilingual = true)
            assertTrue(srt.contains("Speech at 0"))
            assertTrue(srt.contains("译:Speech at"))

            // Rapid seek discards prior lookahead and continues cleanly at new position.
            // The second seek lands inside the tolerance window, so work resumes from 6000ms.
            orchestrator.onSeek(6_000L)
            orchestrator.onSeek(7_000L)
            withTimeout(10_000L) {
                while (orchestrator.snapshotCues().none {
                        it.startMs >= 6_000L && it.originalText.startsWith("Speech at 6")
                    } ||
                    orchestrator.snapshotCues().none { it.startMs >= 8_000L }
                ) delay(20)
            }
            val afterSeek = orchestrator.state.value
            assertTrue(afterSeek is AiSubtitleSessionState.Running)
            val cuesAfterSeek = orchestrator.snapshotCues()
            assertTrue(cuesAfterSeek.any { it.startMs >= 6_000L && it.originalText.startsWith("Speech at 6") })
            assertTrue(cuesAfterSeek.any { it.startMs >= 8_000L })
        } finally {
            scope.cancel()
        }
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
