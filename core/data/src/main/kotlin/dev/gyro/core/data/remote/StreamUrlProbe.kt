package dev.gyro.core.data.remote

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.network.di.BaseHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface StreamProbeResult {
    data object Ok : StreamProbeResult
    data class NotMediaHtml(val contentType: String) : StreamProbeResult
    data class HttpError(val code: Int) : StreamProbeResult
    data class NetworkError(val message: String?) : StreamProbeResult
}

data class StreamMetadataProbe(
    val contentType: String? = null,
    val contentLengthBytes: Long = -1L,
)

interface StreamUrlProber {
    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): StreamProbeResult

    suspend fun probeMetadata(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): StreamMetadataProbe? = null
}

@Singleton
class DefaultStreamUrlProber @Inject constructor(
    @BaseHttpClient baseHttpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : StreamUrlProber {

    private val probeClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    override suspend fun probe(
        url: String,
        headers: Map<String, String>,
    ): StreamProbeResult = withContext(ioDispatcher) {
        try {
            executeHeadWithRangeFallback(url, headers).use(::classifyResponse)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            StreamProbeResult.NetworkError(e.message)
        } catch (e: IllegalArgumentException) {
            StreamProbeResult.NetworkError(e.message)
        }
    }

    override suspend fun probeMetadata(
        url: String,
        headers: Map<String, String>,
    ): StreamMetadataProbe? = withContext(ioDispatcher) {
        try {
            executeHeadWithRangeFallback(url, headers).use(::extractMetadata)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun executeHeadWithRangeFallback(
        url: String,
        headers: Map<String, String>,
    ): Response {
        val headRequest = buildRequest(url, headers, useGetRangeFallback = false)
        val headResponse = probeClient.newCall(headRequest).awaitResponse()
        return if (headResponse.code in HEAD_FALLBACK_STATUS_CODES) {
            headResponse.close()
            val getRequest = buildRequest(url, headers, useGetRangeFallback = true)
            probeClient.newCall(getRequest).awaitResponse()
        } else {
            headResponse
        }
    }

    private fun extractMetadata(response: Response): StreamMetadataProbe? {
        if (!response.isSuccessful) return null
        val contentType = response.header("Content-Type")
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
        if (contentType == "text/html" || contentType == "application/xhtml+xml") {
            return null
        }
        val totalBytes = parseContentRangeTotal(response.header("Content-Range"))
            ?: response.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            ?: -1L
        if (contentType == null && totalBytes <= 0L) return null
        return StreamMetadataProbe(
            contentType = contentType,
            contentLengthBytes = totalBytes,
        )
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        val totalPart = header?.substringAfter('/', missingDelimiterValue = "")?.trim() ?: return null
        if (totalPart.isEmpty() || totalPart == "*") return null
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        useGetRangeFallback: Boolean,
    ): Request = Request.Builder()
        .url(url.trim())
        .apply {
            headers.forEach { (key, value) ->
                if (key.isNotBlank() && value.isNotBlank()) {
                    header(key.trim(), value.trim())
                }
            }
            if (useGetRangeFallback) {
                get()
                header("Range", "bytes=0-0")
            } else {
                head()
            }
        }
        .build()

    private fun classifyResponse(response: Response): StreamProbeResult {
        if (!response.isSuccessful) {
            return StreamProbeResult.HttpError(response.code)
        }
        val contentType = response.header("Content-Type")
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        return if (contentType == "text/html" || contentType == "application/xhtml+xml") {
            StreamProbeResult.NotMediaHtml(contentType)
        } else {
            StreamProbeResult.Ok
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    private companion object {
        const val PROBE_TIMEOUT_SECONDS = 4L
        const val PROBE_CALL_TIMEOUT_SECONDS = 5L
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_FORBIDDEN = 403
        const val HTTP_METHOD_NOT_ALLOWED = 405
        const val HTTP_NOT_IMPLEMENTED = 501
        val HEAD_FALLBACK_STATUS_CODES = setOf(
            HTTP_BAD_REQUEST,
            HTTP_FORBIDDEN,
            HTTP_METHOD_NOT_ALLOWED,
            HTTP_NOT_IMPLEMENTED,
        )
    }
}
