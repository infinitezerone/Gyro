package dev.gyro.core.network.subtitle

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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Key-free Thunder (Xunlei) subtitle lookup by file CID (`sub.xmp.sandai.net`).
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
        emptyList()

    override suspend fun search(
        query: String,
        apiKey: String,
        fingerprint: VideoFingerprint?,
    ): List<OnlineSubtitleItem> {
        val cid = fingerprint?.thunderCid?.takeIf { it.isNotBlank() } ?: return emptyList()
        return withContext(ioDispatcher) {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
                ?: throw IOException("Invalid base URL: $baseUrl")
            val url = base.newBuilder()
                .addPathSegment("subxl")
                .addPathSegment("$cid.json")
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()

            val bodyText = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Thunder HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }

            parseSearchResponse(bodyText)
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
    ): Boolean = withContext(ioDispatcher) {
        SubtitleDownloadHelper.downloadUrlToFile(httpClient, item.downloadUrl, targetFile, episodeHint)
    }

    internal fun parseSearchResponse(bodyText: String): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return emptyList()
        val sublist = root["sublist"]?.jsonArray ?: return emptyList()

        return sublist.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val surl = obj["surl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!surl.startsWith("http://") && !surl.startsWith("https://")) {
                return@mapIndexedNotNull null
            }

            val scid = obj["scid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifBlank { "thunder_$index" }
            val cleanFileName = cleanThunderName(
                rawName = obj["sname"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                fallbackUrl = surl,
            )
            val ext = cleanFileName.substringAfterLast('.', "").lowercase()
                .takeIf { it.isNotBlank() && it.length <= 5 }
                ?: surl.substringAfterLast('.', "srt").substringBefore('?').lowercase()
                    .ifBlank { "srt" }

            val rawLang = obj["language"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val normalizedLang = normalizeLanguage(rawLang, cleanFileName)
            val rate = obj["rate"]?.jsonPrimitive?.doubleOrNull
                ?: obj["rate"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                ?: 0.0
            val votes = obj["svote"]?.jsonPrimitive?.intOrNull ?: 0
            val score = rate + (votes.coerceAtMost(2000) / 1000.0)

            OnlineSubtitleItem(
                id = scid,
                title = cleanFileName,
                fileName = cleanFileName,
                extension = ext,
                languages = listOfNotNull(normalizedLang),
                downloadUrl = surl,
                sourceName = id.displayName,
                score = score,
                isHashMatch = true,
            )
        }
    }

    private fun cleanThunderName(rawName: String, fallbackUrl: String): String {
        val decoded = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
        val trimmed = decoded.trim()
        val strippedPath = trimmed.substringAfterLast('\\').substringAfterLast('/').trim()
        if (strippedPath.isNotBlank()) return strippedPath
        return fallbackUrl.substringAfterLast('/').substringBefore('?').ifBlank { "subtitle.srt" }
    }

    private fun normalizeLanguage(rawLang: String, fileName: String): String? {
        val lowerName = fileName.lowercase()
        val validRaw = rawLang.takeIf {
            it.isNotBlank() &&
                '\uFFFD' !in it &&
                "未知" !in it
        }
        return when {
            validRaw != null -> validRaw
            lowerName.contains(".chs.") || lowerName.contains(".sc.") -> "简体"
            lowerName.contains(".cht.") || lowerName.contains(".tc.") || lowerName.contains(".big5.") -> "繁体"
            lowerName.contains(".eng.") || lowerName.contains(".en.") -> "English"
            else -> null
        }
    }

    companion object {
        private const val DEFAULT_BASE_URL = "http://sub.xmp.sandai.net:8000"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
