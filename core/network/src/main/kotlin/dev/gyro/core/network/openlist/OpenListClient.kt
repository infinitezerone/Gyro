package dev.gyro.core.network.openlist

import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.applyTrustAllTlsIfNeeded
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenList / Alist v3 REST API client.
 *
 * - Uses `/api/auth/login` to obtain and cache a JWT token per source credentials (auto-refreshes and re-logs once on business code 401);
 * - `/api/fs/list` returns directory entries and cloud `thumb` cover URLs;
 * - `/api/fs/get` returns the real playback direct link `raw_url` (falling back to `/d/<path>?sign=<sign>` when empty) and optional request headers.
 */
@Singleton
class OpenListClient @Inject constructor(
    @BaseHttpClient private val base: OkHttpClient,
) {

    data class OpenListFileInfo(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private data class TokenKey(
        val sourceId: String,
        val host: String,
        val port: Int,
        val useTls: Boolean,
        val username: String,
        val password: String,
    )

    private data class TlsKey(
        val useTls: Boolean,
        val allowSelfSignedTls: Boolean,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val tokenCache = ConcurrentHashMap<TokenKey, String>()
    private val clientLock = Any()
    private val clientCache = HashMap<TlsKey, OkHttpClient>()

    fun buildApiBaseUrl(source: RemoteSource): String {
        val scheme = if (source.useTls) "https" else "http"
        return "$scheme://${source.host}:${source.port}"
    }

    fun openDownloadClient(source: RemoteSource): OkHttpClient {
        val key = TlsKey(useTls = source.useTls, allowSelfSignedTls = source.allowSelfSignedTls)
        synchronized(clientLock) {
            clientCache[key]?.let { return it }
            val built = base.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .applyTrustAllTlsIfNeeded(source)
                .build()
            clientCache[key] = built
            return built
        }
    }

    fun invalidateSource(sourceId: String) {
        tokenCache.keys.removeIf { it.sourceId == sourceId }
    }

    /** One page of directory results; [total] is the server-provided total count (may be null). */
    data class OpenListPage(val entries: List<RemoteFileEntry>, val total: Int?)

    fun testConnection(source: RemoteSource) {
        list(source, "")
    }

    fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        fetchPage(source, path, page = 1, perPage = 0).entries

    /** Server-side paging; [offset] must be a multiple of [limit], from which the page number is derived. */
    fun listPage(source: RemoteSource, path: String, offset: Int, limit: Int): OpenListPage =
        fetchPage(source, path, page = offset / limit + 1, perPage = limit)

    private fun fetchPage(
        source: RemoteSource,
        path: String,
        page: Int,
        perPage: Int,
    ): OpenListPage {
        val apiBase = buildApiBaseUrl(source)
        val effectivePath = joinApiPath(source.basePath, path)
        val payload = buildJsonObject {
            put("path", effectivePath)
            put("password", "")
            put("page", page)
            put("per_page", perPage)
            put("refresh", false)
        }.toString()
        val responseBody = executeAuthedPost(source, "$apiBase/api/fs/list", payload)
        val root = json.parseToJsonElement(responseBody).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: 0
        val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (code != 200) {
            throw IOException(message.ifBlank { "OpenList list failed (code $code)" })
        }
        val dataObj = root["data"] as? JsonObject
        val contentArr = dataObj?.get("content") as? JsonArray ?: return OpenListPage(emptyList(), null)
        val entries = contentArr.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val isDir = item["is_dir"]?.jsonPrimitive?.booleanOrNull ?: false
            val size = item["size"]?.jsonPrimitive?.longOrNull ?: 0L
            val modified = item["modified"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val rawThumb = item["thumb"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val resolvedThumb = when {
                rawThumb.isEmpty() -> null
                rawThumb.startsWith("/") -> "$apiBase$rawThumb"
                else -> rawThumb
            }
            RemoteFileEntry(
                name = name,
                path = joinRelativePath(path, name),
                isDirectory = isDir,
                sizeBytes = size,
                lastModifiedMs = parseModifiedMs(modified),
                thumbnailUrl = resolvedThumb,
            )
        }
        return OpenListPage(entries, dataObj.get("total")?.jsonPrimitive?.intOrNull)
    }

    fun getFile(source: RemoteSource, path: String): OpenListFileInfo {
        val apiBase = buildApiBaseUrl(source)
        val effectivePath = joinApiPath(source.basePath, path)
        val payload = buildJsonObject {
            put("path", effectivePath)
            put("password", "")
        }.toString()
        val responseBody = executeAuthedPost(source, "$apiBase/api/fs/get", payload)
        val root = json.parseToJsonElement(responseBody).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: 0
        val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (code != 200) {
            throw IOException(message.ifBlank { "OpenList get failed (code $code)" })
        }
        val data = root["data"] as? JsonObject ?: throw IOException("OpenList returned empty file info")
        val rawUrl = data["raw_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val sign = data["sign"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val targetUrl = rawUrl.ifBlank {
            val encodedPath = encodePathSegments(effectivePath)
            val baseDownload = "$apiBase/d$encodedPath"
            if (sign.isNotBlank()) {
                val encodedSign = URLEncoder.encode(sign, Charsets.UTF_8.name())
                "$baseDownload?sign=$encodedSign"
            } else {
                baseDownload
            }
        }
        return OpenListFileInfo(
            url = targetUrl,
            headers = parseHeaders(data["header"]),
        )
    }

    private fun executeAuthedPost(source: RemoteSource, url: String, jsonBody: String): String {
        val client = openDownloadClient(source)
        val needsAuth = !source.isAnonymous && source.username.isNotBlank()
        var token = if (needsAuth) getOrLoginToken(source, client) else null

        repeat(2) { attempt ->
            val reqBuilder = Request.Builder()
                .url(url)
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            if (!token.isNullOrBlank()) {
                reqBuilder.header("Authorization", token)
            }
            val raw = client.newCall(reqBuilder.build()).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (resp.code == 401 && needsAuth && attempt == 0) {
                        invalidateToken(source)
                        token = login(source, client)
                        return@use null
                    }
                    throw IOException("OpenList HTTP ${resp.code}: ${bodyStr.take(200)}")
                }
                bodyStr
            }
            if (raw == null) return@repeat

            val envelopeCode = runCatching {
                json.parseToJsonElement(raw).jsonObject["code"]?.jsonPrimitive?.intOrNull
            }.getOrNull()
            if (envelopeCode == 401 && needsAuth && attempt == 0) {
                invalidateToken(source)
                token = login(source, client)
                return@repeat
            }
            return raw
        }
        throw IOException("OpenList authentication failed")
    }

    private fun getOrLoginToken(source: RemoteSource, client: OkHttpClient): String {
        val key = tokenKey(source)
        tokenCache[key]?.let { return it }
        return login(source, client)
    }

    private fun invalidateToken(source: RemoteSource) {
        tokenCache.remove(tokenKey(source))
    }

    private fun login(source: RemoteSource, client: OkHttpClient): String {
        val apiBase = buildApiBaseUrl(source)
        val payload = buildJsonObject {
            put("username", source.username)
            put("password", source.password)
        }.toString()
        val request = Request.Builder()
            .url("$apiBase/api/auth/login")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val bodyStr = client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("OpenList login HTTP ${resp.code}")
            }
            text
        }
        val root = json.parseToJsonElement(bodyStr).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: 0
        val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val token = (root["data"] as? JsonObject)?.get("token")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (code != 200 || token.isBlank()) {
            throw IOException(message.ifBlank { "OpenList login failed (code $code)" })
        }
        tokenCache[tokenKey(source)] = token
        return token
    }

    private fun tokenKey(source: RemoteSource) = TokenKey(
        sourceId = source.id,
        host = source.host,
        port = source.port,
        useTls = source.useTls,
        username = source.username,
        password = source.password,
    )

    private fun joinApiPath(basePath: String, subPath: String): String {
        val baseClean = basePath.trim().trim('/')
        val subClean = subPath.trim().trim('/')
        return when {
            baseClean.isEmpty() && subClean.isEmpty() -> "/"
            baseClean.isEmpty() -> "/$subClean"
            subClean.isEmpty() -> "/$baseClean"
            else -> "/$baseClean/$subClean"
        }
    }

    private fun joinRelativePath(parent: String, name: String): String =
        if (parent.isBlank()) "/$name" else "${parent.trimEnd('/')}/$name"

    private fun encodePathSegments(path: String): String {
        val clean = path.trim('/')
        if (clean.isEmpty()) return ""
        return clean.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/", prefix = "/") { segment ->
                URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
            }
    }

    private fun parseModifiedMs(modified: String): Long {
        if (modified.isBlank()) return 0L
        return runCatching { Instant.parse(modified).toEpochMilli() }.getOrDefault(0L)
    }

    private fun parseHeaders(element: JsonElement?): Map<String, String> {
        val obj = element as? JsonObject ?: return emptyMap()
        val result = LinkedHashMap<String, String>(obj.size)
        for ((key, value) in obj) {
            val str = when (value) {
                is JsonPrimitive -> value.contentOrNull
                is JsonArray -> (value.firstOrNull() as? JsonPrimitive)?.contentOrNull
                else -> null
            }
            if (!str.isNullOrBlank()) {
                result[key] = str
            }
        }
        return result
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
