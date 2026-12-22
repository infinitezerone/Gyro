package dev.gyro.engine.api

import java.io.Closeable

/**
 * 持久单连接 16kHz 单声道 PCM16 流式解码会话（基于 FFmpeg）。
 *
 * 与主播放实例物理隔离；[readChunk] 按 `AVFrame.pts` 返回精确媒体时间区间，
 * [cancel] 可无锁中断阻塞的网络/IO 读取。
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
