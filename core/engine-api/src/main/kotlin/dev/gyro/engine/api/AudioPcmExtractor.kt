package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment

/**
 * 音频抽帧结果：明确区分有效切片、文件尾/空流与可重试错误，避免错误被当作 EOF 静默吞掉。
 */
sealed interface AudioExtractResult {
    data class Segment(val segment: AudioPcmSegment) : AudioExtractResult
    data object EndOfStream : AudioExtractResult
    data class Failure(val reason: String) : AudioExtractResult
}

/**
 * 旁路无画面音频抽帧契约（如 `--vid=no --ao=pcm` 轻量 `libmpv` 实例）。
 *
 * 将媒体（本地 `content://`、HTTP、SMB/WebDAV 等）从 [fromMs] 起最多 [maxDurationMs] 的音轨
 * 离线重采样为 16kHz 单声道 PCM16 切片，供 AI 实时字幕超前流水线消费，与主播放器完全隔离。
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
