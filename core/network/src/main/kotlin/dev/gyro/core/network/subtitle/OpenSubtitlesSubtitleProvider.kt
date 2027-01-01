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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OpenSubtitles official REST API v1 provider (`https://api.opensubtitles.com/api/v1`).
 * Requires a user-configured API Key.
 */
@Singleton
class OpenSubtitlesSubtitleProvider internal constructor(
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

    override val id: OnlineSubtitleSourceId = OnlineSubtitleSourceId.OPENSUBTITLES
    override val requiresApiKey: Boolean = true

    override suspend fun search(query: String, apiKey: String): List<OnlineSubtitleItem> =
        search(query, apiKey, fingerprint = null)

    override suspend fun search(
        query: String,
        apiKey: String,
        fingerprint: VideoFingerprint?,
        preferredLanguages: List<String>,
    ): List<OnlineSubtitleItem> {
        val cleanedQuery = SubtitleQueryParser.stripVideoExtension(query)
        val trimmedKey = apiKey.trim()
        val movieHash = fingerprint?.openSubtitlesHash?.takeIf { it.isNotBlank() }
        val fileSize = fingerprint?.fileSizeBytes?.takeIf { it > 0L }
        if ((cleanedQuery.isBlank() && movieHash == null) || trimmedKey.isBlank()) return emptyList()

        return withContext(ioDispatcher) {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
                ?: throw IOException("Invalid base URL: $baseUrl")
            val urlBuilder = base.newBuilder()
                .addPathSegments("subtitles")
            if (cleanedQuery.isNotBlank()) {
                urlBuilder.addQueryParameter("query", cleanedQuery)
            }
            if (movieHash != null && fileSize != null) {
                urlBuilder.addQueryParameter("moviehash", movieHash)
                urlBuilder.addQueryParameter("moviebytesize", fileSize.toString())
            }
            val langParam = toOpenSubtitlesLanguages(preferredLanguages)
            if (langParam.isNotEmpty()) {
                urlBuilder.addQueryParameter("languages", langParam)
            }
            val url = urlBuilder.build()

            val request = Request.Builder()
                .url(url)
                .header("Api-Key", trimmedKey)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            val bodyText = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("OpenSubtitles HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }

            parseSearchResponse(bodyText)
        }
    }

    private fun toOpenSubtitlesLanguages(preferredLanguages: List<String>): String {
        if (preferredLanguages.isEmpty()) return ""
        val mapped = linkedSetOf<String>()
        for (raw in preferredLanguages) {
            when (raw.trim().lowercase()) {
                "zh", "chi", "zho", "chs", "cht", "zh-cn", "zh-tw" -> {
                    mapped += "zh-cn"
                    mapped += "zh-tw"
                }
                "en", "eng" -> mapped += "en"
                "ja", "jpn" -> mapped += "ja"
                "ko", "kor" -> mapped += "ko"
                else -> raw.trim().lowercase().takeIf { it.isNotEmpty() }?.let { mapped += it }
            }
        }
        return mapped.joinToString(",")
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
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) return@withContext Result.failure(IOException("Missing OpenSubtitles API Key"))

        val fileId = item.downloadUrl.removePrefix(DOWNLOAD_SCHEME_PREFIX).toLongOrNull()
            ?: item.id.toLongOrNull()
            ?: return@withContext Result.failure(IOException("Invalid subtitle file ID"))

        val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: return@withContext Result.failure(IOException("Invalid base URL"))
        val downloadEndpoint = base.newBuilder()
            .addPathSegments("download")
            .build()

        val payload = buildJsonObject { put("file_id", fileId) }.toString()
            .toRequestBody("application/json".toMediaType())

        val request = Request.Builder()
            .url(downloadEndpoint)
            .header("Api-Key", trimmedKey)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .post(payload)
            .build()

        val directLink = try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val hint = when (response.code) {
                        401, 403 -> "Invalid OpenSubtitles API Key (HTTP ${response.code})"
                        406, 429 -> "OpenSubtitles daily download quota exceeded (HTTP ${response.code})"
                        else -> "OpenSubtitles HTTP ${response.code}"
                    }
                    return@withContext Result.failure(IOException(hint))
                }
                val body = response.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                obj["link"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        } catch (t: Throwable) {
            return@withContext Result.failure(t)
        }

        if (directLink.isBlank()) {
            return@withContext Result.failure(IOException("OpenSubtitles returned an empty download link"))
        }
        SubtitleArchiveDownloader.downloadUrlToFileResult(httpClient, directLink, targetFile, episodeHint)
    }

    override suspend fun testConnection(apiKey: String): Result<Unit> = withContext(ioDispatcher) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) return@withContext Result.failure(IOException("API Key is blank"))
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: return@withContext Result.failure(IOException("Invalid base URL"))
        val url = base.newBuilder()
            .addPathSegments("subtitles")
            .addQueryParameter("query", "matrix")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Api-Key", trimmedKey)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("OpenSubtitles HTTP ${response.code}")
                }
            }
        }
    }

    internal fun parseSearchResponse(bodyText: String): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return emptyList()
        val data = root["data"]?.jsonArray ?: return emptyList()

        return data.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val attrs = obj["attributes"]?.jsonObject ?: return@mapNotNull null
            val files = attrs["files"]?.jsonArray ?: return@mapNotNull null
            val firstFile = files.firstOrNull()?.jsonObject ?: return@mapNotNull null
            val fileId = firstFile["file_id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val fileName = firstFile["file_name"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: "subtitle_$fileId.srt"
            val ext = fileName.substringAfterLast('.', "srt").lowercase().ifBlank { "srt" }
            val release = attrs["release"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: fileName
            val lang = attrs["language"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            val ratings = attrs["ratings"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val downloadCount = attrs["download_count"]?.jsonPrimitive?.intOrNull ?: 0
            val hashMatch = attrs["moviehash_match"]?.jsonPrimitive?.booleanOrNull == true
            val score = ratings + (downloadCount.coerceAtMost(1000) / 1000.0)

            OnlineSubtitleItem(
                id = fileId.toString(),
                title = release,
                fileName = fileName,
                extension = ext,
                languages = listOfNotNull(lang),
                downloadUrl = "$DOWNLOAD_SCHEME_PREFIX$fileId",
                sourceName = id.displayName,
                score = score,
                isHashMatch = hashMatch,
            )
        }
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.opensubtitles.com/api/v1"
        const val USER_AGENT = "GyroPlayer v1.0"
        const val DOWNLOAD_SCHEME_PREFIX = "opensubtitles://file/"
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
