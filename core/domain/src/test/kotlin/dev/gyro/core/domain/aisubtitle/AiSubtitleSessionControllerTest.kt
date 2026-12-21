package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSubtitleSessionControllerTest {

    @Test
    fun syncPlayback_startsAdvancesRestartsOnTrackChangeAndStops() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val feederCalls = AtomicInteger(0)
            val feeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? {
                    feederCalls.incrementAndGet()
                    return if (fromMs >= 16_000L) null else AudioPcmSegment(
                        startMs = fromMs,
                        endMs = fromMs + maxDurationMs,
                        pcm16 = byteArrayOf(1, 2, 3, 4),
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
                        originalText = "line@${segment.startMs}",
                        translatedText = "台词@${segment.startMs}",
                    ),
                )
            }

            val logs = CopyOnWriteArrayList<String>()
            val controller = AiSubtitleSessionController(
                audioFeeder = feeder,
                vad = PassThroughVad,
                cloudTranscriptionEngine = asr,
                onDeviceTranscriptionEngine = asr,
                translationEngine = null,
                scope = scope,
                workerDispatcher = Dispatchers.Default,
                onLog = logs::add,
            )

            val settings = AiSubtitleSettings(
                enabled = true,
                asrApiKey = "sk-test",
                translationEnabled = false,
                chunkDurationMs = 4_000L,
                lookaheadWindowMs = 8_000L,
            )

            controller.syncPlayback("file:///movie.mp4", 1, 0L, true, settings)
            delay(200)
            val running = controller.state.value as AiSubtitleSessionState.Running
            assertTrue(running.processedCuesCount > 0)
            val srt = controller.exportSrt(bilingual = true)
            assertTrue(srt.contains("台词@0"))
            assertTrue(srt.contains("line@0"))
            assertTrue(
                logs.any {
                    it.contains("session start") &&
                        it.contains("asr=fake-asr") &&
                        it.contains("asr_available=true") &&
                        it.contains("translation_configured=false") &&
                        it.contains("translation_preference=CLOUD_OPENAI_COMPATIBLE") &&
                        it.contains("translation=none") &&
                        it.contains("target=off")
                },
            )
            assertFalse(logs.any { it.contains("sk-test") || it.contains("file:///movie.mp4") })

            // Position advance with same key keeps existing cues without restarting/clearing cache.
            val cuesBeforeAdvance = running.processedCuesCount
            controller.syncPlayback("file:///movie.mp4", 1, 500L, true, settings)
            val afterAdvance = controller.state.value as AiSubtitleSessionState.Running
            assertTrue(afterAdvance.processedCuesCount >= cuesBeforeAdvance)

            // Track change restarts cleanly.
            val callsBeforeTrackChange = feederCalls.get()
            controller.syncPlayback("file:///movie.mp4", 2, 500L, true, settings)
            delay(150)
            assertTrue(feederCalls.get() > callsBeforeTrackChange)

            // Disabling stops session and resets to Idle.
            controller.syncPlayback("file:///movie.mp4", 2, 500L, true, settings.copy(enabled = false))
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
        } finally {
            scope.cancel()
        }
    }
}
