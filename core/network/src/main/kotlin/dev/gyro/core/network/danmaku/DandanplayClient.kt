package dev.gyro.core.network.danmaku

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.network.di.BaseHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class DandanEpisodeDto(
    val episodeId: Long = 0L,
    val episodeTitle: String = "",
)

@Serializable
internal data class DandanAnimeDto(
    val animeId: Long = 0L,
    val animeTitle: String = "",
    val episodes: List<DandanEpisodeDto> = emptyList(),
)

@Serializable
internal data class DandanSearchEpisodesResponseDto(
    val hasMore: Boolean = false,
    val animes: List<DandanAnimeDto> = emptyList(),
)

sealed interface DandanSearchOutcome {
    data class Success(val candidates: List<DanmakuEpisodeCandidate>) : DandanSearchOutcome
    data class Error(val message: String, val authRequired: Boolean = false) : DandanSearchOutcome
}

sealed interface DandanCommentsOutcome {
    data class Success(val result: DanmakuParseResult) : DandanCommentsOutcome
    data class Error(val message: String, val authRequired: Boolean = false) : DandanCommentsOutcome
}

/** Dandanplay v2 API HTTP client, derived from the app-wide shared `@BaseHttpClient` connection pool. */
@Singleton
class DandanplayClient @Inject constructor(
    @BaseHttpClient baseClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {
    private val client: OkHttpClient = baseClient.newBuilder().build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun searchEpisodes(
        config: DanmakuConfig,
        animeQuery: String,
        episode: Int? = null,
    ): DandanSearchOutcome = withContext(ioDispatcher) {
        val cleanQuery = animeQuery.trim()
        if (cleanQuery.isEmpty()) {
            return@withContext DandanSearchOutcome.Success(emptyList())
        }
        val endpoint = config.configuredEndpoint
        if (endpoint.isBlank()) {
            return@withContext DandanSearchOutcome.Error("Danmaku service is not configured")
        }
        val baseUrl = "$endpoint$SEARCH_EPISODES_PATH".toHttpUrlOrNull()
            ?: return@withContext DandanSearchOutcome.Error("Invalid danmaku endpoint: $endpoint")

        val url = baseUrl.newBuilder().apply {
            addQueryParameter("anime", cleanQuery)
            if (episode != null && episode > 0) {
                addQueryParameter("episode", episode.toString())
            }
        }.build()

        val request = buildRequest(url.toString(), SEARCH_EPISODES_PATH, config)
        return@withContext when (val http = executeText(request, maxBytes = SEARCH_MAX_BYTES)) {
            is HttpTextResult.Failure -> DandanSearchOutcome.Error(http.message)
            is HttpTextResult.Success -> {
                if (http.status == 401 ||
                    http.status == 403 ||
                    http.body.contains("Missing Authentication Headers", ignoreCase = true)
                ) {
                    DandanSearchOutcome.Error(
                        message = "Authentication required (${http.status})",
                        authRequired = true,
                    )
                } else if (http.status !in 200..299) {
                    DandanSearchOutcome.Error("HTTP ${http.status}")
                } else {
                    val parsed = runCatching {
                        json.decodeFromString<DandanSearchEpisodesResponseDto>(http.body)
                    }.getOrElse { error ->
                        return@withContext DandanSearchOutcome.Error(
                            "Invalid search response: ${error.message ?: "unknown"}",
                        )
                    }
                    val candidates = parsed.animes
                        .filter { it.episodes.isNotEmpty() }
                        .flatMap { anime ->
                            anime.episodes.map { ep ->
                                DanmakuEpisodeCandidate(
                                    animeId = anime.animeId,
                                    animeTitle = anime.animeTitle,
                                    episodeId = ep.episodeId,
                                    episodeTitle = ep.episodeTitle,
                                )
                            }
                        }
                    DandanSearchOutcome.Success(candidates)
                }
            }
        }
    }

    suspend fun fetchComments(
        config: DanmakuConfig,
        episodeId: Long,
    ): DandanCommentsOutcome = withContext(ioDispatcher) {
        if (episodeId <= 0L) {
            return@withContext DandanCommentsOutcome.Error("Invalid episodeId: $episodeId")
        }
        val endpoint = config.configuredEndpoint
        if (endpoint.isBlank()) {
            return@withContext DandanCommentsOutcome.Error("Danmaku service is not configured")
        }
        val path = "$COMMENT_PATH_PREFIX$episodeId"
        val baseUrl = "$endpoint$path".toHttpUrlOrNull()
            ?: return@withContext DandanCommentsOutcome.Error("Invalid danmaku endpoint: $endpoint")

        val url = baseUrl.newBuilder()
            .addQueryParameter("withRelated", "true")
            .build()

        val request = buildRequest(url.toString(), path, config)
        return@withContext when (val http = executeText(request, maxBytes = COMMENT_MAX_BYTES)) {
            is HttpTextResult.Failure -> DandanCommentsOutcome.Error(http.message)
            is HttpTextResult.Success -> {
                if (http.status == 401 ||
                    http.status == 403 ||
                    http.body.contains("Missing Authentication Headers", ignoreCase = true)
                ) {
                    DandanCommentsOutcome.Error(
                        message = "Authentication required (${http.status})",
                        authRequired = true,
                    )
                } else if (http.status !in 200..299) {
                    DandanCommentsOutcome.Error("HTTP ${http.status}")
                } else {
                    DandanCommentsOutcome.Success(DanmakuParser.parseDandanJsonResult(http.body))
                }
            }
        }
    }

    private fun buildRequest(
        url: String,
        signPath: String,
        config: DanmakuConfig,
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")

        val headers = buildAuthHeaders(
            appId = config.appId,
            appSecret = config.appSecret,
            path = signPath,
        )
        for ((k, v) in headers) {
            builder.header(k, v)
        }
        return builder.build()
    }

    private sealed interface HttpTextResult {
        data class Success(val status: Int, val body: String) : HttpTextResult
        data class Failure(val message: String) : HttpTextResult
    }

    private fun executeText(
        request: Request,
        maxBytes: Int,
    ): HttpTextResult {
        return try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body ?: return HttpTextResult.Success(response.code, "")
                val text = rawBody.byteStream().use { input ->
                    val buffer = ByteArray(8192)
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (total < maxBytes) {
                        val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                    out.toString(Charsets.UTF_8.name())
                }
                HttpTextResult.Success(response.code, text)
            }
        } catch (e: IOException) {
            HttpTextResult.Failure(e.message ?: "Network error")
        }
    }

    internal companion object {
        const val SEARCH_EPISODES_PATH = "/api/v2/search/episodes"
        const val COMMENT_PATH_PREFIX = "/api/v2/comment/"
        const val SEARCH_MAX_BYTES = 1 * 1024 * 1024
        const val COMMENT_MAX_BYTES = 8 * 1024 * 1024

        internal fun buildAuthHeaders(
            appId: String,
            appSecret: String,
            path: String,
            timestampSec: Long = System.currentTimeMillis() / 1000L,
        ): Map<String, String> {
            val id = appId.trim()
            val secret = appSecret.trim()
            if (id.isEmpty() || secret.isEmpty()) return emptyMap()
            val ts = timestampSec.toString()
            val payload = "$id$ts$path$secret"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(payload.toByteArray(Charsets.UTF_8))
            val signature = Base64.getEncoder().encodeToString(digest)
            return mapOf(
                "X-AppId" to id,
                "X-Timestamp" to ts,
                "X-Signature" to signature,
            )
        }
    }
}
