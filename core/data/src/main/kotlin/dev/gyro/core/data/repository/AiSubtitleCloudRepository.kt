package dev.gyro.core.data.repository

import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.network.aisubtitle.OpenAiTranscriptionClient
import dev.gyro.core.network.aisubtitle.OpenAiTranslationClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps OpenAI-compatible transcription and translation clients inside `:core:data` so
 * `:core:domain` stays decoupled from `:core:network`.
 */
interface AiSubtitleCloudRepository {
    suspend fun transcribe(
        baseUrl: String,
        apiKey: String,
        model: String,
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue>

    suspend fun testTranscriptionConnection(
        baseUrl: String,
        apiKey: String,
    ): Result<Int>

    suspend fun testTranslationConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): Result<Int>

    suspend fun translate(
        baseUrl: String,
        apiKey: String,
        model: String,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String? = null,
        glossary: Map<String, String> = emptyMap(),
    ): List<LiveSubtitleCue>

    suspend fun extractGlossary(
        baseUrl: String,
        apiKey: String,
        model: String,
        sampleLines: List<String>,
        targetLanguage: String,
        mediaTitle: String? = null,
    ): Map<String, String> = emptyMap()
}

@Singleton
class DefaultAiSubtitleCloudRepository @Inject constructor(
    private val transcriptionClient: OpenAiTranscriptionClient,
    private val translationClient: OpenAiTranslationClient,
) : AiSubtitleCloudRepository {

    override suspend fun transcribe(
        baseUrl: String,
        apiKey: String,
        model: String,
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue> = transcriptionClient.transcribe(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        segment = segment,
        sourceLanguage = sourceLanguage,
    )

    override suspend fun testTranscriptionConnection(
        baseUrl: String,
        apiKey: String,
    ): Result<Int> = transcriptionClient.testConnection(baseUrl, apiKey)

    override suspend fun testTranslationConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): Result<Int> = translationClient.testConnection(baseUrl, apiKey, model)

    override suspend fun translate(
        baseUrl: String,
        apiKey: String,
        model: String,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String?,
        glossary: Map<String, String>,
    ): List<LiveSubtitleCue> = translationClient.translate(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        cues = cues,
        contextHistory = contextHistory,
        targetLanguage = targetLanguage,
        mediaTitle = mediaTitle,
        glossary = glossary,
    )

    override suspend fun extractGlossary(
        baseUrl: String,
        apiKey: String,
        model: String,
        sampleLines: List<String>,
        targetLanguage: String,
        mediaTitle: String?,
    ): Map<String, String> = translationClient.extractGlossary(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        sampleLines = sampleLines,
        targetLanguage = targetLanguage,
        mediaTitle = mediaTitle,
    )
}
