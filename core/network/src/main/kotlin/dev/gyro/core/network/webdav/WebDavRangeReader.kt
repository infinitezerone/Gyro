package dev.gyro.core.network.webdav

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.ClientWriteAbortedException
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.RemoteRangeProbe
import dev.gyro.core.network.UpstreamHttpException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.Request

/**
 * WebDAV relay reader: maps mpv's Range requests to an HTTP Range GET carrying auth and custom request headers.
 * Used with [RemoteRelayServer] -- mpv only sees 127.0.0.1, and auth plus custom headers are injected in this layer,
 * bypassing escaping limits of mpv per-file option strings.
 *
 * Size probing uses `Range: bytes=0-0` (more compatible than HEAD: some WebDAV servers do not support HEAD).
 */
@Singleton
class WebDavRangeReader @Inject constructor(
    private val davClient: WebDavClient,
    private val clientFactory: WebDavClientFactory,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : RemoteRangeReader {

    override fun fileSize(source: RemoteSource, path: String): Long = probe(source, path).sizeBytes

    override fun probe(source: RemoteSource, path: String): RemoteRangeProbe {
        val httpUrl = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = path,
        )
        val request = Request.Builder()
            .url(httpUrl)
            .header("Range", "bytes=0-0")
            .build()
        clientFactory.create(source).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw UpstreamHttpException(response.code, "WebDAV size probe failed: HTTP ${response.code}")
            }
            // 206: take the total from Content-Range; 200 (server does not support Range): use Content-Length directly.
            val contentRange = response.header("Content-Range")
                ?.substringAfter('/')
                ?.toLongOrNull()
            val size = contentRange ?: response.header("Content-Length")?.toLongOrNull() ?: -1L
            val version = response.header("ETag")?.takeIf { it.isNotBlank() }
                ?: response.header("Last-Modified")?.takeIf { it.isNotBlank() }
            return RemoteRangeProbe(sizeBytes = size, version = version)
        }
    }

    override fun streamRange(
        source: RemoteSource,
        path: String,
        start: Long,
        length: Long,
        output: OutputStream,
    ): Long {
        val httpUrl = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = path,
        )
        val end = start + length - 1
        val request = Request.Builder()
            .url(httpUrl)
            .header("Range", "bytes=$start-$end")
            .build()
        val call = clientFactory.create(source).newCall(request)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw UpstreamHttpException(response.code, "WebDAV range fetch failed: HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("WebDAV range fetch empty body")
            body.byteStream().use { input ->
                // Server does not support Range and returns the full 200: skip start bytes then take length.
                if (response.code == 200 && start > 0L) {
                    skipFully(input, start)
                }
                return copyRange(input, output, length, onWriteError = call::cancel)
            }
        }
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        val discard = ByteArray(minOf(CHUNK_BYTES.toLong(), bytesToSkip).toInt())
        var skipped = 0L
        while (skipped < bytesToSkip) {
            val want = bytesToSkip - skipped
            val n = input.skip(want)
            if (n > 0L) {
                skipped += n
                continue
            }
            val r = input.read(discard, 0, minOf(want, discard.size.toLong()).toInt())
            if (r == -1) break
            skipped += r
        }
    }

    private inline fun copyRange(
        input: InputStream,
        output: OutputStream,
        length: Long,
        onWriteError: () -> Unit,
    ): Long {
        val buffer = ByteArray(CHUNK_BYTES)
        var copied = 0L
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            try {
                output.write(buffer, 0, read)
            } catch (e: IOException) {
                onWriteError()
                throw ClientWriteAbortedException(e)
            }
            copied += read
            remaining -= read
        }
        return copied
    }

    private companion object {
        const val CHUNK_BYTES = 64 * 1024
    }
}
