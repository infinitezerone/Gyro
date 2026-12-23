package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SrtFormatter
import dev.gyro.engine.api.AudioExtractResult
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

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
    private val onLog: (String) -> Unit = {},
    private val onCuesUpdated: (cues: List<LiveSubtitleCue>, coveredIntervals: List<Pair<Long, Long>>) -> Unit = { _, _ -> },
    private val isNativeTrackMountedProvider: () -> Boolean = { false },
    private val streamFactory: LookaheadAudioStreamFactory? = null,
    private val streamingVadFactory: StreamingVadFactory? = null,
) {

    private companion object {
        const val SEEK_BACKWARD_TOLERANCE_MS = 1_000L
        const val SEEK_FORWARD_JUMP_MS = 3_500L
        const val MAX_CONSECUTIVE_SPAN_FAILURES = 3
        const val TAIL_CLIP_GUARD_MS = 250L
        const val MIN_DEFER_ADVANCE_MS = 500L
        const val CUE_TAIL_HOLD_MS = 400L
        const val MIN_CUE_DISPLAY_MS = 1_200L
        const val CUE_GAP_MS = 50L
        const val EXTRACT_RETRY_BACKOFF_MS = 500L
        val TRANSLATION_RETRY_DELAYS_MS = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
        const val LOCAL_BATCH_WAIT_MS = 250L
        const val LOCAL_BATCH_MIN_LEAD_MS = 1_500L
        const val URGENT_TRANSLATION_LEAD_MS = 8_000L
        const val MAX_PAST_BACKFILL_AGE_MS = 10_000L
    }

    private val _state = MutableStateFlow<AiSubtitleSessionState>(AiSubtitleSessionState.Idle)
    val state: StateFlow<AiSubtitleSessionState> = _state.asStateFlow()

    private val cache = LiveSubtitleTimelineCache()
    private val sessionEpoch = AtomicLong(0L)
    private var wakeSignal = Channel<Unit>(Channel.CONFLATED)
    @Volatile
    private var translationSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var activeMediaUri: String? = null

    @Volatile
    private var activeAudioTrackIndex: Int? = null

    @Volatile
    private var activeConfig: AiSubtitleConfig = AiSubtitleConfig()

    @Volatile
    private var activeMediaTitle: String? = null

    @Volatile
    private var activeTranscription: SpeechTranscriptionEngine? = null

    @Volatile
    private var activeTranslation: SubtitleTranslationEngine? = null

    @Volatile
    private var activeProfile: SubtitlePipelineProfile = SubtitlePipelineProfile.DEFAULT

    @Volatile
    private var playheadMs: Long = 0L

    @Volatile
    private var lookaheadJob: Job? = null

    @Volatile
    private var activeContext: LookaheadContext? = null

    fun start(
        mediaUri: String,
        transcriptionEngine: SpeechTranscriptionEngine,
        translationEngine: SubtitleTranslationEngine? = null,
        config: AiSubtitleConfig = AiSubtitleConfig(),
        audioTrackIndex: Int? = null,
        initialPositionMs: Long = 0L,
        mediaTitle: String? = null,
        profile: SubtitlePipelineProfile = SubtitlePipelineProfile.DEFAULT,
    ) {
        endActiveContext("replaced")
        val epoch = sessionEpoch.incrementAndGet()
        cache.clear()
        wakeSignal = Channel(Channel.CONFLATED)

        val effectiveConfig = profile.lookaheadWindowMs?.let { cap ->
            config.copy(lookaheadWindowMs = cap)
        } ?: config
        activeMediaUri = mediaUri
        activeAudioTrackIndex = audioTrackIndex
        activeConfig = effectiveConfig
        activeMediaTitle = SubtitleTextPreprocessor.sanitizeMediaTitle(mediaTitle)
        activeTranscription = transcriptionEngine
        activeTranslation = translationEngine
        activeProfile = profile
        playheadMs = initialPositionMs.coerceAtLeast(0L)

        if (!transcriptionEngine.isAvailable()) {
            val metrics = SubtitlePipelineMetrics(onLog, { playheadMs })
            metrics.event(
                "asr_unavailable",
                "engine" to transcriptionEngine.id,
                "backend" to transcriptionEngine.backendKind.name,
            )
            metrics.sessionEnd("asr_unavailable")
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

        if (isSeekJump) {
            onSeek(normalized)
            return
        }
        playheadMs = normalized

        if (_state.value is AiSubtitleSessionState.Running) {
            publishRunningState(engine)
        }
        wakeSignal.trySend(Unit)
    }

    fun onSeek(positionMs: Long) {
        val normalized = positionMs.coerceAtLeast(0L)
        val engine = activeTranscription ?: return
        if (lookaheadJob?.isActive == true && abs(normalized - playheadMs) <= SEEK_BACKWARD_TOLERANCE_MS) {
            return
        }
        endActiveContext("seek")
        val epoch = sessionEpoch.incrementAndGet()
        wakeSignal = Channel(Channel.CONFLATED)
        playheadMs = normalized
        publishRunningState(engine)
        launchLookaheadWorker(epoch)
    }

    fun exportSrt(bilingual: Boolean = true): String =
        SrtFormatter.format(cache.snapshotCommittedCues(), bilingual = bilingual)

    fun snapshotCues(): List<LiveSubtitleCue> = cache.snapshotCommittedCues()

    fun snapshotCoveredIntervals(): List<Pair<Long, Long>> = cache.snapshotCoveredIntervals()

    fun hydrate(
        cues: List<LiveSubtitleCue>,
        coveredIntervals: List<Pair<Long, Long>>,
    ) {
        if (cues.isEmpty() && coveredIntervals.isEmpty()) return
        cache.hydrate(cues, coveredIntervals)
        translationSignal.trySend(Unit)
        activeTranscription?.let { publishRunningState(it) }
    }

    fun pauseWorker() {
        endActiveContext("paused")
        sessionEpoch.incrementAndGet()
    }

    fun resumeIfPaused() {
        val engine = activeTranscription ?: return
        if (lookaheadJob?.isActive == true || activeMediaUri == null) return
        val epoch = sessionEpoch.incrementAndGet()
        wakeSignal = Channel(Channel.CONFLATED)
        publishRunningState(engine)
        launchLookaheadWorker(epoch)
    }

    fun stop() {
        endActiveContext("stopped")
        sessionEpoch.incrementAndGet()
        activeMediaUri = null
        activeTranscription = null
        activeTranslation = null
        activeMediaTitle = null
        cache.clear()
        _state.value = AiSubtitleSessionState.Idle
    }

    private fun endActiveContext(reason: String) {
        val context = activeContext
        activeContext = null
        context?.requestEnd(reason)
        lookaheadJob?.cancel()
        activeTranslation?.cancel()
        if (reason == "seek" || reason == "replaced" || reason == "stopped") {
            activeTranslation?.resetSession()
        }
        lookaheadJob = null
    }

    private data class LookaheadContext(
        val epoch: Long,
        val mediaUri: String,
        val mediaTitle: String?,
        val transcriptionEngine: SpeechTranscriptionEngine,
        val translationEngine: SubtitleTranslationEngine?,
        val config: AiSubtitleConfig,
        val audioTrackIndex: Int?,
        val signal: Channel<Unit>,
        val metrics: SubtitlePipelineMetrics,
        val profile: SubtitlePipelineProfile = SubtitlePipelineProfile.DEFAULT,
        var consecutiveFailures: Int = 0,
    ) {
        private val endReason = AtomicReference<String?>(null)
        private val failureClass = AtomicReference<String?>(null)

        fun requestEnd(reason: String) {
            endReason.compareAndSet(null, reason)
        }

        fun recordFailure(error: Throwable): Boolean {
            if (!endReason.compareAndSet(null, "worker_error")) return false
            failureClass.set(error.diagnosticName())
            return true
        }

        fun finalReason(scopeActive: Boolean, epochActive: Boolean): String =
            endReason.get() ?: when {
                !scopeActive -> "cancelled"
                !epochActive -> "superseded"
                else -> "completed"
            }

        fun errorClass(): String? = failureClass.get()
    }

    private fun launchLookaheadWorker(epoch: Long) {
        val mediaUri = activeMediaUri ?: return
        val transcriptionEngine = activeTranscription ?: return
        val context = LookaheadContext(
            epoch = epoch,
            mediaUri = mediaUri,
            mediaTitle = activeMediaTitle,
            transcriptionEngine = transcriptionEngine,
            translationEngine = activeTranslation,
            config = activeConfig,
            audioTrackIndex = activeAudioTrackIndex,
            signal = wakeSignal,
            metrics = SubtitlePipelineMetrics(onLog, { playheadMs }),
            profile = activeProfile,
        )

        val signals = Channel<Unit>(Channel.CONFLATED)
        translationSignal = signals
        signals.trySend(Unit)
        activeContext = context
        lookaheadJob = scope.launch(workerDispatcher) {
            try {
                coroutineScope {
                    launch { runTranslationWorker(context, signals) }
                    val handledByStream = streamFactory?.let { factory ->
                        runStreamingPipeline(factory, context)
                    } ?: false
                    if (!handledByStream) {
                        while (isActive && sessionEpoch.get() == epoch) {
                            if (!processNextGap(context)) {
                                context.signal.receive()
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val ownsFailure = context.recordFailure(t)
                if (ownsFailure) {
                    context.metrics.event(
                        "worker_error",
                        "error" to (context.errorClass() ?: "Throwable"),
                    )
                }
                if (ownsFailure && sessionEpoch.get() == epoch) {
                    _state.value = AiSubtitleSessionState.Error(
                        reason = t.message ?: context.errorClass() ?: "Unknown error",
                        recoverable = true,
                    )
                }
            } finally {
                context.metrics.sessionEnd(
                    reason = context.finalReason(
                        scopeActive = scope.isActive,
                        epochActive = sessionEpoch.get() == epoch,
                    ),
                    errorClass = context.errorClass(),
                )
                signals.close()
                if (activeContext === context) activeContext = null
            }
        }
    }

    // Recover untranslated cached cues as well as newly recognized ones. Translation runs
    // independently of audio analysis and may finish after the playhead has moved.
    private suspend fun runTranslationWorker(context: LookaheadContext, signals: Channel<Unit>) = coroutineScope {
        val target = context.config.targetLanguage?.takeIf { it.isNotBlank() } ?: return@coroutineScope
        val translator = context.translationEngine
        if (translator == null || !translator.isAvailable()) {
            context.metrics.event("translation_unavailable", "fallback" to "source_only")
            return@coroutineScope
        }
        val failures = mutableMapOf<Pair<Long, String>, Int>()
        val waiting = mutableSetOf<Pair<Long, String>>()
        val retryReady = Channel<Pair<Long, String>>(Channel.UNLIMITED)
        var firstRequest = true
        var batchesSincePast = 0
        while (sessionEpoch.get() == context.epoch) {
            drainRetryReady(retryReady, waiting)
            var eligible = eligibleTranslations(waiting)
            if (eligible.isEmpty()) {
                if (awaitTranslationWork(signals, retryReady, waiting)) return@coroutineScope
                continue
            }
            eligible = prepareTranslationBatch(eligible, waiting, signals, context, translator, firstRequest)
            if (eligible.isEmpty()) continue
            val (pending, usePast) = selectBatchForContext(context, translator, eligible, firstRequest, batchesSincePast)
            if (pending.isEmpty()) {
                if (awaitTranslationWork(signals, retryReady, waiting)) return@coroutineScope
                continue
            }
            batchesSincePast = if (usePast) 0 else batchesSincePast + 1
            firstRequest = false
            translateAndCommitBatch(context, translator, pending, target, failures, waiting, retryReady, this)
        }
    }

    private fun drainRetryReady(retryReady: Channel<Pair<Long, String>>, waiting: MutableSet<Pair<Long, String>>) {
        while (true) {
            val ready = retryReady.tryReceive().getOrNull() ?: break
            waiting.remove(ready)
        }
    }

    private suspend fun awaitTranslationWork(
        signals: Channel<Unit>,
        retryReady: Channel<Pair<Long, String>>,
        waiting: MutableSet<Pair<Long, String>>,
    ): Boolean = select {
        signals.onReceiveCatching { it.isClosed }
        retryReady.onReceive { ready ->
            waiting.remove(ready)
            false
        }
    }

    private fun selectBatchForContext(
        context: LookaheadContext,
        translator: SubtitleTranslationEngine,
        eligible: List<LiveSubtitleCue>,
        firstRequest: Boolean,
        batchesSincePast: Int,
    ): Pair<List<LiveSubtitleCue>, Boolean> {
        val profile = context.profile
        val isLocalTranslator = translator.backendKind == dev.gyro.core.model.AiSubtitleBackendKind.ON_DEVICE_LOCAL
        val batchSize = if (firstRequest) {
            profile.translationFirstBatchSize ?: if (isLocalTranslator) 1 else profile.translationBatchSize
        } else {
            profile.translationBatchSize
        }
        val spanMs = profile.translationBatchSpanMs ?: context.config.chunkDurationMs
        return selectTranslationBatch(
            eligible,
            playheadMs,
            batchesSincePast,
            spanMs,
            batchSize,
            profile.urgentTranslationLeadMs,
        )
    }

    private suspend fun translateAndCommitBatch(
        context: LookaheadContext,
        translator: SubtitleTranslationEngine,
        pending: List<LiveSubtitleCue>,
        target: String,
        failures: MutableMap<Pair<Long, String>, Int>,
        waiting: MutableSet<Pair<Long, String>>,
        retryReady: Channel<Pair<Long, String>>,
        scope: CoroutineScope,
    ) {
        val profile = context.profile
        val contextLines = profile.translationContextLines ?: context.config.contextWindowLines
        val history = cache.recentCommittedBefore(pending.first().startMs, contextLines)
        val titleForTranslation = if (profile.includeMediaTitleInTranslation) context.mediaTitle else null
        val translationStarted = context.metrics.now()
        var translationErrorClass: String? = null
        val translated = try {
            SubtitleTextPreprocessor.translateCues(translator, pending, history, target, titleForTranslation)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            translationErrorClass = t.diagnosticName()
            emptyList()
        }
        if (sessionEpoch.get() != context.epoch) return
        val successful = translated.filter { !it.translatedText.isNullOrBlank() }
        context.metrics.translation(
            pending.first().startMs, translationStarted, pending.size, successful.size,
            if (translationErrorClass != null) "error" else if (successful.isEmpty()) "empty" else "ok",
            errorClass = translationErrorClass,
        )
        if (cache.applyTranslations(successful) > 0) {
            publishRunningState(context.transcriptionEngine)
            onCuesUpdated(cache.snapshotCommittedCues(), cache.snapshotCoveredIntervals())
        }
        scheduleTranslationRetries(pending, successful, failures, waiting, retryReady, scope)
    }

    private fun eligibleTranslations(waiting: Set<Pair<Long, String>>): List<LiveSubtitleCue> =
        cache.pendingTranslations().filter { (it.startMs to it.originalText) !in waiting }

    private suspend fun prepareTranslationBatch(
        eligible: List<LiveSubtitleCue>,
        waiting: Set<Pair<Long, String>>,
        signals: Channel<Unit>,
        context: LookaheadContext,
        translator: SubtitleTranslationEngine,
        firstRequest: Boolean,
    ): List<LiveSubtitleCue> {
        if (firstRequest || translator.backendKind != dev.gyro.core.model.AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
            return eligible
        }
        return awaitLocalBatch(eligible, waiting, signals, context.config.chunkDurationMs)
    }

    private suspend fun awaitLocalBatch(
        initial: List<LiveSubtitleCue>,
        waiting: Set<Pair<Long, String>>,
        signals: Channel<Unit>,
        durationMs: Long,
    ): List<LiveSubtitleCue> {
        val first = initial.minByOrNull { it.startMs } ?: return initial
        if (initial.size >= 3 || first.startMs - playheadMs < LOCAL_BATCH_MIN_LEAD_MS) return initial
        var available = initial
        withTimeoutOrNull(LOCAL_BATCH_WAIT_MS) {
            while (available.size < 3) {
                if (signals.receiveCatching().isClosed) break
                available = eligibleTranslations(waiting)
                val earliest = available.minOfOrNull { it.startMs } ?: break
                if (earliest - playheadMs < LOCAL_BATCH_MIN_LEAD_MS) break
                if (available.count { it.startMs - earliest < durationMs.coerceAtLeast(1L) } >= 3) break
            }
        }
        return available
    }

    private fun selectTranslationBatch(
        eligible: List<LiveSubtitleCue>,
        playhead: Long,
        batchesSincePast: Int,
        durationMs: Long,
        batchSize: Int,
        urgentLeadMs: Long = URGENT_TRANSLATION_LEAD_MS,
    ): Pair<List<LiveSubtitleCue>, Boolean> {
        val (upcoming, past) = eligible.partition { it.endMs > playhead }
        val recentPast = past.filter { it.endMs >= playhead - MAX_PAST_BACKFILL_AGE_MS }
        if (upcoming.isEmpty() && recentPast.isEmpty()) {
            return emptyList<LiveSubtitleCue>() to false
        }
        val hasUrgentUpcoming = upcoming.any { it.startMs <= playhead + urgentLeadMs }
        val usePast = recentPast.isNotEmpty() && (upcoming.isEmpty() || (!hasUrgentUpcoming && batchesSincePast >= 3))
        val ordered = (if (usePast) recentPast else upcoming).sortedBy { it.startMs }
        val first = ordered.first()
        return ordered.takeWhile { it.startMs - first.startMs < durationMs.coerceAtLeast(1L) }
            .take(batchSize) to usePast
    }

    private fun scheduleTranslationRetries(
        pending: List<LiveSubtitleCue>,
        successful: List<LiveSubtitleCue>,
        failures: MutableMap<Pair<Long, String>, Int>,
        waiting: MutableSet<Pair<Long, String>>,
        retryReady: Channel<Pair<Long, String>>,
        scope: CoroutineScope,
    ) {
        val successKeys = successful.map { it.startMs to it.originalText }.toSet()
        for (cue in pending) {
            val key = cue.startMs to cue.originalText
            if (key in successKeys) {
                failures.remove(key)
            } else if (waiting.add(key)) {
                val count = ((failures[key] ?: 0) + 1).coerceAtMost(TRANSLATION_RETRY_DELAYS_MS.size)
                failures[key] = count
                scope.launch {
                    delay(TRANSLATION_RETRY_DELAYS_MS[count - 1])
                    retryReady.send(key)
                }
            }
        }
    }

    private suspend fun runStreamingPipeline(
        factory: LookaheadAudioStreamFactory,
        context: LookaheadContext,
    ): Boolean {
        val pipeline = StreamingSubtitlePipeline(
            streamFactory = factory,
            streamingVadFactory = streamingVadFactory,
            cache = cache,
            playheadProvider = { playheadMs },
            isEpochActive = { ep -> sessionEpoch.get() == ep },
            applyPadding = { cues, hardLimit -> applyReadingTimePadding(cues, hardLimit) },
            publishState = { engine -> publishRunningState(engine) },
            onCuesUpdated = {
                translationSignal.trySend(Unit)
                onCuesUpdated(cache.snapshotCommittedCues(), cache.snapshotCoveredIntervals())
            },
            onLog = onLog,
            metrics = context.metrics,
        )
        return pipeline.run(
            StreamingSubtitlePipeline.RunParams(
                epoch = context.epoch,
                mediaUri = context.mediaUri,
                mediaTitle = context.mediaTitle,
                audioTrackIndex = context.audioTrackIndex,
                transcriptionEngine = context.transcriptionEngine,
                translationEngine = null,
                config = context.config,
                signal = context.signal,
                profile = context.profile,
            ),
        )
    }

    private sealed interface GapReadOutcome {
        data object IdleOrEof : GapReadOutcome
        data object RetryLater : GapReadOutcome
        data class Ready(val segment: AudioPcmSegment) : GapReadOutcome
    }

    private suspend fun processNextGap(context: LookaheadContext): Boolean {
        val currentPlayhead = playheadMs
        val horizonMs = currentPlayhead + context.config.lookaheadWindowMs
        val gapStartMs = cache.nextUncoveredPositionMs(currentPlayhead, horizonMs) ?: return false
        val chunkLimit = context.config.chunkDurationMs.coerceAtLeast(1L)

        val readStarted = context.metrics.now()
        val rawSegment = when (val outcome = readNextAudioSegment(gapStartMs, chunkLimit, context)) {
            GapReadOutcome.IdleOrEof -> return false
            GapReadOutcome.RetryLater -> return true
            is GapReadOutcome.Ready -> outcome.segment
        }
        val readNanos = context.metrics.now() - readStarted
        val vadStarted = context.metrics.now()
        val speechSpans = vad.detectSpeechSpans(rawSegment)
        context.metrics.vad(rawSegment.startMs, rawSegment.endMs, context.metrics.now() - vadStarted, speechSpans.size, readNanos)
        if (sessionEpoch.get() != context.epoch) return true
        if (speechSpans.isEmpty()) context.consecutiveFailures = 0
        onLog("extract ok ${rawSegment.startMs}..${rawSegment.endMs}ms bytes=${rawSegment.pcm16.size} vadSpans=${speechSpans.size}")

        val (spansToProcess, coveredEndMs) = splitTailClippedSpans(rawSegment, speechSpans, chunkLimit)
        val (windowCues, chunkHadFailure) = transcribeWindowSpans(spansToProcess, context)

        if (windowCues.isNotEmpty() && sessionEpoch.get() == context.epoch) {
            publishWindowCues(windowCues, coveredEndMs, context)
        }
        if (sessionEpoch.get() == context.epoch && !chunkHadFailure) {
            cache.markCovered(rawSegment.startMs, coveredEndMs)
            publishRunningState(context.transcriptionEngine)
            onCuesUpdated(cache.snapshotCommittedCues(), cache.snapshotCoveredIntervals())
        } else if (windowCues.isNotEmpty() && sessionEpoch.get() == context.epoch) {
            publishRunningState(context.transcriptionEngine)
        }
        return !chunkHadFailure
    }

    private suspend fun readNextAudioSegment(
        gapStartMs: Long,
        chunkLimit: Long,
        context: LookaheadContext,
    ): GapReadOutcome {
        onLog("extract start from=${gapStartMs}ms limit=${chunkLimit}ms track=${context.audioTrackIndex}")
        val extractResult = audioFeeder.readSegmentResult(
            mediaUri = context.mediaUri,
            audioTrackIndex = context.audioTrackIndex,
            fromMs = gapStartMs,
            maxDurationMs = chunkLimit,
        )
        if (sessionEpoch.get() != context.epoch) return GapReadOutcome.RetryLater
        val rawSegment = when (extractResult) {
            is AudioExtractResult.EndOfStream -> {
                onLog("extract eof from=${gapStartMs}ms")
                return GapReadOutcome.IdleOrEof
            }
            is AudioExtractResult.Failure -> {
                context.consecutiveFailures++
                context.metrics.event(
                    "extract_failed",
                    "failures" to context.consecutiveFailures.toString(),
                    "limit" to MAX_CONSECUTIVE_SPAN_FAILURES.toString(),
                )
                if (context.consecutiveFailures >= MAX_CONSECUTIVE_SPAN_FAILURES) {
                    throw IllegalStateException(extractResult.reason)
                }
                delay(EXTRACT_RETRY_BACKOFF_MS)
                return GapReadOutcome.RetryLater
            }
            is AudioExtractResult.Segment -> extractResult.segment
        }
        if (rawSegment.endMs <= rawSegment.startMs) {
            onLog("extract empty/eof from=${gapStartMs}ms")
            return GapReadOutcome.IdleOrEof
        }
        return GapReadOutcome.Ready(rawSegment)
    }

    private fun splitTailClippedSpans(
        rawSegment: AudioPcmSegment,
        speechSpans: List<AudioPcmSegment>,
        chunkLimit: Long,
    ): Pair<List<AudioPcmSegment>, Long> {
        val hitChunkLimit = (rawSegment.endMs - rawSegment.startMs) >= (chunkLimit - TAIL_CLIP_GUARD_MS)
        val lastSpan = speechSpans.lastOrNull()
        val deferTail = hitChunkLimit &&
            lastSpan != null &&
            (rawSegment.endMs - lastSpan.endMs) <= TAIL_CLIP_GUARD_MS &&
            lastSpan.startMs > (rawSegment.startMs + MIN_DEFER_ADVANCE_MS)
        val spansToProcess = if (deferTail) speechSpans.dropLast(1) else speechSpans
        val coveredEndMs = lastSpan?.startMs?.takeIf { deferTail } ?: rawSegment.endMs
        return spansToProcess to coveredEndMs
    }

    private suspend fun publishWindowCues(
        windowCues: List<LiveSubtitleCue>,
        coveredEndMs: Long,
        context: LookaheadContext,
    ) {
        val preparedCues = SubtitleTextPreprocessor.prepareForTranslation(windowCues)
        val paddedCues = applyReadingTimePadding(preparedCues, hardLimitMs = coveredEndMs)
        cache.upsertCues(paddedCues)
        context.metrics.published(paddedCues)
        publishRunningState(context.transcriptionEngine)
        onCuesUpdated(cache.snapshotCommittedCues(), cache.snapshotCoveredIntervals())

        translationSignal.trySend(Unit)
    }

    private suspend fun transcribeWindowSpans(
        spans: List<AudioPcmSegment>,
        context: LookaheadContext,
    ): Pair<List<LiveSubtitleCue>, Boolean> {
        var chunkHadFailure = false
        val windowCues = mutableListOf<LiveSubtitleCue>()
        for (span in spans) {
            val started = context.metrics.now()
            try {
                if (sessionEpoch.get() != context.epoch) return windowCues to chunkHadFailure
                val prepared = SubtitleAudioPreprocessor.prepareForAsr(span)
                val recognized = context.transcriptionEngine.transcribe(prepared, context.config.sourceLanguage)
                if (sessionEpoch.get() != context.epoch) return windowCues to chunkHadFailure
                context.metrics.asr(span.startMs, span.endMs, started, recognized.size, if (recognized.isEmpty()) "empty" else "ok")
                windowCues += recognized
                context.consecutiveFailures = 0
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (sessionEpoch.get() != context.epoch) return windowCues to chunkHadFailure
                val errorClass = t.diagnosticName()
                context.metrics.asr(
                    span.startMs,
                    span.endMs,
                    started,
                    0,
                    "error",
                    errorClass = errorClass,
                )
                chunkHadFailure = true
                context.consecutiveFailures++
                context.metrics.event(
                    "asr_failed",
                    "failures" to context.consecutiveFailures.toString(),
                    "limit" to MAX_CONSECUTIVE_SPAN_FAILURES.toString(),
                    "error" to errorClass,
                )
                if (context.consecutiveFailures >= MAX_CONSECUTIVE_SPAN_FAILURES) {
                    throw t
                }
            }
        }
        return windowCues to chunkHadFailure
    }

    private fun applyReadingTimePadding(
        cues: List<LiveSubtitleCue>,
        hardLimitMs: Long,
    ): List<LiveSubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        val sorted = cues.sortedBy { it.startMs }
        return sorted.mapIndexed { index, cue ->
            val desiredEnd = maxOf(cue.endMs + CUE_TAIL_HOLD_MS, cue.startMs + MIN_CUE_DISPLAY_MS)
            val nextStart = sorted.getOrNull(index + 1)?.startMs
            val upperBound = when {
                nextStart != null -> (nextStart - CUE_GAP_MS).coerceAtLeast(cue.endMs)
                hardLimitMs >= cue.endMs -> hardLimitMs
                else -> desiredEnd
            }
            val finalEnd = desiredEnd.coerceAtMost(upperBound).coerceAtLeast(cue.endMs)
            cue.copy(endMs = finalEnd)
        }
    }

    private fun publishRunningState(engine: SpeechTranscriptionEngine) {
        val pos = playheadMs
        val activeCue = cache.activeCueAt(pos)
        _state.value = AiSubtitleSessionState.Running(
            activeCue = activeCue,
            bufferedUntilMs = cache.bufferedUntil(pos),
            processedCuesCount = cache.committedCount(),
            backendKind = engine.backendKind,
            isNativeTrackMounted = isNativeTrackMountedProvider(),
            recentCue = if (activeCue == null) cache.recentCueWithin(pos) else null,
        )
    }
}
