package dev.gyro.core.aisubtitle

import dev.gyro.core.data.repository.AiSubtitleCloudRepository
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue

/** Cloud speech recognition engine for the OpenAI-compatible `/v1/audio/transcriptions` API. */
class OpenAiCompatibleTranscriptionEngine(
    private val cloudRepository: AiSubtitleCloudRepository,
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
        return cloudRepository.transcribe(
            baseUrl = settings.asrBaseUrl,
            apiKey = settings.asrApiKey,
            model = settings.asrModel,
            segment = segment,
            sourceLanguage = sourceLanguage,
        )
    }
}

/** Context-aware subtitle translation engine for the OpenAI-compatible `/v1/chat/completions` API. */
class OpenAiCompatibleTranslationEngine(
    private val cloudRepository: AiSubtitleCloudRepository,
    private val settingsProvider: () -> AiSubtitleSettings,
) : SubtitleTranslationEngine {

    override val id: String = "openai-compatible-translation"
    override val backendKind: AiSubtitleBackendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE

    override fun isAvailable(): Boolean {
        val settings = settingsProvider().sanitized()
        return settings.effectiveTranslationBaseUrl.isNotBlank() &&
            settings.effectiveTranslationApiKey.isNotBlank() &&
            settings.translationModel.isNotBlank()
    }

    override suspend fun extractGlossary(
        sampleLines: List<String>,
        targetLanguage: String,
        mediaTitle: String?,
    ): Map<String, String> {
        val settings = settingsProvider().sanitized()
        if (!isAvailable()) return emptyMap()
        return cloudRepository.extractGlossary(
            baseUrl = settings.effectiveTranslationBaseUrl,
            apiKey = settings.effectiveTranslationApiKey,
            model = settings.translationModel,
            sampleLines = sampleLines,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
        )
    }

    override suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): List<LiveSubtitleCue> = translate(
        cues = cues,
        contextHistory = contextHistory,
        targetLanguage = targetLanguage,
        mediaTitle = null,
        glossary = emptyMap(),
    )

    override suspend fun translate(
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
        glossary: Map<String, String>,
    ): List<LiveSubtitleCue> {
        val settings = settingsProvider().sanitized()
        return cloudRepository.translate(
            baseUrl = settings.effectiveTranslationBaseUrl,
            apiKey = settings.effectiveTranslationApiKey,
            model = settings.translationModel,
            cues = cues,
            contextHistory = contextHistory,
            targetLanguage = targetLanguage,
            mediaTitle = mediaTitle,
            glossary = glossary,
        )
    }
}
