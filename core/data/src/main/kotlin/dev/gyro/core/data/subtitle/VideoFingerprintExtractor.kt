package dev.gyro.core.data.subtitle

import android.content.Context
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.subtitle.VideoFingerprintHasher
import dev.gyro.core.model.VideoFingerprint
import dev.gyro.core.network.di.BaseHttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Extracts lightweight head/tail/middle video fingerprints ([VideoFingerprint]) for
 * local files (`file://`), Storage Access Framework / MediaStore URIs (`content://`),
 * and Range-capable HTTP/WebDAV URLs (`http://`, `https://`).
 */
@Singleton
class VideoFingerprintExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    @BaseHttpClient baseHttpClient: OkHttpClient,
) {
    private val rangeClient = baseHttpClient.newBuilder()
        .connectTimeout(RANGE_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(RANGE_TIMEOUT_SEC, TimeUnit.SECONDS)
        .build()

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, CacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    suspend fun extract(
        uriString: String,
        httpHeadersRaw: String? = null,
    ): VideoFingerprint? {
        val trimmed = uriString.trim()
        if (trimmed.isBlank()) return null
        val headerKey = httpHeadersRaw?.trim().orEmpty()
        val cacheKey = if (headerKey.isEmpty()) trimmed else "$trimmed|${headerKey.hashCode()}"

        synchronized(cacheLock) {
            cache[cacheKey]?.let { return it.fingerprint }
        }

        val computed = withContext(ioDispatcher) {
            runCatching { computeForUri(trimmed, headerKey) }.getOrNull()
        }

        synchronized(cacheLock) {
            cache[cacheKey] = CacheEntry(computed)
        }
        return computed
    }

    private fun computeForUri(uriString: String, httpHeadersRaw: String): VideoFingerprint? {
        val parsed = uriString.toUri()
        val scheme = parsed.scheme?.lowercase()
        return when {
            scheme == null || scheme == "file" -> {
                val path = parsed.path ?: uriString
                val file = File(path)
                if (!file.isFile || file.length() <= 0L) return null
                RandomAccessFile(file, "r").use { raf ->
                    VideoFingerprintHasher.computeFingerprint(
                        VideoFingerprintHasher.FileChannelReader(raf.channel, file.length()),
                    )?.toModel()
                }
            }

            scheme == "content" -> {
                context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { afd ->
                    val len = afd.length.takeIf { it > 0L }
                    FileInputStream(afd.fileDescriptor).use { fis ->
                        val channel = fis.channel
                        val effectiveSize = len ?: runCatching { channel.size() }.getOrDefault(-1L)
                        if (effectiveSize <= 0L) return@use null
                        VideoFingerprintHasher.computeFingerprint(
                            VideoFingerprintHasher.FileChannelReader(channel, effectiveSize),
                        )?.toModel()
                    }
                }
            }

            scheme == "http" || scheme == "https" -> computeForHttp(uriString, parseHttpHeaders(httpHeadersRaw))
            else -> null
        }
    }

    private fun parseHttpHeaders(raw: String): List<Pair<String, String>> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) return@mapNotNull null
                val k = line.substring(0, colon).trim()
                val v = line.substring(colon + 1).trim()
                if (k.isEmpty() || v.isEmpty()) null else k to v
            }
            .toList()
    }

    private fun computeForHttp(
        url: String,
        headers: List<Pair<String, String>>,
    ): VideoFingerprint? {
        val probeBuilder = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-0")
            .get()
        for ((k, v) in headers) {
            probeBuilder.header(k, v)
        }
        val probeReq = probeBuilder.build()

        val totalSize = rangeClient.newCall(probeReq).execute().use { resp ->
            if (resp.code != 206) return null
            val contentRange = resp.header("Content-Range") ?: return null
            parseTotalFromContentRange(contentRange)
        } ?: return null

        if (totalSize <= 0L) return null
        val reader = HttpByteRangeReader(rangeClient, url, totalSize, headers)
        return VideoFingerprintHasher.computeFingerprint(reader)?.toModel()
    }

    private fun VideoFingerprintHasher.FingerprintResult.toModel(): VideoFingerprint =
        VideoFingerprint(
            fileSizeBytes = fileSizeBytes,
            openSubtitlesHash = openSubtitlesHash,
            thunderCid = thunderCid,
        )

    private class HttpByteRangeReader(
        private val client: OkHttpClient,
        private val url: String,
        override val sizeBytes: Long,
        private val headers: List<Pair<String, String>>,
    ) : VideoFingerprintHasher.ByteRangeReader {
        override fun readRange(offset: Long, length: Int): ByteArray {
            if (length <= 0 || offset < 0L || offset >= sizeBytes) return ByteArray(0)
            val end = minOf(sizeBytes - 1L, offset + length.toLong() - 1L)
            val expectedSize = (end - offset + 1L).toInt()
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Range", "bytes=$offset-$end")
                .get()
            for ((k, v) in headers) {
                reqBuilder.header(k, v)
            }
            val req = reqBuilder.build()
            return client.newCall(req).execute().use { resp ->
                if (resp.code != 206 && resp.code != 200) return@use ByteArray(0)
                val bytes = resp.body?.bytes() ?: return@use ByteArray(0)
                if (bytes.size >= expectedSize) bytes.copyOf(expectedSize) else bytes
            }
        }
    }

    private fun parseTotalFromContentRange(header: String): Long? {
        val totalPart = header.substringAfterLast('/').trim()
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }

    private data class CacheEntry(val fingerprint: VideoFingerprint?)

    companion object {
        private const val MAX_CACHE_ENTRIES = 16
        private const val RANGE_TIMEOUT_SEC = 4L
    }
}
