package dev.gyro.core.network.subtitle

import dev.gyro.core.common.subtitle.SubtitleQueryParser

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.VideoFingerprint
import dev.gyro.core.network.di.BaseHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Key-free Thunder (Xunlei) Oracle subtitle lookup supporting both keyword (`name`) and
 * file fingerprint (`cid`) matching (`https://api-shoulei-ssl.xunlei.com/oracle/subtitle`).
 */
@Singleton
class ThunderSubtitleProvider internal constructor(
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val baseUrl: String,
) : OnlineSubtitleProvider {

    @Inject
    constructor(
        @BaseHttpClient httpClient: OkHttpClient,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
        baseUrl = DEFAULT_BASE_URL,
    )

    override val id: OnlineSubtitleSourceId = OnlineSubtitleSourceId.THUNDER
    override val requiresApiKey: Boolean = false

    override suspend fun search(query: String, apiKey: String): List<OnlineSubtitleItem> =
        search(query, apiKey, fingerprint = null)

    override suspend fun search(
        query: String,
        apiKey: String,
        fingerprint: VideoFingerprint?,
        preferredLanguages: List<String>,
    ): List<OnlineSubtitleItem> {
        val cleanedName = SubtitleQueryParser.stripVideoExtension(query).trim()
        val cid = fingerprint?.thunderCid?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedName.isEmpty() && cid == null) return emptyList()

        return withContext(ioDispatcher) {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
                ?: throw IOException("Invalid base URL: $baseUrl")
            val urlBuilder = base.newBuilder()
                .addPathSegments("oracle/subtitle")
            if (cleanedName.isNotEmpty()) {
                urlBuilder.addQueryParameter("name", cleanedName)
            }
            if (cid != null) {
                urlBuilder.addQueryParameter("cid", cid)
            }

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("Accept", "application/json")
                .get()
                .build()

            val bodyText = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Thunder HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }

            parseSearchResponse(bodyText, requestedCid = cid)
        }
    }

    override suspend fun download(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String,
    ): Boolean = download(item, targetFile, apiKey, episodeHint = null)

    override suspend fun download(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String,
        episodeHint: Int?,
    ): Boolean = downloadResult(item, targetFile, apiKey, episodeHint).isSuccess

    override suspend fun downloadResult(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String,
        episodeHint: Int?,
    ): Result<Unit> = withContext(ioDispatcher) {
        SubtitleArchiveDownloader.downloadUrlToFileResult(httpClient, item.downloadUrl, targetFile, episodeHint)
    }

    internal fun parseSearchResponse(
        bodyText: String,
        requestedCid: String? = null,
    ): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return emptyList()
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: 0
        if (code != 0) return emptyList()
        val data = root["data"]?.jsonArray ?: return emptyList()

        return data.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            parseSubtitleCandidate(obj, index, requestedCid)
        }
    }

    private fun parseSubtitleCandidate(
        obj: JsonObject,
        index: Int,
        requestedCid: String?,
    ): OnlineSubtitleItem? {
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val gcid = obj["gcid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val cid = obj["cid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val itemId = gcid.ifBlank { cid }.ifBlank { "thunder_$index" }

        val rawName = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val cleanFileName = cleanThunderName(rawName = rawName, fallbackUrl = url)
        val simpleName = obj["simple_name"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() && '\uFFFD' !in it }
        val title = simpleName ?: cleanFileName

        val extField = obj["ext"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            ?.takeIf { it.isNotBlank() && it.length <= 5 }
        val fileExt = cleanFileName.substringAfterLast('.', "").lowercase()
            .takeIf { it.isNotBlank() && it.length <= 5 }
        val ext = extField ?: fileExt ?: "srt"

        val jsonLangs = obj["languages"]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { l -> l.isNotEmpty() && '\uFFFD' !in l } }
            .orEmpty()
        val detectedLang = detectLanguageFromName(cleanFileName, title)
        val languages = (jsonLangs + listOfNotNull(detectedLang)).distinct()

        val durationMs = obj["duration"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0L) ?: 0L
        val score = obj["score"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val fpScore = obj["fingerprintf_score"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val isHashMatch = fpScore > 0.0 ||
            (!requestedCid.isNullOrBlank() && cid.equals(requestedCid, ignoreCase = true))

        return OnlineSubtitleItem(
            id = itemId,
            title = title,
            fileName = cleanFileName,
            extension = ext,
            languages = languages,
            downloadUrl = url,
            sourceName = id.displayName,
            durationMs = durationMs,
            score = score,
            isHashMatch = isHashMatch,
        )
    }

    private fun cleanThunderName(rawName: String, fallbackUrl: String): String {
        val decoded = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
        val trimmed = decoded.trim()
        val strippedPath = trimmed.substringAfterLast('\\').substringAfterLast('/').trim()
        if (strippedPath.isNotBlank()) return strippedPath
        return fallbackUrl.substringAfterLast('/').substringBefore('?').ifBlank { "subtitle.srt" }
    }

    private fun detectLanguageFromName(fileName: String, title: String): String? {
        val lower = "$fileName $title".lowercase()
        return when {
            lower.contains("简体") || lower.contains(".chs.") || lower.contains(".sc.") -> "简体"
            lower.contains("繁体") || lower.contains(".cht.") || lower.contains(".tc.") -> "繁体"
            lower.contains(".eng.") || lower.contains(".en.") -> "English"
            else -> null
        }
    }

    companion object {
        private const val DEFAULT_BASE_URL = "https://api-shoulei-ssl.xunlei.com"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
