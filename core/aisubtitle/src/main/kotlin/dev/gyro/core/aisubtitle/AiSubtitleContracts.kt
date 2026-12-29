package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.StreamingVadSession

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
 * 持久单连接流式音频解码工厂：从 [startMs] 起持续输出 16kHz 单声道 PCM16 切片。
 */
interface LookaheadAudioStreamFactory {
    suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int?,
        startMs: Long,
    ): AudioPcmStream?
}

/**
 * 连续状态机 VAD 会话工厂；返回 null 表示 VAD 不可用，调用方应上报并终止会话，
 * 不再降级到能量阈值分段器。
 */
fun interface StreamingVadFactory {
    val id: String get() = "streaming"

    suspend fun openSession(): StreamingVadSession?
}

internal const val SILERO_VAD_MODEL_MISSING_MESSAGE = "Silero VAD model is not installed"
internal const val SILERO_VAD_UNAVAILABLE_MESSAGE = "Silero VAD is unavailable"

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

    /** Interrupt a blocking local generation when the playback session changes. */
    fun cancel() = Unit

    /** Reset any multi-turn KV session when playback seeks or switches. */
    fun resetSession() = Unit


    suspend fun extractGlossary(
        sampleLines: List<String>,
        targetLanguage: String,
        mediaTitle: String? = null,
    ): Map<String, String> = emptyMap()

    suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): List<LiveSubtitleCue>

    suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
        glossary: Map<String, String>,
    ): List<LiveSubtitleCue> = translate(cues, contextHistory, targetLanguage)
}
