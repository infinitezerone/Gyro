package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment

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

    fun cancelActiveExtraction()
}
