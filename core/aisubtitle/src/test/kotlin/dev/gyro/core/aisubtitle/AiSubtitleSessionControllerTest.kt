package dev.gyro.core.aisubtitle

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
import kotlinx.coroutines.withTimeout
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
            awaitCondition { (controller.state.value as? AiSubtitleSessionState.Running)?.let { it.processedCuesCount > 0 } == true }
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
            awaitCondition { feederCalls.get() > callsBeforeTrackChange }

            // Disabling stops session and resets to Idle.
            controller.syncPlayback("file:///movie.mp4", 2, 500L, true, settings.copy(enabled = false))
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun syncPlayback_withDebounceCoalescesRapidSwitchBurstAndCancelsOnDisable() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val feeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? = null
            }
            val asr = object : SpeechTranscriptionEngine {
                override val id: String = "fake-asr"
                override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                override fun isAvailable(): Boolean = true
                override suspend fun transcribe(
                    segment: AudioPcmSegment,
                    sourceLanguage: String,
                ): List<LiveSubtitleCue> = emptyList()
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
                startDebounceMs = DEBOUNCE_MS,
            )

            val settings = AiSubtitleSettings(
                enabled = true,
                asrApiKey = "sk-test",
                translationEnabled = false,
            )

            // Burst simulating media switch + late track resolution + position ticks.
            controller.syncPlayback("file:///ep2.mp4", null, 0L, true, settings)
            delay(20)
            controller.syncPlayback("file:///ep2.mp4", 1, 100L, true, settings)
            delay(20)
            controller.syncPlayback("file:///ep2.mp4", 1, 350L, true, settings)

            // Still inside debounce window: no session start yet.
            assertEquals(0, logs.count { it.startsWith("session start") })

            awaitCondition { logs.any { it.startsWith("session start") } }
            val starts = logs.filter { it.startsWith("session start") }
            assertEquals(1, starts.size)
            assertTrue(starts.single().contains("track=1"))
            assertTrue(starts.single().contains("pos=350ms"))

            // Rapid switch followed by disable before debounce fires should start zero sessions.
            controller.syncPlayback("file:///ep3.mp4", 1, 0L, true, settings)
            delay(20)
            controller.syncPlayback("file:///ep3.mp4", 1, 0L, true, settings.copy(enabled = false))
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
            // Wait past the debounce window to prove no delayed start fires after disable.
            delay(DEBOUNCE_MS * 2)
            assertEquals(1, logs.count { it.startsWith("session start") })
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun stop_ignoresStaleOwnerAfterNewOwnerClaimsSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val feeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? = null
            }
            val asr = object : SpeechTranscriptionEngine {
                override val id: String = "fake-asr"
                override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                override fun isAvailable(): Boolean = true
                override suspend fun transcribe(
                    segment: AudioPcmSegment,
                    sourceLanguage: String,
                ): List<LiveSubtitleCue> = emptyList()
            }
            val controller = AiSubtitleSessionController(
                audioFeeder = feeder,
                vad = PassThroughVad,
                cloudTranscriptionEngine = asr,
                onDeviceTranscriptionEngine = asr,
                translationEngine = null,
                scope = scope,
                workerDispatcher = Dispatchers.Default,
            )
            val settings = AiSubtitleSettings(
                enabled = true,
                asrApiKey = "sk-test",
                translationEnabled = false,
            )
            val oldOwner = Any()
            val newOwner = Any()

            controller.syncPlayback("file:///ep1.mp4", 1, 0L, true, settings, owner = oldOwner)
            controller.syncPlayback("file:///ep2.mp4", 1, 0L, true, settings, owner = newOwner)
            // Stale VM onCleared() must not tear down the new VM's session.
            controller.stop(owner = oldOwner)
            assertTrue(controller.state.value is AiSubtitleSessionState.Running)
            // Current owner stops cleanly.
            controller.stop(owner = newOwner)
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unconfiguredEngine_isConfiguredFalse_andSyncStaysIdleWithoutError() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val feeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? = null
            }
            val unavailableAsr = object : SpeechTranscriptionEngine {
                override val id: String = "unavailable-asr"
                override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
                override fun isAvailable(): Boolean = false
                override suspend fun transcribe(
                    segment: AudioPcmSegment,
                    sourceLanguage: String,
                ): List<LiveSubtitleCue> = emptyList()
            }
            val logs = CopyOnWriteArrayList<String>()
            val controller = AiSubtitleSessionController(
                audioFeeder = feeder,
                vad = PassThroughVad,
                cloudTranscriptionEngine = unavailableAsr,
                onDeviceTranscriptionEngine = unavailableAsr,
                translationEngine = null,
                scope = scope,
                workerDispatcher = Dispatchers.Default,
                onLog = logs::add,
            )
            val settings = AiSubtitleSettings(
                enabled = true,
                backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                translationEnabled = false,
            )

            assertFalse(controller.isConfigured(settings))
            controller.syncPlayback("file:///movie.mp4", 1, 0L, true, settings)
            awaitCondition { logs.any { it.contains("session skipped (asr_unavailable)") } }
            assertEquals(AiSubtitleSessionState.Idle, controller.state.value)
            assertTrue(logs.any { it.contains("session skipped (asr_unavailable)") })
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        private const val DEBOUNCE_MS = 200L
        private const val AWAIT_TIMEOUT_MS = 5_000L
    }

    private suspend fun awaitCondition(condition: () -> Boolean) {
        withTimeout(AWAIT_TIMEOUT_MS) {
            while (!condition()) delay(10L)
        }
    }
}
