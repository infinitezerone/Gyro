package dev.gyro.core.network.subtitle

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.SubtitleFileTypes
import dev.gyro.core.network.di.BaseHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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

    override val name: String = SOURCE_NAME

    override suspend fun search(query: String): List<OnlineSubtitleItem> {
        val cleanedQuery = stripVideoExtension(query.trim())
        if (cleanedQuery.isBlank()) return emptyList()

        return withContext(ioDispatcher) {
            val base = baseUrl.trimEnd('/').toHttpUrlOrNull()
                ?: throw IOException("Invalid base URL: $baseUrl")
            val url = base.newBuilder()
                .addPathSegments("oracle/subtitle")
                .addQueryParameter("name", cleanedQuery)
                .build()

            val request = Request.Builder()
                .url(url)
                .get()
                .build()

            val bodyText = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }

            parseSearchResponse(bodyText)
        }
    }

    override suspend fun download(item: OnlineSubtitleItem, targetFile: File): Boolean =
        withContext(ioDispatcher) {
            val url = item.downloadUrl.trim().toHttpUrlOrNull()
                ?: return@withContext false
            if (url.scheme != "http" && url.scheme != "https") {
                return@withContext false
            }

            val parent = targetFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return@withContext false
            }

            val tempFile = File(parent ?: targetFile.absoluteFile.parentFile, "${targetFile.name}.part")
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        tempFile.delete()
                        return@withContext false
                    }
                    val body = response.body ?: run {
                        tempFile.delete()
                        return@withContext false
                    }
                    val contentLength = body.contentLength()
                    if (contentLength > MAX_SUBTITLE_BYTES) {
                        tempFile.delete()
                        return@withContext false
                    }

                    var totalRead = 0L
                    body.byteStream().use { input ->
                        tempFile.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                totalRead += read
                                if (totalRead > MAX_SUBTITLE_BYTES) {
                                    tempFile.delete()
                                    return@withContext false
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }

                    if (totalRead <= 0L) {
                        tempFile.delete()
                        return@withContext false
                    }
                }

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                true
            } catch (e: CancellationException) {
                tempFile.delete()
                throw e
            } catch (_: Throwable) {
                tempFile.delete()
                false
            }
        }

    internal fun parseSearchResponse(bodyText: String): List<OnlineSubtitleItem> {
        if (bodyText.isBlank()) return emptyList()
        val root = JSON.parseToJsonElement(bodyText).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            throw IOException("Thunder API error code=$code")
        }
        val data = root["data"]?.jsonArray ?: return emptyList()

        val seenUrls = HashSet<String>(data.size)
        return buildList(data.size) {
            for (element in data) {
                val obj = element.jsonObject
                val rawUrl = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (!rawUrl.startsWith("http://", ignoreCase = true) &&
                    !rawUrl.startsWith("https://", ignoreCase = true)
                ) {
                    continue
                }
                if (!seenUrls.add(rawUrl)) continue

                val rawExt = obj["ext"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase().orEmpty()
                val ext = rawExt.ifBlank {
                    rawUrl.substringAfterLast('.', "").substringBefore('?').lowercase()
                }
                if (ext.isBlank() || !SubtitleFileTypes.isSubtitleFile("a.$ext")) {
                    continue
                }

                val cid = obj["cid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val gcid = obj["gcid"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val simpleName = obj["simple_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val duration = obj["duration"]?.jsonPrimitive?.longOrNull ?: 0L
                val score = obj["score"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                val languages = obj["languages"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
                    .orEmpty()

                val id = cid.ifBlank { gcid.ifBlank { rawUrl } }
                val title = simpleName.ifBlank { name }.ifBlank { id }
                val fileName = name.ifBlank { "$id.$ext" }

                add(
                    OnlineSubtitleItem(
                        id = id,
                        title = title,
                        fileName = fileName,
                        extension = ext,
                        languages = languages,
                        downloadUrl = rawUrl,
                        sourceName = SOURCE_NAME,
                        durationMs = duration,
                        score = score,
                    )
                )
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api-shoulei-ssl.xunlei.com"
        const val MAX_SUBTITLE_BYTES = 20L * 1024L * 1024L
        const val SOURCE_NAME = "Thunder"

        private val JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val VIDEO_EXTENSIONS = setOf(
            "mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "rmvb", "m4v", "3gp"
        )

        internal fun stripVideoExtension(query: String): String {
            val dot = query.lastIndexOf('.')
            if (dot <= 0) return query
            val ext = query.substring(dot + 1).lowercase()
            return if (ext in VIDEO_EXTENSIONS) query.substring(0, dot).trim() else query
        }
    }
}
