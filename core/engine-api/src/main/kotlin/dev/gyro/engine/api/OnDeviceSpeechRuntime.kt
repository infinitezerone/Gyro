package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId
import java.io.Closeable

/**
 * 连续状态机 VAD 会话：跨音频切片保持内部隐状态，在检测到自然句尾时实时吐出完整人声片段。
 */
interface StreamingVadSession : Closeable {
    suspend fun feed(segment: AudioPcmSegment): List<AudioPcmSegment>
    suspend fun flush(): List<AudioPcmSegment>
    suspend fun reset()
}

/**
 * 端侧离线 ASR 识别结果（包含可选的 token 级时间信息，供 CTC/TDT 模型断句与时间对齐）。
 */
data class OnDeviceTranscriptionResult(
    val text: String,
    val tokens: List<String> = emptyList(),
    val timestampsSec: List<Float> = emptyList(),
)

/**
 * Silero VAD 参数配置，允许按上游 ASR 模型架构（CTC/TDT vs 自回归）独立调整检出灵敏度。
 */
data class VadSessionConfig(
    val threshold: Float = 0.38f,
    val minSilenceDurationSec: Float = 0.40f,
    val minSpeechDurationSec: Float = 0.20f,
    val maxSpeechDurationSec: Float = 8.0f,
    val minEmittedSpeechMs: Long = 180L,
)

/**
 * 端侧离线语音活动检测（VAD）与离线语音识别（ASR）运行时接口。
 *
 * 由 `:core:engine` 通过 sherpa-onnx 实现，供 `:core:domain` 在不直接依赖
 * sherpa-onnx AAR 的前提下完成动态调度。
 */
interface OnDeviceSpeechRuntime {
    /**
     * 使用 Silero/TEN VAD 对 [segment] 进行语音片段切分。
     * 返回非空片段列表表示检测到人声；空列表表示纯静音/背景声。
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

    /**
     * 打开连续状态机 VAD 会话（用于持久单连接音频流）；默认返回 null 表示不支持。
     */
    suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int = 16_000,
    ): StreamingVadSession? = null

    suspend fun openVadSession(
        vadModelPath: String,
        sampleRateHz: Int = 16_000,
        vadConfig: VadSessionConfig,
    ): StreamingVadSession? = openVadSession(vadModelPath, sampleRateHz)

    /**
     * 使用指定的本地离线 ASR 模型目录 [modelDir] 转写 [segment]。
     */
    suspend fun transcribe(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): String

    /**
     * 使用指定的本地离线 ASR 模型目录 [modelDir] 转写 [segment]，并返回带 token 时间戳的详细结果。
     */
    suspend fun transcribeDetailed(
        modelId: OnDeviceAsrModelId,
        modelDir: String,
        segment: AudioPcmSegment,
        languageHint: String,
    ): OnDeviceTranscriptionResult = OnDeviceTranscriptionResult(
        text = transcribe(modelId, modelDir, segment, languageHint),
    )

    /**
     * 释放当前已加载的 VAD 与 ASR 原生资源。
     */
    suspend fun release()
}
