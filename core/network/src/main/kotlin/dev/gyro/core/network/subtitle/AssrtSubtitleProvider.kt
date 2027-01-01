package dev.gyro.core.network.subtitle

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.SubtitleFileTypes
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
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ASSRT (assrt.net) official REST API v1 provider (`https://api.assrt.net/v1`).
 * Requires a user-configured API Token.
 */
@Singleton
class AssrtSubtitleProvider internal constructor(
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

    override val id: OnlineSubtitleSourceId = OnlineSubtitleSourceId.ASSRT
    override val requiresApiKey: Boolean = true

    override suspend fun search(query: String, apiKey: String): List<OnlineSubtitleItem> {
        val cleanedQuery = SubtitleQueryParser.stripVideoExtension(query)
        val trimmedToken = apiKey.trim()
        if (cleanedQuery.isBlank() || trimmedToken.isBlank()) return emptyList()

        return withContext(ioDispatcher) {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
                ?: throw IOException("Invalid base URL: $baseUrl")
            val url = base.newBuilder()
                .addPathSegments("sub/search")
                .addQueryParameter("token", trimmedToken)
                .addQueryParameter("q", cleanedQuery)
                .addQueryParameter("cnt", "15")
                .addQueryParameter("no_muxer", "1")
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()

            val bodyText = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("ASSRT HTTP ${response.code}")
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
    ): Boolean = downloadResult(item, targetFile, apiKey, episodeHint).isSuccess

    override suspend fun downloadResult(
        item: OnlineSubtitleItem,
        targetFile: File,
        apiKey: String,
        episodeHint: Int?,
    ): Result<Unit> = withContext(ioDispatcher) {
        val trimmedToken = apiKey.trim()
        if (trimmedToken.isBlank()) return@withContext Result.failure(IOException("Missing ASSRT Token"))

        val subId = item.downloadUrl.removePrefix(DOWNLOAD_SCHEME_PREFIX).toLongOrNull()
            ?: item.id.toLongOrNull()
            ?: return@withContext Result.failure(IOException("Invalid ASSRT subtitle ID"))

        val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: return@withContext Result.failure(IOException("Invalid base URL"))
        val detailUrl = base.newBuilder()
            .addPathSegments("sub/detail")
            .addQueryParameter("token", trimmedToken)
            .addQueryParameter("id", subId.toString())
            .build()

        val detailBody = try {
            val request = Request.Builder().url(detailUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("ASSRT detail HTTP ${response.code}"))
                }
                response.body?.string().orEmpty()
            }
        } catch (t: Throwable) {
            return@withContext Result.failure(t)
        }

        val directUrl = extractDownloadUrlFromDetail(detailBody, episodeHint)
            ?: return@withContext Result.failure(IOException("No downloadable subtitle file in ASSRT entry"))
        SubtitleArchiveDownloader.downloadUrlToFileResult(httpClient, directUrl, targetFile, episodeHint)
    }

    override suspend fun testConnection(apiKey: String): Result<Unit> = withContext(ioDispatcher) {
        val trimmedToken = apiKey.trim()
        if (trimmedToken.isBlank()) return@withContext Result.failure(IOException("Token is blank"))
        val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
            ?: return@withContext Result.failure(IOException("Invalid base URL"))
        val url = base.newBuilder()
            .addPathSegments("sub/search")
            .addQueryParameter("token", trimmedToken)
            .addQueryParameter("q", "matrix")
            .addQueryParameter("cnt", "1")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("ASSRT HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: throw IOException("Invalid ASSRT response")
                val status = root["status"]?.jsonPrimitive?.intOrNull ?: -1
                if (status != 0) {
                    throw IOException(root["errmsg"]?.jsonPrimitive?.contentOrNull ?: "ASSRT status $status")
                }
            }
        }
    }

    internal fun parseSearchResponse(bodyText: String): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return emptyList()
        val status = root["status"]?.jsonPrimitive?.intOrNull ?: -1
        if (status != 0) {
            val errMsg = root["errmsg"]?.jsonPrimitive?.contentOrNull ?: "ASSRT status $status"
            throw IOException(errMsg)
        }
        val subs = root["sub"]?.jsonObject?.get("subs")?.jsonArray ?: return emptyList()

        return subs.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val subId = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val nativeName = obj["native_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val videoName = obj["videoname"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val title = nativeName ?: videoName ?: "ASSRT #$subId"
            val subtype = obj["subtype"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val ext = subtype.split('/', ',', ' ')
                .map { it.trim().lowercase() }
                .firstOrNull { it in setOf("ass", "ssa", "srt", "vtt") }
                ?: "srt"
            val langDesc = obj["lang"]?.jsonObject?.get("desc")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            val voteScore = obj["vote_score"]?.jsonPrimitive?.doubleOrNull ?: 0.0

            OnlineSubtitleItem(
                id = subId.toString(),
                title = title,
                fileName = "${title.take(40)}.$ext",
                extension = ext,
                languages = listOfNotNull(langDesc),
                downloadUrl = "$DOWNLOAD_SCHEME_PREFIX$subId",
                sourceName = id.displayName,
                score = voteScore,
            )
        }
    }

    internal fun extractDownloadUrlFromDetail(
        bodyText: String,
        episodeHint: Int? = null,
    ): String? {
        if (bodyText.isBlank()) return null
        val root = runCatching { json.parseToJsonElement(bodyText).jsonObject }.getOrNull()
            ?: return null
        if ((root["status"]?.jsonPrimitive?.intOrNull ?: -1) != 0) return null
        val sub = root["sub"]?.jsonObject?.get("subs")?.jsonArray?.firstOrNull()?.jsonObject
            ?: return null

        val fileList = sub["filelist"]?.jsonArray
        if (fileList != null) {
            val validEntries = fileList.mapNotNull { it as? JsonObject }
                .mapNotNull { fileObj ->
                    val name = fileObj["f"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val fileUrl = fileObj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (fileUrl.isNotBlank() && SubtitleFileTypes.isSubtitleFile(name)) {
                        name to fileUrl
                    } else {
                        null
                    }
                }
            if (validEntries.isNotEmpty()) {
                val matched = if (episodeHint != null) {
                    validEntries.firstOrNull { (name, _) ->
                        SubtitleQueryParser.extractEpisodeNumber(name) == episodeHint
                    }
                } else {
                    null
                }
                return (matched ?: validEntries.first()).second
            }
        }

        val topUrl = sub["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val topName = sub["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val isZipArchive = topName.substringAfterLast('.', "").lowercase() == "zip"
        return if (topUrl != null && (SubtitleFileTypes.isSubtitleFile(topName) || isZipArchive)) {
            topUrl
        } else {
            null
        }
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.assrt.net/v1"
        const val DOWNLOAD_SCHEME_PREFIX = "assrt://sub/"
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
