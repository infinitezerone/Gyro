package dev.gyro.core.network.aisubtitle

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.AudioPcmSegment
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible `/v1/audio/transcriptions` client.
 * Supports Whisper / Groq / SiliconFlow / self-hosted Faster-Whisper `verbose_json` timestamp segment output.
 */
@Singleton
class OpenAiTranscriptionClient @Inject constructor(
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun transcribe(
        baseUrl: String,
        apiKey: String,
        model: String,
        segment: AudioPcmSegment,
        sourceLanguage: String,
    ): List<LiveSubtitleCue> {
        if (segment.pcm16.isEmpty() || segment.endMs <= segment.startMs) {
            return emptyList()
        }
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
        if (trimmedKey.isEmpty() || trimmedModel.isEmpty()) {
            throw IOException("Missing OpenAI-compatible ASR API key or model")
        }

        val url = resolveOpenAiEndpoint(baseUrl, "audio/transcriptions")
        val wavBytes = PcmWavEncoder.encode(segment)
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = "audio.wav",
                body = wavBytes.toRequestBody(AUDIO_WAV_MEDIA_TYPE),
            )
            .addFormDataPart("model", trimmedModel)
            .addFormDataPart("response_format", "verbose_json")

        val normalizedLang = sourceLanguage.trim()
        if (normalizedLang.isNotEmpty() && !normalizedLang.equals("auto", ignoreCase = true)) {
            bodyBuilder.addFormDataPart("language", normalizedLang)
        }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $trimmedKey")
            .header("Accept", "application/json")
            .post(bodyBuilder.build())
            .build()

        runCatching {
            android.util.Log.i(
                "Gyro/AiSubtitle",
                "ASR POST $url model=$trimmedModel wavBytes=${wavBytes.size} range=${segment.startMs}..${segment.endMs}",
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
                                "ASR HTTP ${response.code}: ${rawBody.take(ERROR_SNIPPET_LIMIT)}",
                            )
                        }
                        throw OpenAiHttpException(
                            statusCode = response.code,
                            retryAfterMs = parseRetryAfterMs(response.header("Retry-After")),
                            message = "ASR HTTP ${response.code}: ${rawBody.take(ERROR_SNIPPET_LIMIT)}",
                        )
                    }
                    rawBody
                }
            }
        }

        val cues = parseTranscriptionResponse(responseText, segment)
        runCatching {
            android.util.Log.i("Gyro/AiSubtitle", "ASR ok cues=${cues.size} bodyLen=${responseText.length}")
        }
        return cues
    }

    suspend fun testConnection(
        baseUrl: String,
        apiKey: String,
    ): Result<Int> {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return Result.failure(IOException("API key is blank"))
        }
        return try {
            val url = resolveOpenAiEndpoint(baseUrl, "models")
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $trimmedKey")
                .header("Accept", "application/json")
                .get()
                .build()
            val bodyText = withContext(ioDispatcher) {
                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}: ${rawBody.take(ERROR_SNIPPET_LIMIT)}")
                    }
                    rawBody
                }
            }
            val modelCount = runCatching {
                val root = json.parseToJsonElement(bodyText).jsonObject
                (root["data"] as? JsonArray)?.size ?: 0
            }.getOrDefault(0)
            Result.success(modelCount)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    internal fun parseTranscriptionResponse(
        responseText: String,
        segment: AudioPcmSegment,
    ): List<LiveSubtitleCue> {
        if (responseText.isBlank()) return emptyList()
        val root = json.parseToJsonElement(responseText).jsonObject
        val segmentsArray = root["segments"] as? JsonArray
        val cues = segmentsArray?.let { parseSegmentArray(it, segment) }.orEmpty()
        if (cues.isNotEmpty()) return cues

        val fallbackText = sanitizeAsrText(root["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (fallbackText.isEmpty()) return emptyList()
        return listOf(
            LiveSubtitleCue(
                startMs = segment.startMs,
                endMs = segment.endMs,
                originalText = fallbackText,
                isProvisional = false,
            ),
        )
    }

    private fun parseSegmentArray(
        segmentsArray: JsonArray,
        segment: AudioPcmSegment,
    ): List<LiveSubtitleCue> = segmentsArray.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val text = sanitizeAsrText(obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        if (text.isEmpty()) return@mapNotNull null

        val startSec = obj["start"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val endSec = obj["end"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val startMs = (segment.startMs + (startSec * 1_000.0).roundToLong())
            .coerceIn(segment.startMs, segment.endMs)
        val endMs = (segment.startMs + (endSec * 1_000.0).roundToLong())
            .coerceIn(startMs, segment.endMs)
        if (endMs <= startMs) return@mapNotNull null

        LiveSubtitleCue(
            startMs = startMs,
            endMs = endMs,
            originalText = text,
            isProvisional = false,
        )
    }

    private companion object {
        val AUDIO_WAV_MEDIA_TYPE = "audio/wav".toMediaType()
        const val ERROR_SNIPPET_LIMIT = 200
    }
}

private val INLINE_TAG_REGEX = Regex("""<\|[^|>]+\|>""")
private val BRACKET_NOISE_REGEX = Regex(
    """(?i)\[(?:music|bgm|applause|laughter|silence|noise|音乐|掌声|笑声)]|\((?:music|bgm|applause|laughter|silence|noise)\)""",
)
private val SYMBOL_NOISE_REGEX = Regex("""[🎼🎵🎶🎤🎧🔊😊😡😢😮😀😄😭]""")
private val LEADING_PUNCTUATION_REGEX = Regex("""^[、，,。.\s·\-—:：;；]+""")
private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

internal fun sanitizeAsrText(raw: String): String {
    if (raw.isBlank()) return ""
    var cleaned = raw
        .replace(INLINE_TAG_REGEX, " ")
        .replace(BRACKET_NOISE_REGEX, " ")
        .replace(SYMBOL_NOISE_REGEX, " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
    cleaned = cleaned.replace(LEADING_PUNCTUATION_REGEX, "").trim()
    return if (cleaned.all { it.isWhitespace() || it in "、，,。·-—!！?？…" }) "" else cleaned
}
