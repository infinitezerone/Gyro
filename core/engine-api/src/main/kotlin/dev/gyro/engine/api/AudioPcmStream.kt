package dev.gyro.engine.api

import java.io.Closeable

/**
 * Persistent single-connection 16kHz mono PCM16 streaming decode session (based on FFmpeg).
 *
 * Physically isolated from the main playback instance; [readChunk] returns exact media time ranges from `AVFrame.pts`,
 * and [cancel] interrupts blocking network/IO reads without locks.
 */
interface AudioPcmStream : Closeable {
    val sourceId: String
        get() = "unknown"
    suspend fun readChunk(maxSamples: Int = DEFAULT_CHUNK_SAMPLES): AudioExtractResult
    suspend fun seek(positionMs: Long): Boolean
    fun cancel()

    companion object {
        const val DEFAULT_CHUNK_SAMPLES = 16_000
    }
}

interface AudioPcmStreamFactory {
    suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int? = null,
        startMs: Long = 0L,
        httpHeadersRaw: String? = null,
    ): AudioPcmStream?
}
