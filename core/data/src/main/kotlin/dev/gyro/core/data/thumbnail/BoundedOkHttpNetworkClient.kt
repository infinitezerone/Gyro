package dev.gyro.core.data.thumbnail

import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer

internal const val MAX_REMOTE_IMAGE_BYTES: Long = 8L * 1024L * 1024L

/**
 * Coil [NetworkClient] used exclusively by [RemoteThumbnailLoader].
 *
 * Unlike Coil's stock network fetcher, this client refuses non-image responses up front and caps
 * the response body at [maxBytes]. A remote video stream accidentally routed here therefore fails
 * after the headers (or after at most [maxBytes]) instead of being downloaded in full.
 */
internal class BoundedOkHttpNetworkClient(
    private val callFactory: Call.Factory,
    private val maxBytes: Long = MAX_REMOTE_IMAGE_BYTES,
) : NetworkClient {

    override suspend fun <T> executeRequest(
        request: NetworkRequest,
        block: suspend (response: NetworkResponse) -> T,
    ): T {
        if (!request.method.equals("GET", ignoreCase = true)) {
            throw IOException("Unsupported remote image method: ${request.method}")
        }
        val okRequest = Request.Builder()
            .url(request.url)
            .apply {
                request.headers.asMap().forEach { (name, values) ->
                    values.forEach { value -> addHeader(name, value) }
                }
            }
            .get()
            .build()

        return callFactory.newCall(okRequest).await().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val contentType = response.header("Content-Type")
            val contentLength = response.body?.contentLength() ?: -1L
            remoteImageRejectionReason(contentType, contentLength, maxBytes)?.let { reason ->
                throw IOException(reason)
            }
            val body = response.body ?: throw IOException("Empty remote image body")
            val networkResponse = NetworkResponse(
                code = response.code,
                requestMillis = response.sentRequestAtMillis,
                responseMillis = response.receivedResponseAtMillis,
                headers = response.headers.toNetworkHeaders(),
                body = NetworkResponseBody(BoundedImageSource(body.source(), maxBytes).buffer()),
                delegate = response,
            )
            block(networkResponse)
        }
    }
}

/**
 * Pure policy check so the rejection rules are unit-testable without HTTP:
 * - Only image-ish content types are accepted (image subtypes, `application/octet-stream`, or missing).
 * - A declared Content-Length above [maxBytes] is rejected before reading any body byte.
 */
internal fun remoteImageRejectionReason(
    contentType: String?,
    contentLength: Long,
    maxBytes: Long,
): String? {
    val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val allowedMime = mime.isEmpty() || mime.startsWith("image/") || mime == "application/octet-stream"
    if (!allowedMime) return "Refusing non-image response: $mime"
    if (contentLength > maxBytes) {
        return "Remote image too large: $contentLength bytes (max $maxBytes)"
    }
    return null
}

private class BoundedImageSource(
    private val delegate: Source,
    private val maxBytes: Long,
) : Source {
    private var totalBytes = 0L

    override fun read(sink: Buffer, byteCount: Long): Long {
        val remaining = maxBytes - totalBytes
        val toRead = if (remaining <= 0L) 1L else minOf(byteCount, remaining + 1L)
        val read = delegate.read(sink, toRead)
        if (read == -1L) return -1L
        totalBytes += read
        if (totalBytes > maxBytes) throw IOException("Remote image exceeded $maxBytes bytes")
        return read
    }

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() = delegate.close()
}

private fun Headers.toNetworkHeaders(): NetworkHeaders =
    NetworkHeaders.Builder().apply {
        forEach { (name, value) -> add(name, value) }
    }.build()

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    val callback = object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                runCatching { response.close() }
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (call.isCanceled()) return
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }
    }
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(callback)
}
