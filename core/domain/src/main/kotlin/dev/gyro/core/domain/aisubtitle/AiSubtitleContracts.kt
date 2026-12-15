package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult

/**
 * Stage 1: 超前音频解码提供器（如轻量 `MediaExtractor` + `MediaCodec`）。
 * 从指定媒体时间读取不超过 [maxDurationMs] 的 16kHz 单声道 PCM 切片；到达文件尾时返回 null。
 */
interface LookaheadAudioFeeder {
    suspend fun readSegment(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
    ): AudioPcmSegment?

    suspend fun readSegmentResult(
        mediaUri: String,
        audioTrackIndex: Int?,
        fromMs: Long,
        maxDurationMs: Long,
    ): AudioExtractResult =
        readSegment(mediaUri, audioTrackIndex, fromMs, maxDurationMs)
            ?.let { AudioExtractResult.Segment(it) }
            ?: AudioExtractResult.EndOfStream
}

/**
 * Stage 2: 语音活动检测（如端侧 Silero VAD），过滤纯背景音与静音段并切分有效人声区间。
 */
interface SpeechActivityDetector {
    suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment>
}

/** 默认直通 VAD，适用于自带静音过滤的云端 ASR 或早期原型阶段。 */
object PassThroughVad : SpeechActivityDetector {
    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs) emptyList() else listOf(segment)
}

/**
 * Stage 3: 可插拔语音识别引擎契约（云端 OpenAI `/v1/audio/transcriptions` 或端侧 `sherpa-onnx`）。
 */
interface SpeechTranscriptionEngine {
    val id: String
    val backendKind: AiSubtitleBackendKind

    fun isAvailable(): Boolean

    suspend fun transcribe(
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue>
}

/**
 * Stage 4: 可插拔上下文翻译引擎契约（云端 LLM、自建翻译或 ML Kit 离线翻译）。
 * [contextHistory] 为当前句之前最近几条已定稿台词，用于维持人称与语气连贯。
 */
interface SubtitleTranslationEngine {
    val id: String
    val backendKind: AiSubtitleBackendKind

    fun isAvailable(): Boolean

    suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): List<LiveSubtitleCue>
}
