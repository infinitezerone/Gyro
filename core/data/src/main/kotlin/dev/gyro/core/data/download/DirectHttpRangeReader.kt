package dev.gyro.core.data.download

import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * DownloadRangeReader for an arbitrary direct HTTP(S) URL (an M3U entry).
 *
 * It deliberately does not re-resolve the URL: the persisted entry URL is the source of truth.
 * If it expires the request fails and the task can be retried by the user. Each flow step asks
 * for one bounded Range chunk, so the engine still only sees offset/length + byte chunks.
 */
internal class DirectHttpRangeReader(
    private val url: String,
    headers: Map<String, String>,
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
) : DownloadRangeReader {

    private val headers: Map<String, String> = headers.toMap()

    override suspend fun snapshot(): RangeReaderSnapshot = withContext(ioDispatcher) {
        val request = requestBuilder(0L, 0L).build()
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
            RangeReaderSnapshot(totalBytes = total, version = versionOf(response))
        }
    }

    override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
        var position = offset
        var remaining = length
        while (remaining > 0L) {
            currentCoroutineContext().ensureActive()
            val want = minOf(remaining, CHUNK_BYTES)
            val chunk = withContext(ioDispatcher) { fetchRange(position, want) }
            if (chunk.isEmpty()) break
            emit(chunk)
            position += chunk.size
            remaining -= chunk.size
            if (chunk.size < want) break
        }
    }

    private fun requestBuilder(position: Long, want: Long): Request.Builder {
        val end = position + want - 1L
        return Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .header("Range", "bytes=$position-$end")
    }

    private fun fetchRange(position: Long, want: Long): ByteArray {
        client.newCall(requestBuilder(position, want).build()).execute().use { response ->
            val code = response.code
            if (code == 416) return ByteArray(0)
            if (!response.isSuccessful) throw IOException("HTTP $code")
            if (code == 206) {
                val start = parseContentRangeStart(response.header("Content-Range"))
                if (start == null || start != position) {
                    throw IOException("Invalid Content-Range: ${response.header("Content-Range")}")
                }
            }
            val input = response.body?.byteStream() ?: throw IOException("Empty download response body")
            input.use {
                if (code == 200 && position > 0L) skipFully(it, position)
                val buffer = ByteArray(want.toInt())
                var total = 0
                while (total < buffer.size) {
                    val read = it.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                return if (total == 0) ByteArray(0) else buffer.copyOf(total)
            }
        }
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        val discard = ByteArray(minOf(CHUNK_BYTES.toLong(), bytesToSkip).toInt().coerceAtLeast(1))
        var skipped = 0L
        while (skipped < bytesToSkip) {
            val want = bytesToSkip - skipped
            val read = input.read(discard, 0, minOf(want, discard.size.toLong()).toInt())
            if (read < 0) break
            skipped += read
        }
    }

    private fun versionOf(response: okhttp3.Response): String? =
        response.header("ETag")?.takeIf { it.isNotBlank() }
            ?: response.header("Last-Modified")?.takeIf { it.isNotBlank() }

    private companion object {
        const val CHUNK_BYTES = 256L * 1024L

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

