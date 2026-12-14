package dev.gyro.engine.api

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.OnDeviceAsrModelId

/**
 * 端侧离线语音活动检测（VAD）与离线语音识别（ASR）运行时接口。
 *
 * 由 `:core:engine` 通过 sherpa-onnx 实现，供 `:core:domain` 在不直接依赖
 * sherpa-onnx AAR 的前提下完成动态调度。
 */
interface OnDeviceSpeechRuntime {
    /**
     * 使用 Silero VAD 对 [segment] 进行语音片段切分。
     * 返回非空片段列表表示检测到人声；空列表表示纯静音/背景声。
     */
    suspend fun detectSpeech(
        vadModelPath: String,
        segment: AudioPcmSegment,
    ): List<AudioPcmSegment>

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
     * 释放当前已加载的 VAD 与 ASR 原生资源。
     */
    suspend fun release()
}
