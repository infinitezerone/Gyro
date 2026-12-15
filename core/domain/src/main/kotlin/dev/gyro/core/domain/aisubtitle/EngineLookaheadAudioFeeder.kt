package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmExtractor
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.AudioPcmStreamFactory

/**
 * 将 `:core:engine-api` 的 [AudioPcmExtractor] 适配为 AI 实时字幕编排器的 [LookaheadAudioFeeder]。
 */
class EngineLookaheadAudioFeeder(
    private val extractor: AudioPcmExtractor,
    private val httpHeadersProvider: () -> String? = { null },
) : LookaheadAudioFeeder {

    override suspend fun readSegment(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
    ): AudioPcmSegment? = extractor.extractPcm(
        mediaUri = mediaUri,
        audioTrackIndex = audioTrackIndex,
        fromMs = fromMs,
        maxDurationMs = maxDurationMs,
        httpHeadersRaw = httpHeadersProvider(),
    )

    override suspend fun readSegmentResult(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
    ): AudioExtractResult = extractor.extractPcmResult(
        mediaUri = mediaUri,
        audioTrackIndex = audioTrackIndex,
        fromMs = fromMs,
        maxDurationMs = maxDurationMs,
        httpHeadersRaw = httpHeadersProvider(),
    )
}

/**
 * 将 `:core:engine-api` 的 [AudioPcmStreamFactory] 适配为 [LookaheadAudioStreamFactory]。
 */
class EngineLookaheadAudioStreamFactory(
    private val factory: AudioPcmStreamFactory,
    private val httpHeadersProvider: () -> String? = { null },
) : LookaheadAudioStreamFactory {

    override suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int?,
        startMs: Long,
    ): AudioPcmStream? = factory.openStream(
        mediaUri = mediaUri,
        audioTrackIndex = audioTrackIndex,
        startMs = startMs,
        httpHeadersRaw = httpHeadersProvider(),
    )
}
