package dev.gyro.core.network.aisubtitle

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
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
 * OpenAI 兼容 `/v1/chat/completions` 上下文翻译客户端。
 * 传入最近几条已定稿台词作为上下文窗口，保证人称、术语与语气连贯。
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
        )
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $trimmedKey")
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            android.util.Log.i(
                "Gyro/AiSubtitle",
                "Translation POST $url model=$trimmedModel lines=${cues.size} ctx=${contextHistory.size}",
            )
        }
        val responseText = executeOpenAiWithRetry {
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

        return mergeTranslations(cues, parseTranslationResponse(responseText))
    }

    internal fun buildRequestPayload(
        model: String,
        cues: List<LiveSubtitleCue>,
        contextHistory: List<LiveSubtitleCue>,
        targetLanguage: String,
    ): String {
        val userPayload = buildJsonObject {
            put("target_language", targetLanguage)
            putJsonArray("context") {
                contextHistory.forEach { item ->
                    addJsonObject {
                        put("original", item.originalText)
                        item.translatedText?.takeIf { it.isNotBlank() }?.let { put("translated", it) }
                    }
                }
            }
            putJsonArray("lines") {
                cues.forEach { cue -> add(cue.originalText) }
            }
        }.toString()

        return buildJsonObject {
            put("model", model)
            put("temperature", TRANSLATION_TEMPERATURE)
            putJsonObject("response_format") {
                put("type", "json_object")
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

    internal fun parseTranslationResponse(responseText: String): List<String> {
        if (responseText.isBlank()) return emptyList()
        val root = json.parseToJsonElement(responseText).jsonObject
        val choices = root["choices"] as? JsonArray ?: return emptyList()
        val firstChoice = choices.firstOrNull() as? JsonObject ?: return emptyList()
        val message = firstChoice["message"] as? JsonObject ?: return emptyList()
        val content = message["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (content.isEmpty()) return emptyList()

        val cleaned = stripMarkdownCodeFence(content)
        val contentJson = runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
            ?: return emptyList()
        val translations = contentJson["translations"] as? JsonArray ?: return emptyList()
        return translations.map { element ->
            element.jsonPrimitive.contentOrNull?.trim().orEmpty()
        }
    }

    private fun mergeTranslations(
        cues: List<LiveSubtitleCue>,
        translations: List<String>,
    ): List<LiveSubtitleCue> = cues.mapIndexed { index, cue ->
        val translated = translations.getOrNull(index)?.takeIf { it.isNotBlank() }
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
        const val TRANSLATION_TEMPERATURE = 0.2
        const val ERROR_SNIPPET_LIMIT = 200
        const val SYSTEM_PROMPT =
            "You are a professional film and anime subtitle translator. Translate each spoken line in " +
                "`lines` into natural, concise, idiomatic `target_language` suitable for on-screen subtitles. " +
                "Use `context` only to keep character pronouns, terminology, and tone consistent. " +
                "Ignore or omit any stray sound-effect markers or music tags if present. " +
                "Return strictly a JSON object {\"translations\": [\"...\"]} with the exact same " +
                "number of items and order as `lines`."
    }
}
