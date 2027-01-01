package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment

/** Audio extraction result: distinguishes valid slices, end-of-file/empty streams and retryable errors, so failures are not silently swallowed as EOF. */
sealed interface AudioExtractResult {
    data class Segment(val segment: AudioPcmSegment) : AudioExtractResult
    data object EndOfStream : AudioExtractResult
    data class Failure(val reason: String) : AudioExtractResult
}

/**
 * Side-channel audio extraction contract without video (e.g. a lightweight `libmpv` instance with `--vid=no --ao=pcm`).
 *
 * Offline-resamples the audio track of local `content://`, HTTP, SMB/WebDAV media from [fromMs] for at most [maxDurationMs]
 * into 16kHz mono PCM16 slices for the AI live subtitle lookahead pipeline, fully isolated from the main player.
 */
interface AudioPcmExtractor {
    suspend fun extractPcm(
        mediaUri: String,
        audioTrackIndex: Int? = null,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeadersRaw: String? = null,
    ): AudioPcmSegment?

    suspend fun extractPcmResult(
        mediaUri: String,
        audioTrackIndex: Int? = null,
        fromMs: Long,
        maxDurationMs: Long,
        httpHeadersRaw: String? = null,
    ): AudioExtractResult =
        extractPcm(mediaUri, audioTrackIndex, fromMs, maxDurationMs, httpHeadersRaw)
            ?.let { AudioExtractResult.Segment(it) }
            ?: AudioExtractResult.EndOfStream

    fun cancelActiveExtraction()
}
