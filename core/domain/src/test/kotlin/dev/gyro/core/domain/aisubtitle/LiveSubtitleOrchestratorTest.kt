package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSubtitleOrchestratorTest {

    @Test
    fun unavailableAsrEmitsActionableSessionEndWithoutLeakingMediaUri() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val logs = mutableListOf<String>()
        val asr = object : SpeechTranscriptionEngine {
            override val id = "unavailable-asr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = false
            override suspend fun transcribe(
                segment: AudioPcmSegment,
                sourceLanguage: String,
            ): List<LiveSubtitleCue> = error("must not be called")
        }
        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? = null
            },
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = logs::add,
        )

        orchestrator.start(
            mediaUri = "https://example.com/private.mkv",
            transcriptionEngine = asr,
        )
        advanceUntilIdle()

        assertTrue(orchestrator.state.value is AiSubtitleSessionState.Error)
        assertTrue(
            logs.any {
                it.contains("event=asr_unavailable") &&
                    it.contains("engine=unavailable-asr") &&
                    it.contains("backend=CLOUD_OPENAI_COMPATIBLE")
            },
        )
        val summary = logs.filter { it.contains("stage=session_end") }.single()
        assertTrue(summary.contains("reason=asr_unavailable"))
        assertTrue(summary.contains("vad_spans=0"))
        assertTrue(summary.contains("asr_ok=0 asr_empty=0 asr_error=0 asr_retries=0"))
        assertTrue(summary.contains("cues_published=0"))
        assertTrue(logs.none { it.contains("private.mkv") || it.contains("https://") })
        workerScope.cancel()
    }

    @Test
    fun seekAndRepeatedStopEmitOneSessionSummaryPerEpoch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val logs = mutableListOf<String>()
        val asr = object : SpeechTranscriptionEngine {
            override val id = "idle-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(
                segment: AudioPcmSegment,
                sourceLanguage: String,
            ): List<LiveSubtitleCue> = emptyList()
        }
        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? = null
            },
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = logs::add,
        )

        orchestrator.start("file:///idle.mkv", asr)
        advanceUntilIdle()
        orchestrator.onSeek(10_000L)
        advanceUntilIdle()
        orchestrator.stop()
        orchestrator.stop()
        advanceUntilIdle()

        val summaries = logs.filter { it.contains("stage=session_end") }
        assertEquals(2, summaries.size)
        assertEquals(1, summaries.count { it.contains("reason=seek") })
        assertEquals(1, summaries.count { it.contains("reason=stopped") })
        workerScope.cancel()
    }

    @Test
    fun localTranslationBrieflyCombinesOnlyUpcomingCues() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val batches = mutableListOf<List<String>>()
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String, audioTrackIndex: Int?, fromMs: Long, maxDurationMs: Long,
            ): AudioPcmSegment? = null
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                emptyList<LiveSubtitleCue>()
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "local"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>, contextHistory: List<LiveSubtitleCue>, targetLanguage: String,
            ): List<LiveSubtitleCue> {
                batches += cues.map { it.originalText }
                return cues.map { it.copy(translatedText = "译") }
            }
        }
        val orchestrator = LiveSubtitleOrchestrator(feeder, scope = workerScope, workerDispatcher = dispatcher)
        orchestrator.start("file:///demo", asr, translator, AiSubtitleConfig(targetLanguage = "zh"))
        orchestrator.hydrate(listOf(LiveSubtitleCue(0, 1000, "first")), emptyList())
        runCurrent()
        assertEquals(listOf(listOf("first")), batches)
        orchestrator.hydrate(listOf(LiveSubtitleCue(5000, 5500, "second")), emptyList())
        runCurrent()
        advanceTimeBy(100)
        orchestrator.hydrate(
            listOf(LiveSubtitleCue(6000, 6500, "third"), LiveSubtitleCue(7000, 7500, "fourth")), emptyList(),
        )
        runCurrent()
        assertEquals(listOf("second", "third", "fourth"), batches[1])
        workerScope.cancel()
    }

    @Test
    fun translationRetriesAfterMultipleFailuresWithoutLosingOriginal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        var attempts = 0
        val logs = mutableListOf<String>()
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? = null
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "fake-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                emptyList<LiveSubtitleCue>()
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "retry-translator"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> {
                attempts++
                if (attempts < 4) error("temporary failure")
                return cues.map { it.copy(translatedText = "译文") }
            }
        }
        val orchestrator = LiveSubtitleOrchestrator(
            feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = logs::add,
        )
        orchestrator.start("file:///demo", asr, translator, AiSubtitleConfig(targetLanguage = "zh"))
        orchestrator.hydrate(listOf(LiveSubtitleCue(0L, 1_000L, "source")), listOf(0L to 1_000L))
        advanceUntilIdle()
        assertEquals(4, attempts)
        assertEquals("source", orchestrator.snapshotCues().single().originalText)
        assertEquals("译文", orchestrator.snapshotCues().single().translatedText)
        orchestrator.stop()
        advanceUntilIdle()
        val summary = logs.filter { it.contains("stage=session_end") }.single()
        assertTrue(summary.contains("reason=stopped"))
        assertTrue(summary.contains("translation_ok=1 translation_empty=0 translation_error=3"))
        assertTrue(
            logs.any {
                it.contains("stage=translation") &&
                    it.contains("status=error") &&
                    it.contains("error=IllegalStateException")
            },
        )
        assertTrue(logs.none { it.contains("temporary failure") })
        workerScope.cancel()
    }

    @Test
    fun lookaheadPipeline_prefetchesWindowTranslatesWithContextAndHitsCacheOnBackSeek() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val asrCalls = AtomicInteger(0)
        val recordedContext = mutableListOf<List<String>>()

        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? = if (fromMs >= 16_000L) {
                null
            } else {
                AudioPcmSegment(
                    startMs = fromMs,
                    endMs = minOf(16_000L, fromMs + maxDurationMs),
                    pcm16 = byteArrayOf(1, 2, 3, 4),
                )
            }
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "fake-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                asrCalls.incrementAndGet()
                return listOf(
                    LiveSubtitleCue(
                        startMs = segment.startMs + 200L,
                        endMs = segment.endMs - 200L,
                        originalText = "Line@${segment.startMs}",
                    ),
                )
            }
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "fake-translator"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> {
                recordedContext += contextHistory.map { it.originalText }
                return cues.map { it.copy(translatedText = "[$targetLanguage] ${it.originalText}") }
            }
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(
                sourceLanguage = "en",
                targetLanguage = "zh",
                lookaheadWindowMs = 10_000L,
                chunkDurationMs = 5_000L,
                contextWindowLines = 2,
            ),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        // Lookahead window [0, 10_000) processed in two 5s chunks without playback advancing yet.
        assertEquals(2, asrCalls.get())
        assertEquals(listOf(emptyList(), listOf("Line@0")), recordedContext)

        val stateAtStart = orchestrator.state.value as AiSubtitleSessionState.Running
        assertEquals(AiSubtitleBackendKind.ON_DEVICE_LOCAL, stateAtStart.backendKind)
        assertEquals(10_000L, stateAtStart.bufferedUntilMs)

        // Advance playback to 500ms -> hits cached cue for [0, 5s) and fetches a full 5s chunk [10s, 15s).
        orchestrator.onPlaybackPositionChanged(500L)
        advanceUntilIdle()
        assertEquals(3, asrCalls.get())
        assertEquals(
            "[zh] Line@0",
            (orchestrator.state.value as AiSubtitleSessionState.Running).activeCue?.translatedText,
        )

        // Advance past 5s -> horizon shifts to 15.5s so remaining [15s, 16s) gets prefetched.
        orchestrator.onPlaybackPositionChanged(5_500L)
        advanceUntilIdle()

        assertEquals(4, asrCalls.get())
        val runningAt5500 = orchestrator.state.value as AiSubtitleSessionState.Running
        assertEquals("[zh] Line@5000", runningAt5500.activeCue?.translatedText)

        // Seek backwards to 500ms -> [500, 10500) is already covered in cache -> 0 extra ASR calls!
        orchestrator.onSeek(500L)
        advanceUntilIdle()
        assertEquals(4, asrCalls.get())
        assertTrue(orchestrator.exportSrt(bilingual = true).contains("[zh] Line@0\nLine@0"))

        workerScope.cancel()
    }

    @Test
    fun seekEpochIsolation_discardsInFlightStaleTranscriptionResults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val firstAsrStarted = CompletableDeferred<Unit>()
        val releaseFirstAsr = CompletableDeferred<Unit>()

        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment = AudioPcmSegment(
                startMs = fromMs,
                endMs = fromMs + maxDurationMs,
                pcm16 = byteArrayOf(1),
            )
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "gate-asr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                if (segment.startMs < 10_000L) {
                    firstAsrStarted.complete(Unit)
                    releaseFirstAsr.await()
                    return listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "STALE_0"))
                }
                return listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "FRESH_${segment.startMs}"))
            }
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            config = AiSubtitleConfig(lookaheadWindowMs = 5_000L, chunkDurationMs = 5_000L),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()
        firstAsrStarted.await()

        // Seek far forward while [0, 5000) ASR is still in flight.
        orchestrator.onSeek(60_000L)
        releaseFirstAsr.complete(Unit)
        advanceUntilIdle()

        val committedTexts = orchestrator.snapshotCues().map { it.originalText }
        assertTrue(committedTexts.none { it.startsWith("STALE") })
        assertEquals(listOf("FRESH_60000"), committedTexts)

        workerScope.cancel()
    }

    @Test
    fun incrementalPlaybackTicks_alwaysRequestFullChunkDuration() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val requestedDurations = mutableListOf<Long>()

        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? {
                requestedDurations += maxDurationMs
                return if (fromMs >= 24_000L) {
                    null
                } else {
                    AudioPcmSegment(fromMs, fromMs + maxDurationMs, pcm16 = byteArrayOf(1, 2, 3, 4))
                }
            }
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "fake-asr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) = listOf(
                LiveSubtitleCue(segment.startMs, segment.endMs, "Cue@${segment.startMs}"),
            )
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            config = AiSubtitleConfig(lookaheadWindowMs = 12_000L, chunkDurationMs = 8_000L),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        // Simulate small 100ms playback ticks that push horizonMs just past bufferedUntil.
        orchestrator.onPlaybackPositionChanged(4_100L)
        advanceUntilIdle()
        orchestrator.onPlaybackPositionChanged(12_100L)
        advanceUntilIdle()

        assertTrue(requestedDurations.isNotEmpty())
        assertTrue(requestedDurations.all { it == 8_000L })
        assertEquals(3, orchestrator.snapshotCues().size)

        workerScope.cancel()
    }

    @Test
    fun repeatedSingleSpanAsrFailures_doNotMarkCoveredAndSurfaceError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val logs = mutableListOf<String>()
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment = AudioPcmSegment(fromMs, fromMs + maxDurationMs, pcm16 = byteArrayOf(1, 2, 3, 4))
        }
        val failingAsr = object : SpeechTranscriptionEngine {
            override val id = "failing-asr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                throw IllegalStateException("ASR HTTP 400: unsupported format")
            }
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = logs::add,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = failingAsr,
            config = AiSubtitleConfig(lookaheadWindowMs = 12_000L, chunkDurationMs = 8_000L),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        // Retry 1 & 2 yield without marking covered; 3rd consecutive failure surfaces Error.
        orchestrator.onPlaybackPositionChanged(200L)
        advanceUntilIdle()
        orchestrator.onPlaybackPositionChanged(400L)
        advanceUntilIdle()

        val state = orchestrator.state.value
        assertTrue(state is AiSubtitleSessionState.Error)
        assertTrue((state as AiSubtitleSessionState.Error).reason.contains("ASR HTTP 400"))
        assertTrue(
            logs.any {
                it.contains("stage=asr") &&
                    it.contains("status=error") &&
                    it.contains("error=IllegalStateException")
            },
        )
        val summary = logs.filter { it.contains("stage=session_end") }.single()
        assertTrue(summary.contains("reason=worker_error error=IllegalStateException"))
        assertTrue(summary.contains("asr_error=3"))
        assertTrue(logs.none { it.contains("ASR HTTP 400") })

        workerScope.cancel()
    }

    @Test
    fun tailSpanTouchingChunkBoundary_isDeferredAndExtractedCleanlyNextPass() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val requestedStarts = mutableListOf<Long>()

        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? {
                requestedStarts += fromMs
                return if (fromMs >= 10_000L) {
                    null
                } else {
                    AudioPcmSegment(fromMs, fromMs + maxDurationMs, pcm16 = byteArrayOf(1, 2, 3, 4))
                }
            }
        }

        val vad = object : SpeechActivityDetector {
            override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
                when (segment.startMs) {
                    0L -> listOf(
                        AudioPcmSegment(1_000L, 3_000L, pcm16 = byteArrayOf(1)),
                        AudioPcmSegment(6_500L, 8_000L, pcm16 = byteArrayOf(2)),
                    )
                    6_500L -> listOf(
                        AudioPcmSegment(6_500L, 9_500L, pcm16 = byteArrayOf(2, 3)),
                    )
                    else -> emptyList()
                }
        }

        val transcribedTexts = mutableListOf<String>()
        val asr = object : SpeechTranscriptionEngine {
            override val id = "tail-test-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                val text = "line_${segment.startMs}_${segment.endMs}"
                transcribedTexts += text
                return listOf(LiveSubtitleCue(segment.startMs, segment.endMs, text))
            }
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            vad = vad,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            config = AiSubtitleConfig(lookaheadWindowMs = 12_000L, chunkDurationMs = 8_000L),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        assertEquals(listOf(0L, 6_500L), requestedStarts)
        assertEquals(listOf("line_1000_3000", "line_6500_9500"), transcribedTexts)

        workerScope.cancel()
    }

    @Test
    fun windowCues_areBatchTranslatedTogetherWithNonOverlappingReadingPadding() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? = if (fromMs > 0L) {
                null
            } else {
                AudioPcmSegment(0L, 15_000L, pcm16 = byteArrayOf(1, 2, 3, 4))
            }
        }
        val vad = object : SpeechActivityDetector {
            override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
                listOf(
                    AudioPcmSegment(1_000L, 1_400L, pcm16 = byteArrayOf(1)),
                    AudioPcmSegment(2_000L, 2_300L, pcm16 = byteArrayOf(2)),
                    AudioPcmSegment(5_000L, 5_500L, pcm16 = byteArrayOf(3)),
                )
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "batch-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "ja_${segment.startMs}"))
        }
        val translationBatches = mutableListOf<Int>()
        val translator = object : SubtitleTranslationEngine {
            override val id = "batch-translator"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> {
                translationBatches += cues.size
                return cues.map { it.copy(translatedText = "zh_${it.originalText}") }
            }
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            vad = vad,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(lookaheadWindowMs = 25_000L, chunkDurationMs = 15_000L, targetLanguage = "zh-CN"),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        assertEquals(listOf(3), translationBatches)
        val cues = orchestrator.snapshotCues()
        assertEquals(3, cues.size)
        // Cue 0 (1000..1400) padded to 1950 (clamped before Cue 1 at 2000 - 50)
        assertEquals(1_950L, cues[0].endMs)
        // Cue 1 (2000..2300) padded to min display 1200ms -> 3200
        assertEquals(3_200L, cues[1].endMs)
        // Cue 2 (5000..5500) padded to min display 1200ms -> 6200
        assertEquals(6_200L, cues[2].endMs)

        workerScope.cancel()
    }

    @Test
    fun consecutiveExtractionFailuresSurfaceSessionError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val logs = mutableListOf<String>()
        var attempts = 0
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? = null

            override suspend fun readSegmentResult(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioExtractResult {
                attempts++
                return AudioExtractResult.Failure("HTTP 401 unauthorized")
            }
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "dummy"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) = emptyList<LiveSubtitleCue>()
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = logs::add,
        )
        orchestrator.start("https://example.com/private.mkv", asr, initialPositionMs = 0L)
        advanceUntilIdle()

        assertEquals(3, attempts)
        val state = orchestrator.state.value
        assertTrue(state is AiSubtitleSessionState.Error)
        assertTrue((state as AiSubtitleSessionState.Error).reason.contains("401"))
        assertTrue(logs.any { it.contains("event=extract_failed") })
        assertTrue(
            logs.any {
                it.contains("stage=session_end") &&
                    it.contains("reason=worker_error error=IllegalStateException")
            },
        )
        assertTrue(logs.none { it.contains("401") || it.contains("private.mkv") })
        workerScope.cancel()
    }

    @Test
    fun pauseWorkerPreservesCommittedCuesForExport() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? = if (fromMs == 0L) {
                AudioPcmSegment(0L, 4_000L, pcm16 = byteArrayOf(1, 2))
            } else {
                null
            }
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "dummy"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "Line at end"))
        }

        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
        )
        orchestrator.start("file:///movie.mkv", asr, initialPositionMs = 0L)
        advanceUntilIdle()

        orchestrator.pauseWorker()
        assertTrue(orchestrator.exportSrt(bilingual = false).contains("Line at end"))
        workerScope.cancel()
    }

    @Test
    fun twoStageDeliveryAndHydrateSkipAlreadyCoveredIntervals() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val extractedStarts = mutableListOf<Long>()
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String,
                audioTrackIndex: Int?,
                fromMs: Long,
                maxDurationMs: Long,
            ): AudioPcmSegment? {
                extractedStarts += fromMs
                return if (fromMs < 10_000L) {
                    AudioPcmSegment(fromMs, fromMs + 4_000L, pcm16 = byteArrayOf(1, 2))
                } else {
                    null
                }
            }
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "Orig ${segment.startMs}"))
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "tr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ) = cues.map { it.copy(translatedText = "译:${it.originalText}") }
        }
        val updates = mutableListOf<List<LiveSubtitleCue>>()
        val orchestrator = LiveSubtitleOrchestrator(
            audioFeeder = feeder,
            scope = workerScope,
            workerDispatcher = dispatcher,
            onCuesUpdated = { cues, _ -> updates += cues },
            isNativeTrackMountedProvider = { true },
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(lookaheadWindowMs = 12_000L, chunkDurationMs = 5_000L, targetLanguage = "zh-CN"),
            initialPositionMs = 0L,
        )
        orchestrator.hydrate(
            cues = listOf(LiveSubtitleCue(0L, 4_000L, "Cached", "已缓存")),
            coveredIntervals = listOf(0L to 5_000L),
        )
        advanceUntilIdle()

        // Covered interval 0..5000 was skipped; extraction started at 5000ms
        assertEquals(listOf(5_000L, 9_000L), extractedStarts)
        // Two-stage delivery: original cue emitted before translation, then updated with translation
        assertTrue(updates.any { list -> list.any { it.originalText == "Orig 5000" && it.translatedText == null } })
        assertTrue(updates.any { list -> list.any { it.originalText == "Orig 5000" && it.translatedText == "译:Orig 5000" } })
        val running = orchestrator.state.value as AiSubtitleSessionState.Running
        assertTrue(running.isNativeTrackMounted)
        workerScope.cancel()
    }

    @Test
    fun timelineCacheTrimsSlightOverlapInsteadOfDeletingNeighborCue() {
        val cache = LiveSubtitleTimelineCache()
        cache.upsertCues(listOf(LiveSubtitleCue(888_430L, 892_600L, "Prev line", "上一句")))
        // Next cue's 150ms pre-roll overlaps Prev line's tail hold by 300ms
        cache.upsertCues(listOf(LiveSubtitleCue(892_300L, 896_600L, "Next line", "下一句")))

        val cues = cache.snapshotCommittedCues()
        assertEquals(2, cues.size)
        assertEquals(892_250L, cues[0].endMs)
        assertEquals("上一句", cues[0].translatedText)
        assertEquals("下一句", cues[1].translatedText)

        // Updating same cue with revised translation still replaces cleanly
        cache.upsertCues(listOf(LiveSubtitleCue(888_430L, 892_250L, "Prev line", "修正译文")))
        val updated = cache.snapshotCommittedCues()
        assertEquals(2, updated.size)
        assertEquals("修正译文", updated[0].translatedText)
    }

    @Test
    fun hydratedUntranslatedCuesAreTranslatedEvenWhenAudioIsCovered() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String, audioTrackIndex: Int?, fromMs: Long, maxDurationMs: Long,
            ): AudioPcmSegment? = null
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                emptyList<LiveSubtitleCue>()
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "translator"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>, contextHistory: List<LiveSubtitleCue>, targetLanguage: String,
            ) = cues.map { it.copy(translatedText = "译文") }
        }
        val orchestrator = LiveSubtitleOrchestrator(feeder, scope = workerScope, workerDispatcher = dispatcher)
        orchestrator.start("file:///demo", asr, translator, AiSubtitleConfig(targetLanguage = "zh"))
        orchestrator.hydrate(listOf(LiveSubtitleCue(0L, 2_000L, "source")), listOf(0L to 30_000L))
        advanceUntilIdle()
        assertEquals("译文", orchestrator.snapshotCues().single().translatedText)
        workerScope.cancel()
    }

    @Test
    fun urgentUpcomingTranslationsPreemptPastBackfill() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val feeder = object : LookaheadAudioFeeder {
            override suspend fun readSegment(
                mediaUri: String, audioTrackIndex: Int?, fromMs: Long, maxDurationMs: Long,
            ): AudioPcmSegment? = null
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                emptyList<LiveSubtitleCue>()
        }
        val translatedStarts = mutableListOf<List<Long>>()
        val translator = object : SubtitleTranslationEngine {
            override val id = "translator"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>, contextHistory: List<LiveSubtitleCue>, targetLanguage: String,
            ): List<LiveSubtitleCue> {
                translatedStarts += cues.map { it.startMs }
                return cues.map { it.copy(translatedText = "译:${it.originalText}") }
            }
        }
        val orchestrator = LiveSubtitleOrchestrator(feeder, scope = workerScope, workerDispatcher = dispatcher)
        // Playhead at 30_000ms; stale past cue at 0..2s (28s old), recent past cue at 25..27s,
        // and 4 urgent upcoming batches within +8s
        orchestrator.start(
            mediaUri = "file:///demo",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(chunkDurationMs = 2_000L, targetLanguage = "zh-CN"),
            initialPositionMs = 30_000L,
        )
        orchestrator.hydrate(
            cues = listOf(
                LiveSubtitleCue(0L, 2_000L, "stale-past"),
                LiveSubtitleCue(25_000L, 27_000L, "recent-past"),
                LiveSubtitleCue(30_500L, 31_000L, "u1"),
                LiveSubtitleCue(32_600L, 33_000L, "u2"),
                LiveSubtitleCue(34_700L, 35_000L, "u3"),
                LiveSubtitleCue(36_800L, 37_500L, "u4"),
            ),
            coveredIntervals = listOf(0L to 60_000L),
        )
        advanceUntilIdle()

        val flattened = translatedStarts.flatten()
        assertEquals(listOf(30_500L, 32_600L, 34_700L, 36_800L, 25_000L), flattened)
        workerScope.cancel()
    }
}
