package dev.gyro.core.network.openlist

import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.ClientWriteAbortedException
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.RemoteRangeProbe
import dev.gyro.core.network.UpstreamHttpException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Request

/**
 * OpenList local HTTP Range relay reader: when `/api/fs/get` returns multiple extra request headers
 * (mpv per-file option strings cannot carry multiple headers), this layer injects all of them via OkHttp and forwards Range.
 */
@Singleton
class OpenListRangeReader @Inject constructor(
    private val openListClient: OpenListClient,
    private val clock: GyroClock = GyroClock.System,
) : RemoteRangeReader {

    private data class CachedInfo(
        val info: OpenListClient.OpenListFileInfo,
        val cachedAtMs: Long,
    )

    private val infoCache = ConcurrentHashMap<String, CachedInfo>()

    override fun fileSize(source: RemoteSource, path: String): Long = probe(source, path).sizeBytes

    override fun probe(source: RemoteSource, path: String): RemoteRangeProbe {
        val info = resolveInfo(source, path, forceRefresh = true)
        val request = buildRangeRequest(info, "bytes=0-0")
        openListClient.openDownloadClient(source).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw UpstreamHttpException(response.code, "OpenList size probe failed: HTTP ${response.code}")
            }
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
        val info = resolveInfo(source, path, forceRefresh = false)
        val end = start + length - 1
        val request = buildRangeRequest(info, "bytes=$start-$end")
        val call = openListClient.openDownloadClient(source).newCall(request)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401 || response.code == 403) {
                    infoCache.remove(cacheKey(source.id, path))
                }
                throw UpstreamHttpException(response.code, "OpenList range fetch failed: HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("OpenList range fetch empty body")
            body.byteStream().use { input ->
                if (response.code == 200 && start > 0L) {
                    skipFully(input, start)
                }
                return copyRange(input, output, length, onWriteError = call::cancel)
            }
        }
    }

    private fun resolveInfo(
        source: RemoteSource,
        path: String,
        forceRefresh: Boolean,
    ): OpenListClient.OpenListFileInfo {
        val key = cacheKey(source.id, path)
        val now = clock.nowEpochMs()
        if (!forceRefresh) {
            val cached = infoCache[key]
            if (cached != null && now - cached.cachedAtMs < INFO_TTL_MS) {
                return cached.info
            }
        }
        val fresh = openListClient.getFile(source, path)
        infoCache[key] = CachedInfo(fresh, now)
        return fresh
    }

    private fun buildRangeRequest(
        info: OpenListClient.OpenListFileInfo,
        rangeHeader: String,
    ): Request = Request.Builder()
        .url(info.url)
        .apply {
            info.headers.forEach { (name, value) ->
                header(name, value)
            }
        }
        .header("Range", rangeHeader)
        .build()

    private fun cacheKey(sourceId: String, path: String): String = "$sourceId:$path"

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
        const val INFO_TTL_MS = 60_000L
    }
}
