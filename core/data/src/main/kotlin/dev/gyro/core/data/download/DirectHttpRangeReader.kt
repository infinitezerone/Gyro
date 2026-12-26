package dev.gyro.core.data.download

import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * DownloadRangeReader for an arbitrary direct HTTP(S) URL (an M3U entry).
 *
 * It deliberately does not re-resolve the URL: the persisted entry URL is the source of truth.
 * If it expires the request fails and the task can be retried by the user.
 *
 * Sequential reads use one long-lived GET (with a single `Range: bytes=offset-` only when
 * resuming from a partial file) instead of issuing a new Range request per chunk, so throughput is
 * bounded by the connection rather than by round-trip latency. Chunks are still emitted as
 * bounded byte arrays so pause/cancel stays responsive between reads.
 */
internal class DirectHttpRangeReader(
    private val url: String,
    headers: Map<String, String>,
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
) : DownloadRangeReader {

    private val headers: Map<String, String> = headers.toMap()

    override suspend fun snapshot(): RangeReaderSnapshot = withContext(ioDispatcher) {
        val request = baseRequestBuilder()
            .header("Range", "bytes=0-0")
            .build()
        client.newCall(request).execute().use { response ->
            val code = response.code
            if (code == 416) {
                val total = parseUnsatisfiedTotal(response.header("Content-Range")) ?: -1L
                return@withContext RangeReaderSnapshot(totalBytes = total, version = versionOf(response))
            }
            if (!response.isSuccessful) throw IOException("HTTP $code")
            val total = when (code) {
                206 -> parseContentRangeTotal(response.header("Content-Range")) ?: -1L
                else -> response.body?.contentLength() ?: -1L
            }
            RangeReaderSnapshot(
                totalBytes = total,
                version = versionOf(response),
                suggestedFileName = parseContentDispositionFileName(response.header("Content-Disposition")),
                suggestedExtension = extensionForContentType(response.header("Content-Type")),
                supportsRanges = code == 206,
            )
        }
    }

    override fun read(offset: Long, length: Long): Flow<ByteArray> =
        streamRange(offset, length, bounded = false)

    override fun readBounded(offset: Long, length: Long): Flow<ByteArray> =
        streamRange(offset, length, bounded = true)

    private fun streamRange(offset: Long, length: Long, bounded: Boolean): Flow<ByteArray> = flow {
        if (length <= 0L) return@flow
        val call = client.newCall(baseRequestBuilder().apply {
            if (bounded && length != Long.MAX_VALUE) {
                header("Range", "bytes=$offset-${offset + length - 1}")
            } else if (offset > 0L) {
                header("Range", "bytes=$offset-")
            }
        }.build())
        val cancelRegistration = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            val response = withContext(ioDispatcher) { call.execute() }
            response.use { streamResponse(it, offset, length) }
        } finally {
            cancelRegistration?.dispose()
        }
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<ByteArray>.streamResponse(
        response: Response,
        offset: Long,
        length: Long,
    ) {
        val code = response.code
        if (code == 416) return
        if (!response.isSuccessful) throw IOException("HTTP $code")
        if (code == 206) {
            val start = parseContentRangeStart(response.header("Content-Range"))
            if (start == null || start != offset) {
                throw IOException("Invalid Content-Range: ${response.header("Content-Range")}")
            }
        }
        val input = response.body?.byteStream() ?: throw IOException("Empty download response body")
        input.use {
            // A server that ignores Range returns 200 with the whole file: skip the already
            // downloaded prefix once, then stream continuously from there.
            if (code == 200 && offset > 0L) {
                skipFully(it, offset)
            }
            var remaining = length
            val buffer = ByteArray(STREAM_CHUNK_BYTES)
            while (remaining > 0L) {
                currentCoroutineContext().ensureActive()
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = withContext(ioDispatcher) { it.read(buffer, 0, toRead) }
                if (read < 0) break
                remaining -= read
                emit(buffer.copyOf(read))
            }
        }
    }

    private fun baseRequestBuilder(): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply { headers.forEach { (name, value) -> header(name, value) } }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        val discard = ByteArray(minOf(SKIP_BUFFER_BYTES.toLong(), bytesToSkip).toInt().coerceAtLeast(1))
        var skipped = 0L
        while (skipped < bytesToSkip) {
            val want = bytesToSkip - skipped
            val read = input.read(discard, 0, minOf(want, discard.size.toLong()).toInt())
            if (read < 0) break
            skipped += read
        }
    }

    private fun versionOf(response: Response): String? =
        response.header("ETag")?.takeIf { it.isNotBlank() }
            ?: response.header("Last-Modified")?.takeIf { it.isNotBlank() }

    private companion object {
        const val STREAM_CHUNK_BYTES = 128 * 1024
        const val SKIP_BUFFER_BYTES = 64 * 1024

        fun parseContentRangeTotal(header: String?): Long? =
            header?.substringAfter('/', missingDelimiterValue = "")
                ?.trim()?.toLongOrNull()

        fun parseContentRangeStart(header: String?): Long? {
            val value = header?.trim().orEmpty()
            if (!value.startsWith("bytes ", ignoreCase = true)) return null
            return value.substringAfter(' ').trim().substringBefore('-').toLongOrNull()
        }

        fun parseUnsatisfiedTotal(header: String?): Long? =
            header?.substringAfter('/', missingDelimiterValue = "")?.trim()?.toLongOrNull()
    }
}

private val FILENAME_STAR = Regex("""filename\*\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE)
private val FILENAME = Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE)

/** Extracts the preferred file name from a Content-Disposition header (RFC 5987 `filename*` first). */
internal fun parseContentDispositionFileName(header: String?): String? {
    if (header.isNullOrBlank()) return null
    FILENAME_STAR.find(header)?.groupValues?.get(1)?.let { raw ->
        val decoded = decodeRfc5987(raw)
        if (!decoded.isNullOrBlank()) return decoded
    }
    val match = FILENAME.find(header) ?: return null
    val quoted = match.groupValues[1]
    val plain = match.groupValues[2]
    return quoted.ifBlank { plain }.trim().takeIf { it.isNotBlank() }
}

private fun decodeRfc5987(raw: String): String? {
    val value = raw.trim().trim('"')
    val encoded = value.substringAfter("''", missingDelimiterValue = value)
    return runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
}

/** Maps common video Content-Type values to a file extension without the leading dot. */
internal fun extensionForContentType(header: String?): String? {
    val mime = header?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    return when (mime) {
        "video/mp4", "application/mp4" -> "mp4"
        "video/x-matroska", "video/matroska" -> "mkv"
        "video/webm" -> "webm"
        "video/x-msvideo", "video/avi", "video/msvideo" -> "avi"
        "video/quicktime" -> "mov"
        "video/x-flv", "video/flv" -> "flv"
        "video/mp2t" -> "ts"
        "video/3gpp" -> "3gp"
        "video/x-ms-wmv" -> "wmv"
        "video/mpeg" -> "mpg"
        "video/ogg" -> "ogv"
        else -> null
    }
}
