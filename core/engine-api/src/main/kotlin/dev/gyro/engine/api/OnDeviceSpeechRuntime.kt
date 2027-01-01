package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId
import java.io.Closeable

/** Stateful streaming VAD session: keeps internal hidden state across audio slices and emits complete speech segments when a natural sentence end is detected. */
interface StreamingVadSession : Closeable {
    suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment>
    suspend fun flush(): List<AudioPcmSegment>
    suspend fun reset()
}

/** On-device offline ASR result (includes optional token-level timing for CTC/TDT segmentation and alignment). */
data class OnDeviceTranscriptionResult(
    val text: String,
    val tokens: List<String> = emptyList(),
    val timestampsSec: List<Float> = emptyList(),
)

/** Silero VAD parameter configuration, allowing detection sensitivity to be tuned per upstream ASR architecture (CTC/TDT vs autoregressive). */
data class VadSessionConfig(
    val threshold: Float = 0.38f,
    val minSilenceDurationSec: Float = 0.40f,
    val minSpeechDurationSec: Float = 0.20f,
    val maxSpeechDurationSec: Float = 8.0f,
    val minEmittedSpeechMs: Long = 180L,
)

/**
 * On-device offline voice activity detection (VAD) and speech recognition (ASR) runtime interface.
 *
 * Implemented by `:core:engine` via sherpa-onnx so `:core:domain` can schedule dynamically without depending on the sherpa-onnx AAR directly.
 */
interface OnDeviceSpeechRuntime {
        /**
     * Segments [segment] into speech chunks using Silero/TEN VAD.
     * A non-empty list means speech was detected; an empty list means silence or pure background noise.
     */
    suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
    ): List<AudioPcmSegment>

    suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
        vadConfig: VadSessionConfig,
    ): List<AudioPcmSegment> = detectSpeech(vadModelPath, segment)

    /** Opens a stateful streaming VAD session (for a persistent single-connection audio stream); returns null by default when unsupported. */
    suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int = 16_000,
    ): StreamingVadSession? = null

    suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int = 16_000,
        vadConfig: VadSessionConfig,
    ): StreamingVadSession? = openVadSession(vadModelPath, sampleRateHz)

    /** Transcribes [segment] with the given local offline ASR model directory [modelDir]. */
    suspend fun transcribe(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): String

    /** Transcribes [segment] with the given local offline ASR model directory [modelDir] and returns detailed results with token timestamps. */
    suspend fun transcribeDetailed(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): OnDeviceTranscriptionResult = OnDeviceTranscriptionResult(
        text = transcribe(modelId, modelDir, segment, languageHint),
    )

    /** Releases currently loaded VAD and ASR native resources. */
    suspend fun release()
}
