package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmExtractor
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.AudioPcmStreamFactory

/** Adapts `:core:engine-api`'s [AudioPcmExtractor] to the AI live subtitle orchestrator's [LookaheadAudioFeeder]. */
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

/** Adapts `:core:engine-api`'s [AudioPcmStreamFactory] to [LookaheadAudioStreamFactory]. */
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
