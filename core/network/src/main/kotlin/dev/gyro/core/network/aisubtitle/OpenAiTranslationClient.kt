package dev.gyro.core.network.aisubtitle

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible `/v1/chat/completions` contextual translation client.
 * Passes the last few finalized cues as context to keep person, terms and tone consistent.
 */
@Singleton
class OpenAiTranslationClient @Inject constructor(
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun translate(
        baseUrl: String,
        apiKey: String,
        model: String,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String? = null,
        glossary: Map<String, String> = emptyMap(),
    ): List<LiveSubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
        if (trimmedKey.isEmpty() || trimmedModel.isEmpty()) {
            throw IOException("Missing OpenAI-compatible translation API key or model")
        }

        val url = resolveOpenAiEndpoint(baseUrl, "chat/completions")
        val payload = buildRequestPayload(
            model = trimmedModel,
            cues = cues,
            contextHistory = contextHistory,
            targetLanguage = targetLanguage.trim(),
            mediaTitle = mediaTitle,
            glossary = glossary,
            includeResponseFormat = true,
        )

        runCatching {
            android.util.Log.i(
                "Gyro/AiSubtitle",
                "Translation POST $url model=$trimmedModel lines=${cues.size} ctx=${contextHistory.size} glossary=${glossary.size}",
            )
        }
        val responseText = try {
            executeTranslationRequest(url, trimmedKey, payload)
        } catch (httpError: OpenAiHttpException) {
            if (httpError.statusCode == HTTP_BAD_REQUEST) {
                val fallbackPayload = buildRequestPayload(
                    model = trimmedModel,
                    cues = cues,
                    contextHistory = contextHistory,
                    targetLanguage = targetLanguage.trim(),
                    mediaTitle = mediaTitle,
                    glossary = glossary,
                    includeResponseFormat = false,
                )
                executeTranslationRequest(url, trimmedKey, fallbackPayload)
            } else {
                throw httpError
            }
        }

        return mergeTranslations(cues, parseTranslationResponse(responseText, expectedCount = cues.size))
    }

    /**
     * Extracts up to 20 recurring proper nouns/names/terms from sampled subtitle lines so
     * concurrent batches translate character names and terminology consistently.
     */
    suspend fun extractGlossary(
        baseUrl: String,
        apiKey: String,
        model: String,
        sampleLines: List<String>,
        targetLanguage: String,
        mediaTitle: String? = null,
    ): Map<String, String> {
        if (sampleLines.isEmpty()) return emptyMap()
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
        if (trimmedKey.isEmpty() || trimmedModel.isEmpty()) return emptyMap()

        return try {
            val url = resolveOpenAiEndpoint(baseUrl, "chat/completions")
            val userPayload = buildJsonObject {
                put("target_language", targetLanguage.trim())
                mediaTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { put("media_title", it) }
                putJsonArray("sample_lines") {
                    sampleLines.take(MAX_GLOSSARY_SAMPLES).forEach { add(it) }
                }
            }.toString()
            val body = buildJsonObject {
                put("model", trimmedModel)
                put("temperature", TRANSLATION_TEMPERATURE)
                putJsonObject("response_format") { put("type", "json_object") }
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", GLOSSARY_SYSTEM_PROMPT)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", userPayload)
                    }
                }
            }.toString()
            val responseText = executeTranslationRequest(url, trimmedKey, body)
            parseGlossaryResponse(responseText)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    /** Sends one minimal translation request to verify URL, key and model without exposing audio. */
    suspend fun testConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): Result<Int> {
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
        if (trimmedKey.isEmpty()) return Result.failure(IOException("API key is blank"))
        if (trimmedModel.isEmpty()) return Result.failure(IOException("Model is blank"))
        return try {
            val url = resolveOpenAiEndpoint(baseUrl, "chat/completions")
            val payload = buildRequestPayload(
                model = trimmedModel,
                cues = listOf(LiveSubtitleCue(0L, 1_000L, "こんにちは")),
                contextHistory = emptyList(),
                targetLanguage = "zh-CN",
                includeResponseFormat = false,
            )
            val responseText = executeTranslationRequest(url, trimmedKey, payload)
            val parsed = parseTranslationResponse(responseText, expectedCount = 1)
            if (parsed.isEmpty()) {
                Result.failure(IOException("Translation response could not be parsed"))
            } else {
                Result.success(parsed.size)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun executeTranslationRequest(
        url: okhttp3.HttpUrl,
        apiKey: String,
        payload: String,
    ): String {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeOpenAiWithRetry {
            withContext(ioDispatcher) {
                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        runCatching {
                            android.util.Log.w(
                                "Gyro/AiSubtitle",
                                "Translation HTTP ${response.code}: ${rawBody.take(ERROR_SNIPPET_LIMIT)}",
                            )
                        }
                        throw OpenAiHttpException(
                            statusCode = response.code,
                            retryAfterMs = parseRetryAfterMs(response.header("Retry-After")),
                            message = "Translation HTTP ${response.code}: ${rawBody.take(ERROR_SNIPPET_LIMIT)}",
                        )
                    }
                    rawBody
                }
            }
        }
    }

    internal fun buildRequestPayload(
        model: String,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
        mediaTitle: String? = null,
        glossary: Map<String, String> = emptyMap(),
        includeResponseFormat: Boolean = true,
    ): String {
        val userPayload = buildJsonObject {
            put("target_language", targetLanguage)
            mediaTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { put("media_title", it) }
            if (glossary.isNotEmpty()) {
                putJsonObject("glossary") {
                    glossary.forEach { (source, target) ->
                        if (source.isNotBlank() && target.isNotBlank()) {
                            put(source.trim(), target.trim())
                        }
                    }
                }
            }
            putJsonArray("context") {
                contextHistory.forEach { item ->
                    addJsonObject {
                        put("original", item.originalText)
                        item.translatedText?.takeIf { it.isNotBlank() }?.let { put("translated", it) }
                    }
                }
            }
            putJsonArray("lines") {
                cues.forEachIndexed { index, cue ->
                    addJsonObject {
                        put("id", index + 1)
                        put("text", cue.originalText)
                    }
                }
            }
        }.toString()

        return buildJsonObject {
            put("model", model)
            put("temperature", TRANSLATION_TEMPERATURE)
            if (includeResponseFormat) {
                putJsonObject("response_format") {
                    put("type", "json_object")
                }
            }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", SYSTEM_PROMPT)
                }
                addJsonObject {
                    put("role", "user")
                    put("content", userPayload)
                }
            }
        }.toString()
    }

    internal fun parseTranslationResponse(
        responseText: String,
        expectedCount: Int = Int.MAX_VALUE,
    ): Map<Int, String> {
        if (responseText.isBlank() || expectedCount <= 0) return emptyMap()
        val content = extractMessageContent(responseText) ?: return emptyMap()
        val cleaned = stripMarkdownCodeFence(content)
        val contentJson = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
        if (contentJson != null) {
            return when (val translationsEl = contentJson["translations"]) {
                is JsonObject -> parseTranslationsObject(translationsEl, expectedCount)
                is JsonArray -> parseTranslationsArray(translationsEl, expectedCount)
                else -> emptyMap()
            }
        }
        return parseNumberedLinesFallback(cleaned, expectedCount)
    }

    private fun parseGlossaryResponse(responseText: String): Map<String, String> {
        val content = extractMessageContent(responseText) ?: return emptyMap()
        val cleaned = stripMarkdownCodeFence(content)
        val root = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull() ?: return emptyMap()
        val glossaryObj = (root["glossary"] as? JsonObject) ?: root
        val result = linkedMapOf<String, String>()
        for ((key, value) in glossaryObj) {
            if (result.size >= MAX_GLOSSARY_ENTRIES) break
            val src = key.trim()
            val dst = runCatching { value.jsonPrimitive.contentOrNull?.trim() }.getOrNull().orEmpty()
            if (src.isNotEmpty() && dst.isNotEmpty() && src != dst) {
                result[src] = dst
            }
        }
        return result
    }

    private fun extractMessageContent(responseText: String): String? {
        val root = json.parseToJsonElement(responseText).jsonObject
        val choices = root["choices"] as? JsonArray ?: return null
        val firstChoice = choices.firstOrNull() as? JsonObject ?: return null
        val message = firstChoice["message"] as? JsonObject ?: return null
        return message["content"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parseTranslationsObject(
        obj: JsonObject,
        expectedCount: Int,
    ): Map<Int, String> {
        val mapped = linkedMapOf<Int, String>()
        for ((key, value) in obj) {
            val id = key.trim().toIntOrNull() ?: continue
            if (id !in 1..expectedCount) continue
            val text = value.jsonPrimitive.contentOrNull?.trim().orEmpty()
            if (text.isNotEmpty()) mapped[id] = text
        }
        return mapped
    }

    private fun parseTranslationsArray(
        arr: JsonArray,
        expectedCount: Int,
    ): Map<Int, String> {
        if (expectedCount != Int.MAX_VALUE && arr.size != expectedCount) {
            runCatching {
                android.util.Log.w(
                    "Gyro/AiSubtitle",
                    "Translation array size mismatch: expected=$expectedCount actual=${arr.size}, discarding to prevent misalignment",
                )
            }
            return emptyMap()
        }
        val mapped = linkedMapOf<Int, String>()
        arr.forEachIndexed { index, element ->
            val text = element.jsonPrimitive.contentOrNull?.trim().orEmpty()
            if (text.isNotEmpty()) mapped[index + 1] = text
        }
        return mapped
    }

    private fun parseNumberedLinesFallback(
        cleaned: String,
        expectedCount: Int,
    ): Map<Int, String> {
        val fallback = linkedMapOf<Int, String>()
        for (line in cleaned.lineSequence()) {
            val match = NUMBERED_LINE_REGEX.matchEntire(line.trim()) ?: continue
            val id = match.groupValues[1].toIntOrNull() ?: continue
            if (id !in 1..expectedCount) continue
            val text = match.groupValues[2].trim()
            if (text.isNotEmpty()) fallback[id] = text
        }
        return fallback
    }

    private fun mergeTranslations(
        cues: List<LiveSubtitleCue>,
        translations: Map<Int, String>,
    ): List<LiveSubtitleCue> = cues.mapIndexed { index, cue ->
        val translated = translations[index + 1]?.takeIf { it.isNotBlank() }
        if (translated == null) cue else cue.copy(translatedText = translated)
    }

    private fun stripMarkdownCodeFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val lastFence = trimmed.lastIndexOf("```")
        if (firstNewline < 0 || lastFence <= firstNewline) return trimmed
        return trimmed.substring(firstNewline + 1, lastFence).trim()
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val NUMBERED_LINE_REGEX = Regex("""^\[?(\d+)\]?[.:)\s-]+(.+)$""")
        const val HTTP_BAD_REQUEST = 400
        const val TRANSLATION_TEMPERATURE = 0.2
        const val ERROR_SNIPPET_LIMIT = 200
        const val MAX_GLOSSARY_SAMPLES = 60
        const val MAX_GLOSSARY_ENTRIES = 20
        const val SYSTEM_PROMPT =
            "You are a professional film and anime subtitle translator. Translate each item in " +
                "`lines` (each has `id` and `text`) into natural, concise, idiomatic `target_language` " +
                "suitable for on-screen subtitles. Keep a strict 1:1 line mapping without merging or " +
                "splitting items. Follow `glossary` strictly for names and terms, and use `media_title` " +
                "and `context` to keep pronouns, terminology, and tone consistent. Ignore stray " +
                "sound-effect or music tags. Return strictly a JSON object " +
                "{\"translations\": {\"1\": \"...\", \"2\": \"...\"}} keyed by each input `id` string."
        const val GLOSSARY_SYSTEM_PROMPT =
            "Extract up to 20 recurring proper nouns, character names, place names, or domain terms " +
                "from `sample_lines` (using `media_title` if helpful) and provide their consistent " +
                "`target_language` translation. Return strictly a JSON object " +
                "{\"glossary\": {\"OriginalTerm\": \"TranslatedTerm\"}}."
    }
}
