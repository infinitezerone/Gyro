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
import kotlinx.coroutines.withTimeoutOrNull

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
) {

    data class RunParams(
        val epoch: Long,
        val mediaUri: String,
        val audioTrackIndex: Int?,
        val transcriptionEngine: SpeechTranscriptionEngine,
        val translationEngine: SubtitleTranslationEngine?,
        val config: AiSubtitleConfig,
        val signal: Channel<Unit>,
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
        ) ?: return false

        val vadSession = streamingVadFactory?.openSession() ?: BufferedEnergyStreamingVad()
        val queue = Channel<PipelineItem>(capacity = WORK_QUEUE_CAPACITY)
        onLog("stream open ok start=${initialStart}ms vad=${vadSession::class.simpleName}")

        try {
            coroutineScope {
                val producer = launch {
                    runProducer(params, stream, vadSession, queue, initialStart)
                }
                val consumer = launch {
                    runConsumer(params, queue)
                }
                producer.join()
                consumer.join()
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
        var consecutiveReadFailures = 0
        try {
            while (coroutineContextIsActive(params.epoch)) {
                cursorMs = waitIfAheadOrSkipCovered(params, stream, vadSession, cursorMs)
                when (val chunkResult = stream.readChunk(AudioPcmStream.DEFAULT_CHUNK_SAMPLES)) {
                    is AudioExtractResult.Segment -> {
                        consecutiveReadFailures = 0
                        cursorMs = emitVadSpans(chunkResult.segment, vadSession, queue)
                    }
                    is AudioExtractResult.EndOfStream -> {
                        flushFinalVadSpans(vadSession, queue, cursorMs)
                        if (!coroutineContextIsActive(params.epoch)) break
                        params.signal.receive()
                    }
                    is AudioExtractResult.Failure -> {
                        consecutiveReadFailures++
                        onLog("stream read failed ($consecutiveReadFailures/$MAX_FAILURES): ${chunkResult.reason}")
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
        currentCursorMs: Long,
    ): Long {
        var cursor = currentCursorMs
        while (coroutineContextIsActive(params.epoch)) {
            val playhead = playheadProvider()
            val horizon = playhead + params.config.lookaheadWindowMs
            val nextGap = cache.nextUncoveredPositionMs(playhead, horizon)
            if (nextGap == null || cursor >= horizon) {
                params.signal.receive()
                continue
            }
            if (nextGap > cursor + SEEK_SKIP_THRESHOLD_MS) {
                onLog("stream skip covered ${cursor}ms -> ${nextGap}ms")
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
    ): Long {
        val spans = vadSession.feed(segment)
        if (spans.isEmpty()) {
            queue.send(PipelineItem.Silence(segment.startMs, segment.endMs))
        } else {
            for (span in spans) {
                queue.send(
                    PipelineItem.Speech(
                        span = span,
                        coveredFromMs = minOf(segment.startMs, span.startMs),
                        coveredToMs = maxOf(segment.endMs, span.endMs),
                    ),
                )
            }
        }
        return segment.endMs
    }

    private suspend fun flushFinalVadSpans(
        vadSession: StreamingVadSession,
        queue: Channel<PipelineItem>,
        cursorMs: Long,
    ) {
        val tail = vadSession.flush()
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
    ) {
        var consecutiveAsrFailures = 0
        for (first in queue) {
            if (!coroutineContextIsActive(params.epoch)) break
            if (first is PipelineItem.Silence) {
                cache.markCovered(first.startMs, first.endMs)
                publishState(params.transcriptionEngine)
                continue
            }
            val firstSpeech = first as PipelineItem.Speech
            val leadMs = firstSpeech.span.startMs - playheadProvider()
            val batch = collectAdaptiveBatch(firstSpeech, queue, leadMs)
            val recognized = mutableListOf<LiveSubtitleCue>()
            var maxCoveredEnd = firstSpeech.coveredToMs

            for (item in batch) {
                if (!coroutineContextIsActive(params.epoch)) break
                maxCoveredEnd = maxOf(maxCoveredEnd, item.coveredToMs)
                try {
                    val cues = params.transcriptionEngine.transcribe(item.span, params.config.sourceLanguage)
                    recognized += cues
                    consecutiveAsrFailures = 0
                    cache.markCovered(item.coveredFromMs, item.coveredToMs)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    consecutiveAsrFailures++
                    onLog("stream asr failed ($consecutiveAsrFailures/$MAX_FAILURES): ${t.message}")
                    if (consecutiveAsrFailures >= MAX_FAILURES) throw t
                }
            }

            if (recognized.isNotEmpty() && coroutineContextIsActive(params.epoch)) {
                val postAsrLeadMs = recognized.first().startMs - playheadProvider()
                deliverRecognizedBatch(recognized, maxCoveredEnd, params, postAsrLeadMs)
            } else if (coroutineContextIsActive(params.epoch)) {
                publishState(params.transcriptionEngine)
            }
        }
    }

    private suspend fun collectAdaptiveBatch(
        first: PipelineItem.Speech,
        queue: Channel<PipelineItem>,
        leadMs: Long,
    ): List<PipelineItem.Speech> {
        val batch = mutableListOf(first)
        while (batch.size < MAX_CONSUMER_BATCH) {
            val next = queue.tryReceive().getOrNull() ?: break
            if (next is PipelineItem.Silence) {
                cache.markCovered(next.startMs, next.endMs)
                continue
            }
            batch += next as PipelineItem.Speech
        }
        if (leadMs < STEADY_LEAD_THRESHOLD_MS) return batch

        while (batch.size < MAX_CONSUMER_BATCH) {
            val spanMs = batch.last().span.endMs - batch.first().span.startMs
            if (spanMs >= MAX_BATCH_SPAN_MS) break
            val next = withTimeoutOrNull(STEADY_BATCH_WAIT_MS) {
                queue.receiveCatching().getOrNull()
            } ?: break
            if (next is PipelineItem.Silence) {
                cache.markCovered(next.startMs, next.endMs)
                continue
            }
            batch += next as PipelineItem.Speech
        }
        return batch
    }

    private suspend fun deliverRecognizedBatch(
        recognized: List<LiveSubtitleCue>,
        hardLimitMs: Long,
        params: RunParams,
        leadMs: Long,
    ) {
        val padded = applyPadding(recognized, hardLimitMs)
        val targetLang = params.config.targetLanguage?.takeIf { it.isNotBlank() }
        val translator = params.translationEngine?.takeIf { it.isAvailable() }

        if (targetLang == null || translator == null) {
            cache.upsertCues(padded)
            publishState(params.transcriptionEngine)
            onCuesUpdated()
            return
        }

        val deferOriginalReload = leadMs >= URGENT_ORIGINAL_LEAD_MS
        if (!deferOriginalReload) {
            cache.upsertCues(padded)
            publishState(params.transcriptionEngine)
            onCuesUpdated()
        }

        val contextLines = maxOf(params.config.contextWindowLines, MIN_ROLLING_CONTEXT_LINES)
        val history = cache.recentCommittedBefore(padded.first().startMs, contextLines)
        val translated = try {
            translator.translate(padded, history, targetLang)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onLog("stream translation degraded: ${t.message}")
            padded
        }
        if (!coroutineContextIsActive(params.epoch)) return
        if (deferOriginalReload || translated.any { !it.translatedText.isNullOrBlank() }) {
            cache.upsertCues(translated)
            publishState(params.transcriptionEngine)
            onCuesUpdated()
        }
    }

    private suspend fun coroutineContextIsActive(epoch: Long): Boolean =
        kotlin.coroutines.coroutineContext.isActive && isEpochActive(epoch)

    private companion object {
        const val WORK_QUEUE_CAPACITY = 8
        const val MAX_CONSUMER_BATCH = 3
        const val MAX_FAILURES = 3
        const val READ_RETRY_BACKOFF_MS = 500L
        const val SEEK_SKIP_THRESHOLD_MS = 2_000L
        const val STEADY_LEAD_THRESHOLD_MS = 14_000L
        const val URGENT_ORIGINAL_LEAD_MS = 3_500L
        const val STEADY_BATCH_WAIT_MS = 600L
        const val MAX_BATCH_SPAN_MS = 9_000L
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
