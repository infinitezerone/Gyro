package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SrtFormatter
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 后端无关的 AI 实时翻译字幕核心编排器：
 * - 维护单调递增的 [sessionEpoch]：切集或大幅 Seek 时立即作废在途流水线结果；
 * - 联动 [LiveSubtitleTimelineCache] 实现超前 10–15 秒预分析、回看零重复识别；
 * - 按 `LookaheadAudioFeeder -> SpeechActivityDetector -> SpeechTranscriptionEngine -> SubtitleTranslationEngine`
 *   四级流水线驱动，全程脱离具体云端/端侧实现。
 */
class LiveSubtitleOrchestrator(
    private val audioFeeder: LookaheadAudioFeeder,
    private val vad: SpeechActivityDetector = PassThroughVad,
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher,
) {

    private companion object {
        const val SEEK_BACKWARD_TOLERANCE_MS = 1_000L
        const val SEEK_FORWARD_JUMP_MS = 3_500L
        const val MAX_CONSECUTIVE_SPAN_FAILURES = 3
    }

    private val _state = MutableStateFlow<AiSubtitleSessionState>(AiSubtitleSessionState.Idle)
    val state: StateFlow<AiSubtitleSessionState> = _state.asStateFlow()

    private val cache = LiveSubtitleTimelineCache()
    private val sessionEpoch = AtomicLong(0L)
    private var wakeSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var activeMediaUri: String? = null

    @Volatile
    private var activeAudioTrackIndex: Int? = null

    @Volatile
    private var activeConfig: AiSubtitleConfig = AiSubtitleConfig()

    @Volatile
    private var activeTranscription: SpeechTranscriptionEngine? = null

    @Volatile
    private var activeTranslation: SubtitleTranslationEngine? = null

    @Volatile
    private var playheadMs: Long = 0L

    @Volatile
    private var lookaheadJob: Job? = null

    fun start(
        mediaUri: String,
        transcriptionEngine: SpeechTranscriptionEngine,
        translationEngine: SubtitleTranslationEngine? = null,
        config: AiSubtitleConfig = AiSubtitleConfig(),
        audioTrackIndex: Int? = null,
        initialPositionMs: Long = 0L,
    ) {
        val epoch = sessionEpoch.incrementAndGet()
        lookaheadJob?.cancel()
        cache.clear()
        wakeSignal = Channel(Channel.CONFLATED)

        activeMediaUri = mediaUri
        activeAudioTrackIndex = audioTrackIndex
        activeConfig = config
        activeTranscription = transcriptionEngine
        activeTranslation = translationEngine
        playheadMs = initialPositionMs.coerceAtLeast(0L)

        if (!transcriptionEngine.isAvailable()) {
            _state.value = AiSubtitleSessionState.Error(
                reason = "Transcription engine '${transcriptionEngine.id}' is unavailable",
                recoverable = true,
            )
            return
        }

        publishRunningState(transcriptionEngine)
        launchLookaheadWorker(epoch)
    }

    fun onPlaybackPositionChanged(positionMs: Long) {
        val normalized = positionMs.coerceAtLeast(0L)
        val engine = activeTranscription ?: return
        val previous = playheadMs
        val isSeekJump = normalized < previous - SEEK_BACKWARD_TOLERANCE_MS ||
            normalized > previous + SEEK_FORWARD_JUMP_MS

        playheadMs = normalized
        if (isSeekJump) {
            onSeek(normalized)
            return
        }

        if (_state.value is AiSubtitleSessionState.Running) {
            publishRunningState(engine)
        }
        wakeSignal.trySend(Unit)
    }

    fun onSeek(positionMs: Long) {
        val normalized = positionMs.coerceAtLeast(0L)
        val engine = activeTranscription ?: return
        val epoch = sessionEpoch.incrementAndGet()
        lookaheadJob?.cancel()
        wakeSignal = Channel(Channel.CONFLATED)
        playheadMs = normalized
        publishRunningState(engine)
        launchLookaheadWorker(epoch)
    }

    fun exportSrt(bilingual: Boolean = true): String =
        SrtFormatter.format(cache.snapshotCommittedCues(), bilingual = bilingual)

    fun snapshotCues(): List<LiveSubtitleCue> = cache.snapshotCommittedCues()

    fun stop() {
        sessionEpoch.incrementAndGet()
        lookaheadJob?.cancel()
        lookaheadJob = null
        activeMediaUri = null
        activeTranscription = null
        activeTranslation = null
        cache.clear()
        _state.value = AiSubtitleSessionState.Idle
    }

    private data class LookaheadContext(
        val epoch: Long,
        val mediaUri: String,
        val transcriptionEngine: SpeechTranscriptionEngine,
        val translationEngine: SubtitleTranslationEngine?,
        val config: AiSubtitleConfig,
        val audioTrackIndex: Int?,
        val signal: Channel<Unit>,
    )

    private fun launchLookaheadWorker(epoch: Long) {
        val mediaUri = activeMediaUri ?: return
        val transcriptionEngine = activeTranscription ?: return
        val context = LookaheadContext(
            epoch = epoch,
            mediaUri = mediaUri,
            transcriptionEngine = transcriptionEngine,
            translationEngine = activeTranslation,
            config = activeConfig,
            audioTrackIndex = activeAudioTrackIndex,
            signal = wakeSignal,
        )

        lookaheadJob = scope.launch(workerDispatcher) {
            try {
                while (isActive && sessionEpoch.get() == epoch) {
                    if (!processNextGap(context)) {
                        context.signal.receive()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (sessionEpoch.get() == epoch) {
                    _state.value = AiSubtitleSessionState.Error(
                        reason = t.message ?: t::class.simpleName ?: "Unknown error",
                        recoverable = true,
                    )
                }
            }
        }
    }

    private suspend fun processNextGap(context: LookaheadContext): Boolean {
        val currentPlayhead = playheadMs
        val horizonMs = currentPlayhead + context.config.lookaheadWindowMs
        val gapStartMs = cache.nextUncoveredPositionMs(currentPlayhead, horizonMs) ?: return false

        val chunkLimit = minOf(context.config.chunkDurationMs, (horizonMs - gapStartMs).coerceAtLeast(1L))
        val rawSegment = audioFeeder.readSegment(
            mediaUri = context.mediaUri,
            audioTrackIndex = context.audioTrackIndex,
            fromMs = gapStartMs,
            maxDurationMs = chunkLimit,
        )
        if (sessionEpoch.get() != context.epoch) return true
        if (rawSegment == null || rawSegment.endMs <= rawSegment.startMs) return false

        val speechSpans = vad.detectSpeechSpans(rawSegment)
        if (sessionEpoch.get() != context.epoch) return true

        var consecutiveFailures = 0
        for (span in speechSpans) {
            try {
                if (!processSpeechSpan(span, context)) return true
                consecutiveFailures = 0
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (sessionEpoch.get() != context.epoch) return true
                consecutiveFailures++
                if (consecutiveFailures >= MAX_CONSECUTIVE_SPAN_FAILURES) {
                    throw t
                }
            }
        }

        if (sessionEpoch.get() == context.epoch) {
            cache.markCovered(rawSegment.startMs, rawSegment.endMs)
            publishRunningState(context.transcriptionEngine)
        }
        return true
    }

    private suspend fun processSpeechSpan(
        span: AudioPcmSegment,
        context: LookaheadContext,
    ): Boolean {
        if (sessionEpoch.get() != context.epoch) return false
        val recognized = context.transcriptionEngine.transcribe(span, context.config.sourceLanguage)
        if (sessionEpoch.get() != context.epoch) return false
        if (recognized.isEmpty()) return true

        val finalized = translateIfAvailable(recognized, span.startMs, context)
        if (sessionEpoch.get() != context.epoch) return false
        cache.upsertCues(finalized)
        publishRunningState(context.transcriptionEngine)
        return true
    }

    private suspend fun translateIfAvailable(
        cues: List<LiveSubtitleCue>,
        spanStartMs: Long,
        context: LookaheadContext,
    ): List<LiveSubtitleCue> {
        val targetLang = context.config.targetLanguage?.takeIf { it.isNotBlank() }
        val translator = context.translationEngine
        if (translator == null || targetLang == null || !translator.isAvailable()) {
            return cues
        }
        val contextHistory = cache.recentCommittedBefore(
            positionMs = spanStartMs,
            limit = context.config.contextWindowLines,
        )
        return try {
            translator.translate(cues, contextHistory, targetLang)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            cues
        }
    }

    private fun publishRunningState(engine: SpeechTranscriptionEngine) {
        val pos = playheadMs
        _state.value = AiSubtitleSessionState.Running(
            activeCue = cache.activeCueAt(pos),
            bufferedUntilMs = cache.bufferedUntil(pos),
            processedCuesCount = cache.committedCount(),
            backendKind = engine.backendKind,
        )
    }
}
