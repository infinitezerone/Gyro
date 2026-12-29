package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamingSubtitlePipelineTest {

    @Test
    fun streamingPipeline_crossesChunkBoundariesWithoutDeferTailAndTranslates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)

        val chunks = listOf(
            AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2)),
            AudioPcmSegment(1_000L, 2_000L, pcm16 = byteArrayOf(3, 4)),
            AudioPcmSegment(2_000L, 3_000L, pcm16 = byteArrayOf(5, 6)),
        )
        var readIdx = 0
        var closed = false
        val fakeStream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult =
                if (readIdx < chunks.size) {
                    AudioExtractResult.Segment(chunks[readIdx++])
                } else {
                    AudioExtractResult.EndOfStream
                }

            override suspend fun seek(positionMs: Long) = true
            override fun cancel() = Unit
            override fun close() {
                closed = true
            }
        }

        // Emits one complete utterance spanning 500ms..2500ms when chunk #2 arrives
        val fakeVad = object : StreamingVadSession {
            private var seen = 0
            override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> {
                seen++
                return if (seen == 2) {
                    listOf(AudioPcmSegment(500L, 2_500L, pcm16 = byteArrayOf(10, 20)))
                } else {
                    emptyList()
                }
            }

            override suspend fun flush(): List<AudioPcmSegment> = emptyList()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }

        var asrAttempts = 0
        val logs = mutableListOf<String>()
        val asr = object : SpeechTranscriptionEngine {
            override val id = "stream-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                if (++asrAttempts == 1) error("temporary ASR failure")
                return listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "Cross-boundary line"))
            }
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "stream-tr"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ) = cues.map { it.copy(translatedText = "跨边界句") }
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
            onLog = { logs += it },
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = fakeStream
            },
            streamingVadFactory = StreamingVadFactory { fakeVad },
        )

        orchestrator.start(
            mediaUri = "https://example.com/stream.mkv",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(lookaheadWindowMs = 10_000L, targetLanguage = "zh-CN"),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        val cues = orchestrator.snapshotCues()
        assertEquals(1, cues.size)
        assertEquals(2, asrAttempts)
        assertEquals("Cross-boundary line", cues[0].originalText)
        assertEquals("跨边界句", cues[0].translatedText)

        orchestrator.stop()
        advanceUntilIdle()
        assertTrue(closed)
        assertTrue(logs.any { it.contains("stage=vad") && it.contains("spans_emitted=1") })
        assertTrue(logs.any { it.contains("stage=asr") && it.contains("status=ok") })
        assertTrue(logs.any { it.contains("stage=translation") && it.contains("completed=1") })
        assertTrue(logs.any { it.contains("stage=publish") })
        assertTrue(logs.any { it.contains("stage=stream status=ok") && it.contains("vad=streaming") })
        assertTrue(logs.any { it.contains("event=vad_selected vad=streaming path=stream") })
        val summary = logs.filter { it.contains("stage=session_end") }.single()
        assertTrue(summary.contains("reason=stopped"))
        assertTrue(summary.contains("vad_spans=1"))
        assertTrue(summary.contains("asr_ok=1 asr_empty=0 asr_error=0 asr_retries=1"))
        assertTrue(summary.contains("cues_published=1 publish_events=1"))
        assertTrue(summary.contains("translation_ok=1"))
        assertTrue(logs.none { it.contains("Cross-boundary line") })
        assertTrue(logs.none { it.contains("example.com") })
        workerScope.cancel()
    }

    @Test
    fun streamingPipeline_pausesOnLookaheadHorizonAndFallsBackWhenOpenReturnsNull() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        var readCalls = 0
        val fakeStream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult {
                val start = readCalls * 2_000L
                readCalls++
                return AudioExtractResult.Segment(AudioPcmSegment(start, start + 2_000L, pcm16 = byteArrayOf(1, 2)))
            }

            override suspend fun seek(positionMs: Long) = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val fakeVad = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = emptyList<AudioPcmSegment>()
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "dummy"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) = emptyList<LiveSubtitleCue>()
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
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = fakeStream
            },
            streamingVadFactory = StreamingVadFactory { fakeVad },
        )

        orchestrator.start(
            mediaUri = "file:///demo.mkv",
            transcriptionEngine = asr,
            config = AiSubtitleConfig(lookaheadWindowMs = 4_000L),
            initialPositionMs = 0L,
        )
        advanceUntilIdle()
        // 0..2000, 2000..4000 -> cursor reaches 4000ms horizon and suspends
        assertEquals(2, readCalls)

        orchestrator.onPlaybackPositionChanged(2_000L)
        advanceUntilIdle()
        // horizon advances to 6000ms -> reads 4000..6000 and suspends again
        assertEquals(3, readCalls)

        orchestrator.stop()

        // Fallback test when openStream returns null
        var feederCalled = false
        val fallbackLogs = mutableListOf<String>()
        val fallbackOrchestrator = LiveSubtitleOrchestrator(
            audioFeeder = object : LookaheadAudioFeeder {
                override suspend fun readSegment(
                    mediaUri: String,
                    audioTrackIndex: Int?,
                    fromMs: Long,
                    maxDurationMs: Long,
                ): AudioPcmSegment? {
                    feederCalled = true
                    return null
                }
            },
            scope = workerScope,
            workerDispatcher = dispatcher,
            onLog = { fallbackLogs += it },
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = null
            },
        )
        fallbackOrchestrator.start("file:///fallback.mkv", asr, initialPositionMs = 0L)
        advanceUntilIdle()
        assertTrue(feederCalled)
        assertTrue(fallbackLogs.any { it.contains("stage=stream status=open_failed fallback=legacy") })
        fallbackOrchestrator.stop()
        advanceUntilIdle()
        val fallbackSummary = fallbackLogs.filter { it.contains("stage=session_end") }.single()
        assertTrue(fallbackSummary.contains("reason=stopped"))
        assertTrue(fallbackLogs.none { it.contains("fallback.mkv") })
        workerScope.cancel()
    }

    @Test
    fun unavailableStreamingVadSurfacesSessionError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        var read = 0
        val fakeStream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult =
                if (read++ == 0) {
                    AudioExtractResult.Segment(
                        AudioPcmSegment(0L, 1_000L, pcm16 = ByteArray(32_000)),
                    )
                } else {
                    AudioExtractResult.EndOfStream
                }

            override suspend fun seek(positionMs: Long) = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "dummy"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                emptyList<LiveSubtitleCue>()
        }
        val logs = mutableListOf<String>()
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
            onLog = { logs += it },
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = fakeStream
            },
            streamingVadFactory = object : StreamingVadFactory {
                override val id = "silero"
                override suspend fun openSession(): StreamingVadSession? = null
            },
        )

        orchestrator.start(
            mediaUri = "file:///silent.mkv",
            transcriptionEngine = asr,
            initialPositionMs = 0L,
        )
        advanceUntilIdle()

        val state = orchestrator.state.value
        assertTrue(state is AiSubtitleSessionState.Error)
        assertEquals("Silero VAD is unavailable", (state as AiSubtitleSessionState.Error).reason)
        assertTrue(logs.any { it.contains("event=vad_unavailable vad=silero") })
        assertTrue(logs.none { it.contains("vad=energy") })
        assertTrue(logs.none { it.contains("to=energy") })

        orchestrator.stop()
        advanceUntilIdle()
        val summary = logs.filter { it.contains("stage=session_end") }.single()
        assertTrue(summary.contains("reason=worker_error"))
        assertTrue(summary.contains("stream_vad_reopens=0"))
        workerScope.cancel()
    }

    @Test
    fun duplicateSeekAtSamePositionDoesNotReopenStreamAndUntranscribedSpeechIsNotCovered() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        var openCount = 0
        val fakeStream = object : AudioPcmStream {
            private var idx = 0
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult {
                return if (idx == 0) {
                    idx++
                    AudioExtractResult.Segment(AudioPcmSegment(10_000L, 11_000L, pcm16 = byteArrayOf(1, 2)))
                } else {
                    AudioExtractResult.EndOfStream
                }
            }

            override suspend fun seek(positionMs: Long) = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val fakeVad = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = listOf(segment)
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val failingAsr = object : SpeechTranscriptionEngine {
            override val id = "fail-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String): List<LiveSubtitleCue> {
                throw IllegalStateException("asr transient")
            }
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
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long): AudioPcmStream {
                    openCount++
                    return fakeStream
                }
            },
            streamingVadFactory = StreamingVadFactory { fakeVad },
        )

        orchestrator.start("file:///demo.mkv", failingAsr, initialPositionMs = 10_000L)
        orchestrator.onSeek(10_200L)
        advanceUntilIdle()

        // Duplicate onSeek within tolerance did not re-open the stream
        assertEquals(1, openCount)
        // Because ASR failed, 10_000..11_000 was NOT marked covered
        assertTrue(orchestrator.snapshotCoveredIntervals().isEmpty())
        orchestrator.stop()
        workerScope.cancel()
    }

    @Test
    fun laggingAudioIsProcessedWhileTranslationWaits() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workerScope = CoroutineScope(SupervisorJob() + dispatcher)
        val readGate = CompletableDeferred<Unit>()
        val translationGate = CompletableDeferred<Unit>()
        var index = 0
        val stream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult {
                readGate.await()
                if (index == 3) return AudioExtractResult.EndOfStream
                val start = index++ * 1_000L
                return AudioExtractResult.Segment(
                    AudioPcmSegment(start, start + 1_000L, pcm16 = byteArrayOf(1, 2)),
                )
            }
            override suspend fun seek(positionMs: Long): Boolean = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val vad = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = listOf(segment)
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        val asr = object : SpeechTranscriptionEngine {
            override val id = "asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(segment: AudioPcmSegment, sourceLanguage: String) =
                listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "line"))
        }
        val translator = object : SubtitleTranslationEngine {
            override val id = "translation"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> {
                translationGate.await()
                return cues.map { it.copy(translatedText = "译文") }
            }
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
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = stream
            },
            streamingVadFactory = StreamingVadFactory { vad },
        )
        orchestrator.start(
            mediaUri = "file:///demo",
            transcriptionEngine = asr,
            translationEngine = translator,
            config = AiSubtitleConfig(lookaheadWindowMs = 20_000L, targetLanguage = "zh-CN"),
            initialPositionMs = 0L,
        )
        runCurrent()
        readGate.complete(Unit)
        runCurrent()
        // Audio pipeline keeps committing cues while translation is still blocked on the gate.
        assertEquals(3, orchestrator.snapshotCues().size)
        assertTrue(orchestrator.snapshotCues().all { it.translatedText.isNullOrBlank() })

        translationGate.complete(Unit)
        advanceUntilIdle()
        assertTrue(orchestrator.snapshotCues().all { it.translatedText == "译文" })
        orchestrator.stop()
        workerScope.cancel()
    }

    @Test
    fun streamingPipelineRetriesEmptyAsrResultAndReportsReason() = runTest {
        val logs = mutableListOf<String>()
        var reads = 0
        val stream = object : AudioPcmStream {
            override suspend fun readChunk(maxSamples: Int): AudioExtractResult =
                if (reads++ == 0) {
                    AudioExtractResult.Segment(
                        AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2)),
                    )
                } else {
                    AudioExtractResult.EndOfStream
                }

            override suspend fun seek(positionMs: Long) = true
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val vad = object : StreamingVadSession {
            override suspend fun feed(segment: AudioPcmSegment) = listOf(segment)
            override suspend fun flush() = emptyList<AudioPcmSegment>()
            override suspend fun reset() = Unit
            override fun close() = Unit
        }
        var attempts = 0
        val asr = object : SpeechTranscriptionEngine {
            override val id = "empty-then-ok-asr"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override suspend fun transcribe(
                segment: AudioPcmSegment,
                sourceLanguage: String,
            ): List<LiveSubtitleCue> =
                if (++attempts == 1) {
                    emptyList()
                } else {
                    listOf(LiveSubtitleCue(segment.startMs, segment.endMs, "line"))
                }
        }
        val cache = LiveSubtitleTimelineCache()
        val signal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        val pipeline = StreamingSubtitlePipeline(
            streamFactory = object : LookaheadAudioStreamFactory {
                override suspend fun openStream(mediaUri: String, audioTrackIndex: Int?, startMs: Long) = stream
            },
            streamingVadFactory = StreamingVadFactory { vad },
            cache = cache,
            playheadProvider = { 0L },
            isEpochActive = { true },
            applyPadding = { cues, _ -> cues },
            publishState = {},
            onCuesUpdated = {},
            onLog = logs::add,
        )
        val job = launch {
            pipeline.run(
                StreamingSubtitlePipeline.RunParams(
                    epoch = 1,
                    mediaUri = "file:///demo",
                    audioTrackIndex = null,
                    transcriptionEngine = asr,
                    config = AiSubtitleConfig(lookaheadWindowMs = 10_000L),
                    signal = signal,
                ),
            )
        }
        advanceUntilIdle()

        assertEquals(2, attempts)
        assertEquals(1, cache.snapshotCommittedCues().size)
        assertTrue(
            logs.any {
                it.contains("event=asr_retry") &&
                    it.contains("reason=empty") &&
                    it.contains("attempt=1 max_attempts=2")
            },
        )
        assertTrue(logs.any { it.contains("stage=asr") && it.contains("status=ok") && it.contains("cues=1") })
        assertTrue(logs.none { it.contains("stage=asr") && it.contains("status=error") })
        job.cancel()
        runCurrent()
    }
}
