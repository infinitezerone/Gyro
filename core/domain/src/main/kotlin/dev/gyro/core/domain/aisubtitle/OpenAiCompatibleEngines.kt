package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.network.aisubtitle.OpenAiTranscriptionClient
import dev.gyro.core.network.aisubtitle.OpenAiTranslationClient

/**
 * 基于 OpenAI 兼容 `/v1/audio/transcriptions` 接口的云端语音识别引擎。
 */
class OpenAiCompatibleTranscriptionEngine(
    private val client: OpenAiTranscriptionClient,
    private val settingsProvider: () -> AiSubtitleSettings,
) : SpeechTranscriptionEngine {

    override val id: String = "openai-compatible-asr"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE

    override fun isAvailable(): Boolean {
        val settings = settingsProvider().sanitized()
        return settings.asrBaseUrl.isNotBlank() &&
            settings.asrApiKey.isNotBlank() &&
            settings.asrModel.isNotBlank()
    }

    override suspend fun transcribe(
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue> {
        val settings = settingsProvider().sanitized()
        return client.transcribe(
            baseUrl = settings.asrBaseUrl,
            apiKey = settings.asrApiKey,
            model = settings.asrModel,
            segment = segment,
            sourceLanguage = sourceLanguage,
        )
    }
}

/**
 * 基于 OpenAI 兼容 `/v1/chat/completions` 接口的上下文字幕翻译引擎。
 */
class OpenAiCompatibleTranslationEngine(
    private val client: OpenAiTranslationClient,
    private val settingsProvider: () -> AiSubtitleSettings,
) : SubtitleTranslationEngine {

    override val id: String = "openai-compatible-translation"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE

    override fun isAvailable(): Boolean {
        val settings = settingsProvider().sanitized()
        return settings.translationEnabled &&
            settings.effectiveTranslationBaseUrl.isNotBlank() &&
            settings.effectiveTranslationApiKey.isNotBlank() &&
            settings.translationModel.isNotBlank()
    }

    override suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): List<LiveSubtitleCue> = translateWithContext(cues, contextHistory, targetLanguage, mediaTitle = null)

    override suspend fun translateWithContext(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
    ): List<LiveSubtitleCue> {
        val settings = settingsProvider().sanitized()
        return client.translate(
            baseUrl = settings.effectiveTranslationBaseUrl,
            apiKey = settings.effectiveTranslationApiKey,
            model = settings.translationModel,
            cues = cues,
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
        )
    }
}
