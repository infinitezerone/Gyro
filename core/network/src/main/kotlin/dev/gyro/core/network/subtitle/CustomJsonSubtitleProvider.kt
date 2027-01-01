package dev.gyro.core.network.subtitle

import dev.gyro.core.common.subtitle.SubtitleQueryParser

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.network.di.BaseHttpClient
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generic HTTP JSON provider for user-configured custom online subtitle sources.
 */
@Singleton
class CustomJsonSubtitleProvider @Inject constructor(
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    suspend fun search(source: CustomOnlineSubtitleSource, query: String): List<OnlineSubtitleItem> {
        val cleanedQuery = SubtitleQueryParser.stripVideoExtension(query)
        val template = source.searchUrlTemplate.trim()
        if (cleanedQuery.isBlank() || template.isBlank()) return emptyList()

        return withContext(ioDispatcher) {
            val encodedQuery = URLEncoder.encode(cleanedQuery, Charsets.UTF_8.name())
            val resolvedUrl = if (template.contains(QUERY_PLACEHOLDER)) {
                template.replace(QUERY_PLACEHOLDER, encodedQuery)
            } else {
                val base = template.toHttpUrlOrNull() ?: throw IOException("Invalid URL: $template")
                base.newBuilder().addQueryParameter("q", cleanedQuery).build().toString()
            }

            val httpUrl = resolvedUrl.toHttpUrlOrNull() ?: throw IOException("Invalid URL: $resolvedUrl")
            if (httpUrl.scheme != "http" && httpUrl.scheme != "https") {
                throw IOException("Unsupported URL scheme")
            }

            val reqBuilder = Request.Builder()
                .url(httpUrl)
                .header("Accept", "application/json")
                .get()

            val apiKey = source.apiKey.trim()
            if (apiKey.isNotEmpty()) {
                reqBuilder
                    .header("Authorization", "Bearer $apiKey")
                    .header("X-Api-Key", apiKey)
            }

            val bodyText = httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("${source.name} HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }

            parseResponse(bodyText, source.name)
        }
    }

    suspend fun download(
        item: OnlineSubtitleItem,
        targetFile: File,
        episodeHint: Int? = null,
    ): Boolean =
        withContext(ioDispatcher) {
            SubtitleArchiveDownloader.downloadUrlToFile(httpClient, item.downloadUrl, targetFile, episodeHint)
        }

    internal fun parseResponse(bodyText: String, sourceName: String): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val element = runCatching { json.parseToJsonElement(bodyText) }.getOrNull() ?: return emptyList()
        val array: JsonArray = when (element) {
            is JsonArray -> element
            is JsonObject -> {
                element["data"] as? JsonArray
                    ?: element["results"] as? JsonArray
                    ?: element["items"] as? JsonArray
                    ?: element["subtitles"] as? JsonArray
                    ?: return emptyList()
            }
            else -> return emptyList()
        }

        return array.mapIndexedNotNull { index, entry ->
            val obj = entry as? JsonObject ?: return@mapIndexedNotNull null
            val downloadUrl = firstString(obj, "download_url", "downloadUrl", "url", "link")
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: return@mapIndexedNotNull null
            val title = firstString(obj, "title", "name", "release", "file_name", "fileName")
                ?: "Subtitle #${index + 1}"
            val fileName = firstString(obj, "file_name", "fileName", "filename") ?: title
            val ext = firstString(obj, "ext", "extension", "format")
                ?.lowercase()
                ?.removePrefix(".")
                ?.ifBlank { null }
                ?: fileName.substringAfterLast('.', "srt").lowercase().ifBlank { "srt" }
            val lang = firstString(obj, "lang", "language", "locale")
            val score = obj["score"]?.jsonPrimitive?.doubleOrNull
                ?: obj["rating"]?.jsonPrimitive?.doubleOrNull
                ?: 0.0
            val id = firstString(obj, "id") ?: "${sourceName}_${downloadUrl.hashCode()}"

            OnlineSubtitleItem(
                id = id,
                title = title,
                fileName = if (fileName.contains('.')) fileName else "$fileName.$ext",
                extension = ext,
                languages = listOfNotNull(lang),
                downloadUrl = downloadUrl,
                sourceName = sourceName,
                score = score,
            )
        }
    }

    private fun firstString(obj: JsonObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }

    private companion object {
        const val QUERY_PLACEHOLDER = "{query}"
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
