package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleConfig
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.StreamingVadSession
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 持久单连接流式字幕流水线（生产者-消费者异步解耦）：
 * - 生产者持有单个 [AudioPcmStream] + 连续状态机 [StreamingVadSession]，按水位线背压持续吐出完整句子；
 * - 消费者并发从有界队列消费句子执行 ASR、两阶段原文上屏与小批量上下文翻译。
 */
internal class StreamingSubtitlePipeline(
    private val streamFactory: LookaheadAudioStreamFactory,
    private val streamingVadFactory: StreamingVadFactory?,
    private val cache: LiveSubtitleTimelineCache,
    private val playheadProvider: () -> Long,
    private val isEpochActive: (Long) -> Boolean,
    private val applyPadding: (List<LiveSubtitleCue>, Long) -> List<LiveSubtitleCue>,
    private val publishState: (SpeechTranscriptionEngine) -> Unit,
    private val onCuesUpdated: () -> Unit,
    private val onLog: (String) -> Unit,
    private val metrics: SubtitlePipelineMetrics = SubtitlePipelineMetrics(onLog, playheadProvider),
) {

    data class RunParams(
        val epoch: Long,
        val mediaUri: String,
        val audioTrackIndex: Int?,
        val transcriptionEngine: SpeechTranscriptionEngine,
        val translationEngine: SubtitleTranslationEngine?,
        val config: AiSubtitleConfig,
        val signal: Channel<Unit>,
        val mediaTitle: String? = null,
        val profile: SubtitlePipelineProfile = SubtitlePipelineProfile.DEFAULT,
    )

    private sealed interface PipelineItem {
        data class Speech(
            val span: AudioPcmSegment,
            val coveredFromMs: Long,
            val coveredToMs: Long,
        ) : PipelineItem

        data class Silence(
            val startMs: Long,
            val endMs: Long,
        ) : PipelineItem
    }

    suspend fun run(params: RunParams): Boolean {
        val initialStart = cache.nextUncoveredPositionMs(
            fromMs = playheadProvider(),
            horizonMs = playheadProvider() + params.config.lookaheadWindowMs,
        ) ?: playheadProvider()

        val stream = streamFactory.openStream(
            mediaUri = params.mediaUri,
            audioTrackIndex = params.audioTrackIndex,
            startMs = initialStart,
        ) ?: run {
            metrics.streamOpenFailed()
            return false
        }

        val vadFactory = streamingVadFactory
        val vadName = vadFactory?.id ?: "streaming"
        val primaryVad = vadFactory?.openSession()
        val vadSession: StreamingVadSession
        val selectedVad: String
        if (primaryVad != null) {
            vadSession = RecoveringStreamingVad(
                primary = primaryVad,
                onFallback = { error ->
                    metrics.vadFallback(
                        from = vadName,
                        errorClass = error.diagnosticName(),
                    )
                },
            )
            selectedVad = vadName
            metrics.vadSelected(vadName, path = "stream")
        } else {
            vadSession = BufferedEnergyStreamingVad()
            selectedVad = "energy"
            if (vadFactory == null) {
                metrics.vadSelected("energy", path = "stream")
            } else {
                metrics.vadFallback(
                    from = vadName,
                    reason = "session_unavailable",
                )
            }
        }
        val queue = Channel<PipelineItem>(capacity = WORK_QUEUE_CAPACITY)
        metrics.streamOpened(initialStart, selectedVad, stream.sourceId)

        try {
            coroutineScope {
                val producer = launch {
                    runProducer(params, stream, vadSession, queue, initialStart)
                }
                val translations = Channel<List<LiveSubtitleCue>>(Channel.UNLIMITED)
                val translator = launch {
                    for (cues in translations) {
                        if (!coroutineContextIsActive(params.epoch)) break
                        translateBatch(cues, params)
                    }
                }
                val consumer = launch {
                    try {
                        runConsumer(params, queue, translations)
                    } finally {
                        translations.close()
                    }
                }
                producer.join()
                consumer.join()
                translator.join()
            }
        } finally {
            queue.close()
            runCatching { vadSession.close() }
            runCatching { stream.cancel() }
            runCatching { stream.close() }
        }
        return true
    }

    private suspend fun runProducer(
        params: RunParams,
        stream: AudioPcmStream,
        vadSession: StreamingVadSession,
        queue: Channel<PipelineItem>,
        initialStartMs: Long,
    ) {
        var cursorMs = initialStartMs
        var coverageStartMs = initialStartMs
        var consecutiveReadFailures = 0
        try {
            while (coroutineContextIsActive(params.epoch)) {
                val previousCursor = cursorMs
                cursorMs = waitIfAheadOrSkipCovered(params, stream, vadSession, queue, cursorMs)
                if (cursorMs != previousCursor) {
                    if (previousCursor > coverageStartMs) {
                        queue.send(PipelineItem.Silence(coverageStartMs, previousCursor))
                    }
                    coverageStartMs = cursorMs
                }
                val readStarted = metrics.now()
                when (val chunkResult = stream.readChunk(AudioPcmStream.DEFAULT_CHUNK_SAMPLES)) {
                    is AudioExtractResult.Segment -> {
                        consecutiveReadFailures = 0
                        val readNanos = metrics.now() - readStarted
                        cursorMs = emitVadSpans(chunkResult.segment, vadSession, queue, readNanos)
                        // Streaming VAD can retain speech across several chunks. Only mark
                        // the settled prefix after all emitted speech has been queued.
                        val settledEnd = cursorMs - VAD_SETTLE_MS
                        if (settledEnd > coverageStartMs) {
                            queue.send(PipelineItem.Silence(coverageStartMs, settledEnd))
                            coverageStartMs = settledEnd
                        }
                    }
                    is AudioExtractResult.EndOfStream -> {
                        flushFinalVadSpans(vadSession, queue, cursorMs)
                        if (cursorMs > coverageStartMs) {
                            queue.send(PipelineItem.Silence(coverageStartMs, cursorMs))
                            coverageStartMs = cursorMs
                        }
                        if (!coroutineContextIsActive(params.epoch)) break
                        params.signal.receive()
                    }
                    is AudioExtractResult.Failure -> {
                        consecutiveReadFailures++
                        metrics.streamReadFailed(consecutiveReadFailures, MAX_FAILURES)
                        if (consecutiveReadFailures >= MAX_FAILURES) {
                            throw IllegalStateException(chunkResult.reason)
                        }
                        delay(READ_RETRY_BACKOFF_MS)
                    }
                }
            }
        } finally {
            queue.close()
        }
    }

    private suspend fun waitIfAheadOrSkipCovered(
        params: RunParams,
        stream: AudioPcmStream,
        vadSession: StreamingVadSession,
        queue: Channel<PipelineItem>,
        currentCursorMs: Long,
    ): Long {
        var cursor = currentCursorMs
        while (coroutineContextIsActive(params.epoch)) {
            val playhead = playheadProvider()
            val horizon = playhead + params.config.lookaheadWindowMs
            // A slow recognizer may be behind the playhead. Never skip that
            // unprocessed audio just because playback has advanced.
            val nextGap = cache.nextUncoveredPositionMs(cursor, horizon)
            if (nextGap == null || cursor >= horizon) {
                params.signal.receive()
                continue
            }
            if (nextGap > cursor + SEEK_SKIP_THRESHOLD_MS) {
                onLog("stream skip covered ${cursor}ms -> ${nextGap}ms")
                // Flush buffered speech before a seek resets the VAD session.
                flushFinalVadSpans(vadSession, queue, cursor)
                if (stream.seek(nextGap)) {
                    vadSession.reset()
                    cursor = nextGap
                }
            }
            break
        }
        return cursor
    }

    private suspend fun emitVadSpans(
        segment: AudioPcmSegment,
        vadSession: StreamingVadSession,
        queue: Channel<PipelineItem>,
        readNanos: Long,
    ): Long {
        val started = metrics.now()
        val spans = vadSession.feed(segment)
        metrics.vad(segment.startMs, segment.endMs, metrics.now() - started, spans.size, readNanos)
        for (span in spans) {
            queue.send(
                PipelineItem.Speech(
                    span = span,
                    coveredFromMs = span.startMs,
                    coveredToMs = span.endMs,
                ),
            )
        }
        return segment.endMs
    }

    private suspend fun flushFinalVadSpans(
        vadSession: StreamingVadSession,
        queue: Channel<PipelineItem>,
        cursorMs: Long,
    ) {
        val started = metrics.now()
        val tail = vadSession.flush()
        metrics.vadFlush(cursorMs, started, tail.size)
        for (span in tail) {
            queue.send(
                PipelineItem.Speech(
                    span = span,
                    coveredFromMs = span.startMs,
                    coveredToMs = maxOf(span.endMs, cursorMs),
                ),
            )
        }
    }

    private suspend fun runConsumer(
        params: RunParams,
        queue: Channel<PipelineItem>,
        translations: Channel<List<LiveSubtitleCue>>,
    ) {
        var consecutiveAsrFailures = 0
        val failedSpans = mutableListOf<Pair<Long, Long>>()
        val deferredMarkers = mutableListOf<PipelineItem.Silence>()
        fun markSettled(start: Long, end: Long) {
            var cursor = start
            for ((failedStart, failedEnd) in failedSpans.sortedBy { it.first }) {
                if (failedEnd <= cursor || failedStart >= end) continue
                if (failedStart > cursor) cache.markCovered(cursor, minOf(failedStart, end))
                cursor = maxOf(cursor, failedEnd)
            }
            if (cursor < end) cache.markCovered(cursor, end)
            failedSpans.removeAll { it.second <= end }
        }
        for (first in queue) {
            if (!coroutineContextIsActive(params.epoch)) break
            if (first is PipelineItem.Silence) {
                markSettled(first.startMs, first.endMs)
                publishState(params.transcriptionEngine)
                continue
            }
            val firstSpeech = first as PipelineItem.Speech
            val batch = collectReadyBatch(firstSpeech, queue, deferredMarkers)
            val result = transcribeBatch(params, batch, consecutiveAsrFailures, failedSpans)
            val recognized = result.cues
            val maxCoveredEnd = result.maxCoveredEnd
            consecutiveAsrFailures = result.failures

            for (marker in deferredMarkers) markSettled(marker.startMs, marker.endMs)
            deferredMarkers.clear()
            if (recognized.isNotEmpty() && coroutineContextIsActive(params.epoch)) {
                val padded = applyPadding(SubtitleTextPreprocessor.prepareForTranslation(recognized), maxCoveredEnd)
                cache.upsertCues(padded)
                metrics.published(padded)
                publishState(params.transcriptionEngine)
                onCuesUpdated()
                if (params.config.targetLanguage?.isNotBlank() == true && params.translationEngine?.isAvailable() == true) {
                    translations.send(padded)
                }
            } else if (coroutineContextIsActive(params.epoch)) {
                publishState(params.transcriptionEngine)
            }
        }
    }

    private data class TranscribedBatch(
        val cues: List<LiveSubtitleCue>,
        val maxCoveredEnd: Long,
        val failures: Int,
    )

    private suspend fun transcribeBatch(
        params: RunParams,
        batch: List<PipelineItem.Speech>,
        initialFailures: Int,
        failedSpans: MutableList<Pair<Long, Long>>,
    ): TranscribedBatch {
        val recognized = mutableListOf<LiveSubtitleCue>()
        var maxCoveredEnd = batch.first().coveredToMs
        var failures = initialFailures
        for (item in batch) {
            if (!coroutineContextIsActive(params.epoch)) break
            maxCoveredEnd = maxOf(maxCoveredEnd, item.coveredToMs)
            val started = metrics.now()
            try {
                val cues = transcribeWithRetry(params, item.span)
                metrics.asr(item.span.startMs, item.span.endMs, started, cues.size, if (cues.isEmpty()) "empty" else "ok")
                recognized += cues
                failures = 0
                if (cues.isEmpty()) failedSpans += item.coveredFromMs to item.coveredToMs
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val errorClass = t.diagnosticName()
                metrics.asr(
                    item.span.startMs,
                    item.span.endMs,
                    started,
                    0,
                    "error",
                    errorClass = errorClass,
                )
                failedSpans += item.coveredFromMs to item.coveredToMs
                failures++
                metrics.event(
                    "asr_failed",
                    "failures" to failures.toString(),
                    "limit" to MAX_FAILURES.toString(),
                    "error" to errorClass,
                )
                if (failures >= MAX_FAILURES) throw t
            }
        }
        return TranscribedBatch(recognized, maxCoveredEnd, failures)
    }

    private suspend fun transcribeWithRetry(
        params: RunParams,
        span: AudioPcmSegment,
    ): List<LiveSubtitleCue> {
        val prepared = SubtitleAudioPreprocessor.prepareForAsr(span)
        repeat(ASR_ATTEMPTS) { attempt ->
            try {
                val cues = params.transcriptionEngine.transcribe(prepared, params.config.sourceLanguage)
                if (cues.isNotEmpty() || !params.profile.retryEmptyAsr || attempt == ASR_ATTEMPTS - 1) return cues
                metrics.asrRetry(
                    startMs = span.startMs,
                    attempt = attempt + 1,
                    maxAttempts = ASR_ATTEMPTS,
                    reason = "empty",
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (attempt == ASR_ATTEMPTS - 1) throw t
                metrics.asrRetry(
                    startMs = span.startMs,
                    attempt = attempt + 1,
                    maxAttempts = ASR_ATTEMPTS,
                    reason = "error",
                    errorClass = t.diagnosticName(),
                )
            }
            delay(ASR_RETRY_DELAY_MS)
        }
        return emptyList()
    }

    private fun collectReadyBatch(
        first: PipelineItem.Speech,
        queue: Channel<PipelineItem>,
        deferredMarkers: MutableList<PipelineItem.Silence>,
    ): List<PipelineItem.Speech> {
        val batch = mutableListOf(first)
        while (batch.size < MAX_CONSUMER_BATCH) {
            val next = queue.tryReceive().getOrNull() ?: break
            if (next is PipelineItem.Silence) {
                deferredMarkers += next
                break
                continue
            }
            batch += next as PipelineItem.Speech
        }
        return batch
    }

    private suspend fun translateBatch(
        padded: List<LiveSubtitleCue>,
        params: RunParams,
    ) {
        if (padded.isEmpty()) return
        val targetLang = params.config.targetLanguage?.takeIf { it.isNotBlank() } ?: return
        val translator = params.translationEngine?.takeIf { it.isAvailable() } ?: return
        val contextLines = maxOf(params.config.contextWindowLines, MIN_ROLLING_CONTEXT_LINES)
        val history = cache.recentCommittedBefore(padded.first().startMs, contextLines)
        val started = metrics.now()
        val translated = try {
            SubtitleTextPreprocessor.translateCues(
                translator = translator,
                cues = padded,
                contextHistory = history,
                targetLanguage = targetLang,
                mediaTitle = params.mediaTitle,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            metrics.translation(
                startMs = padded.first().startMs,
                started = started,
                requested = padded.size,
                completed = 0,
                status = "error",
                errorClass = t.diagnosticName(),
            )
            return
        }
        if (coroutineContextIsActive(params.epoch)) {
            val successful = translated.filter { !it.translatedText.isNullOrBlank() }
            metrics.translation(
                startMs = padded.first().startMs,
                started = started,
                requested = padded.size,
                completed = successful.size,
                status = if (successful.isEmpty()) "empty" else "ok",
            )
            if (successful.isNotEmpty()) {
                cache.upsertCues(successful)
                publishState(params.transcriptionEngine)
                onCuesUpdated()
            }
        }
    }

    private suspend fun coroutineContextIsActive(epoch: Long): Boolean =
        kotlin.coroutines.coroutineContext.isActive && isEpochActive(epoch)

    private companion object {
        const val WORK_QUEUE_CAPACITY = 8
        const val MAX_CONSUMER_BATCH = 3
        const val MAX_FAILURES = 3
        const val ASR_ATTEMPTS = 2
        const val ASR_RETRY_DELAY_MS = 400L
        const val READ_RETRY_BACKOFF_MS = 500L
        // Covers the native VAD's maximum utterance duration (8s) and edge padding.
        const val VAD_SETTLE_MS = 10_000L
        const val SEEK_SKIP_THRESHOLD_MS = 2_000L
        const val MIN_ROLLING_CONTEXT_LINES = 6
    }
}

/**
 * 当未安装 TEN/Silero VAD 模型时，按 6 秒窗聚合流式切片并交由 [EnergyThresholdVad] 切分。
 */
internal class BufferedEnergyStreamingVad(
    private val delegate: SpeechActivityDetector = EnergyThresholdVad(),
    private val flushWindowMs: Long = 6_000L,
) : StreamingVadSession {
    private val pcmBuffer = ByteArrayOutputStream()
    private var windowStartMs: Long = -1L
    private var lastEndMs: Long = 0L
    private var sampleRateHz: Int = 16_000

    override suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment> {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs) return emptyList()
        if (windowStartMs < 0L) {
            windowStartMs = segment.startMs
            sampleRateHz = segment.sampleRateHz
        }
        pcmBuffer.write(segment.pcm16)
        lastEndMs = segment.endMs
        return if ((lastEndMs - windowStartMs) >= flushWindowMs) flush() else emptyList()
    }

    override suspend fun flush(): List<AudioPcmSegment> {
        val bytes = pcmBuffer.toByteArray()
        pcmBuffer.reset()
        val start = windowStartMs
        val end = lastEndMs
        windowStartMs = -1L
        if (bytes.isEmpty() || start < 0L || end <= start) return emptyList()
        return delegate.detectSpeechSpans(
            AudioPcmSegment(
                startMs = start,
                endMs = end,
                sampleRateHz = sampleRateHz,
                channels = 1,
                pcm16 = bytes,
            ),
        )
    }

    override suspend fun reset() {
        pcmBuffer.reset()
        windowStartMs = -1L
        lastEndMs = 0L
    }

    override fun close() {
        pcmBuffer.reset()
    }
}
