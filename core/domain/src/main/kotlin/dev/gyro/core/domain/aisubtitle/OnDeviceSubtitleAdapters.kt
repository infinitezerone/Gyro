package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.engine.api.OnDeviceSpeechRuntime
import dev.gyro.engine.api.StreamingVadSession
import kotlinx.coroutines.CancellationException

/**
 * 优先使用 Silero VAD 进行人声切分；若未启用、未下载模型或原生调用异常，则平滑回退到能量阈值 VAD。
 */
class SileroWithFallbackVad(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val fallbackVad: SpeechActivityDetector = EnergyThresholdVad(),
    private val settingsProvider: () -> AiSubtitleSettings,
) : SpeechActivityDetector {

    override suspend fun detectSpeechSpans(segment: AudioPcmSegment): List<AudioPcmSegment> {
        val settings = settingsProvider()
        val vadFile = if (settings.useSileroVad) modelManager?.resolveSileroVadFile() else null
        if (runtime != null && vadFile != null) {
            try {
                return runtime.detectSpeech(vadFile.absolutePath, segment)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Silero VAD 模型损坏或推理异常时降级到能量阈值 VAD，保证字幕不中断
            }
        }
        return fallbackVad.detectSpeechSpans(segment)
    }
}

/**
 * 打开端侧连续状态机 TEN/Silero VAD 会话；若未启用或未下载模型则返回 null 交由调用方回退。
 */
class SileroStreamingVadFactory(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val settingsProvider: () -> AiSubtitleSettings,
) : StreamingVadFactory {

    override suspend fun openSession(): StreamingVadSession? {
        val settings = settingsProvider()
        val vadFile = if (settings.useSileroVad) modelManager?.resolveSileroVadFile() else null
        if (runtime == null || vadFile == null) return null
        return try {
            runtime.openVadSession(vadFile.absolutePath)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * 基于 sherpa-onnx 端侧离线模型的语音识别引擎适配器。
 */
class OnDeviceSherpaTranscriptionEngine(
    private val runtime: OnDeviceSpeechRuntime?,
    private val modelManager: AiSubtitleModelManager?,
    private val settingsProvider: () -> AiSubtitleSettings,
) : SpeechTranscriptionEngine {

    override val id: String = "sherpa-onnx-on-device"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL

    override fun isAvailable(): Boolean {
        if (runtime == null || modelManager == null) return false
        val modelId = settingsProvider().localModelId
        return modelManager.resolveInstalledModelDir(modelId) != null
    }

    override suspend fun transcribe(
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue> {
        val activeRuntime = runtime
            ?: throw IllegalStateException("On-device speech runtime is unavailable")
        val manager = modelManager
            ?: throw IllegalStateException("On-device model manager is unavailable")
        val modelId = settingsProvider().localModelId
        val modelDir = manager.resolveInstalledModelDir(modelId)
            ?: throw IllegalStateException("Offline ASR model $modelId is not installed")

        val text = activeRuntime.transcribe(
            modelId = modelId,
            modelDir = modelDir.absolutePath,
            segment = segment,
            languageHint = sourceLanguage,
        ).trim()

        if (text.isBlank()) return emptyList()
        return listOf(
            LiveSubtitleCue(
                startMs = segment.startMs,
                endMs = segment.endMs,
                originalText = text,
            )
        )
    }
}
