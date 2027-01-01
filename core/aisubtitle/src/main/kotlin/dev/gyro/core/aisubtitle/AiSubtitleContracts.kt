package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.AudioExtractResult
import dev.gyro.engine.api.AudioPcmStream
import dev.gyro.engine.api.StreamingVadSession

/**
 * Stage 1: lookahead audio decoder provider (e.g. a lightweight `MediaExtractor` + `MediaCodec`).
 * Reads a 16kHz mono PCM slice no longer than [maxDurationMs] from the given media position; returns null at end of file.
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

/** Persistent single-connection streaming audio decoder factory: emits 16kHz mono PCM16 slices continuously from [startMs]. */
interface LookaheadAudioStreamFactory {
    suspend fun openStream(
        mediaUri: String,
        audioTrackIndex: Int?,
        startMs: Long,
    ): AudioPcmStream?
}

/**
 * Stateful streaming VAD session factory; null means VAD is unavailable and the caller should report it and end the session
 * rather than falling back to an energy-threshold segmenter.
 */
fun interface StreamingVadFactory {
    val id: String get() = "streaming"

    suspend fun openSession(): StreamingVadSession?
}

internal const val SILERO_VAD_MODEL_MISSING_MESSAGE = "Silero VAD model is not installed"
internal const val SILERO_VAD_UNAVAILABLE_MESSAGE = "Silero VAD is unavailable"

/** Stage 2: voice activity detection (e.g. on-device Silero VAD), filtering pure background noise and silence to segment speech. */
interface SpeechActivityDetector {
    suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment>
}

/** Default pass-through VAD for cloud ASR that already filters silence or early prototypes. */
object PassThroughVad : SpeechActivityDetector {
    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> =
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs) emptyList() else listOf(segment)
}

/** Stage 3: pluggable speech recognition engine contract (cloud OpenAI `/v1/audio/transcriptions` or on-device `sherpa-onnx`). */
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
 * Stage 4: pluggable context-aware translation engine contract (cloud LLM, self-hosted translation or ML Kit offline translation).
 * [contextHistory] holds the last few finalized cues before the current sentence, keeping person and tone consistent.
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
