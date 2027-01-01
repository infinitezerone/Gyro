package dev.gyro.core.data.repository

import dev.gyro.core.data.download.DirectHttpRangeReader
import dev.gyro.core.data.download.DownloadRetryPolicy
import dev.gyro.core.data.download.MultiPartDownloadRunner
import dev.gyro.core.data.download.RangeReaderSnapshot
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient

internal data class ExpectedFileIntegrity(
    val sha256: String,
    val sizeBytes: Long? = null,
)

/**
 * Resumable multi-mirror HTTP downloader for AI subtitle models, backed by the shared
 * [DirectHttpRangeReader], [MultiPartDownloadRunner], and [DownloadRetryPolicy].
 */
internal class AiSubtitleModelDownloader(
    private val downloadClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Reuses the shared HTTP download engine across mirror fallback candidates. Each candidate
     * must pass the pinned SHA-256 check; a mismatched candidate's partial file and chunks are
     * discarded so bytes from different origins never mix.
     */
    suspend fun downloadUrlsWithEngine(
        urls: List<String>,
        workDir: File,
        destFile: File,
        integrity: ExpectedFileIntegrity,
        checkCancelled: () -> Unit = {},
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> },
    ) {
        var lastError: Throwable? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            checkCancelled()
            try {
                downloadSingleUrlWithEngine(url, workDir, destFile, integrity, checkCancelled, onProgress)
                verifySha256(destFile, integrity.sha256)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                destFile.delete()
                MultiPartDownloadRunner.clearChunks(workDir)
                if (isCancelled()) {
                    throw CancellationException("Download cancelled")
                }
                lastError = t
            }
        }
        throw lastError ?: IOException("All download URLs failed")
    }

    suspend fun sha256Hex(file: File): String {
        if (!file.isFile) throw IOException("Missing downloaded file: ${file.name}")
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(HASH_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun downloadSingleUrlWithEngine(
        url: String,
        workDir: File,
        destFile: File,
        integrity: ExpectedFileIntegrity,
        checkCancelled: () -> Unit,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        val reader = DirectHttpRangeReader(
            url = url,
            headers = emptyMap(),
            client = downloadClient,
            ioDispatcher = ioDispatcher,
        )
        val snapshot = probeWithRetry(reader)
        val totalBytes = snapshot.totalBytes
        if (integrity.sizeBytes != null && totalBytes > 0L && totalBytes != integrity.sizeBytes) {
            throw IOException("Size mismatch: expected ${integrity.sizeBytes}, got $totalBytes")
        }
        val speedTracker = SpeedProgressTracker(totalBytes, onProgress)

        val useMultiPart = snapshot.supportsRanges && totalBytes >= MultiPartDownloadRunner.DEFAULT_MIN_BYTES
        if (useMultiPart) {
            MultiPartDownloadRunner.downloadAndMerge(
                taskDir = workDir,
                targetPartFile = destFile,
                totalBytes = totalBytes,
                version = snapshot.version,
                reader = reader,
                onProgress = { downloaded ->
                    checkCancelled()
                    speedTracker.report(downloaded)
                },
            )
            speedTracker.flush(totalBytes)
            return
        }

        // Single-stream fallback with Range resume and retry backoff.
        MultiPartDownloadRunner.clearChunks(workDir)
        var attempt = 0
        while (true) {
            var existing = if (destFile.isFile) destFile.length() else 0L
            if (totalBytes > 0L && existing > totalBytes) {
                destFile.delete()
                existing = 0L
            }
            if (totalBytes > 0L && existing == totalBytes) {
                speedTracker.flush(totalBytes)
                return
            }
            try {
                var downloaded = existing
                FileOutputStream(destFile, existing > 0L).use { output ->
                    reader.read(offset = existing, length = Long.MAX_VALUE).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        checkCancelled()
                        output.write(chunk)
                        downloaded += chunk.size
                        speedTracker.report(downloaded)
                    }
                    output.fd.sync()
                }
                speedTracker.flush(downloaded)
                if (totalBytes > 0L && downloaded < totalBytes) {
                    throw IOException("Download incomplete: $downloaded/$totalBytes")
                }
                return
            } catch (t: Throwable) {
                if (attempt >= DownloadRetryPolicy.MAX_RETRIES || !DownloadRetryPolicy.isRetryable(t)) {
                    throw t
                }
                attempt++
                delay(DownloadRetryPolicy.backoffMs(attempt))
            }
        }
    }

    private suspend fun probeWithRetry(reader: DirectHttpRangeReader): RangeReaderSnapshot {
        var attempt = 0
        while (true) {
            try {
                return reader.snapshot()
            } catch (t: Throwable) {
                if (attempt >= 1 || !DownloadRetryPolicy.isRetryable(t)) throw t
                attempt++
                delay(DownloadRetryPolicy.backoffMs(attempt))
            }
        }
    }

    private suspend fun verifySha256(file: File, expectedSha256: String) {
        if (!sha256Hex(file).equals(expectedSha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch for ${file.name}")
        }
    }

    private class SpeedProgressTracker(
        private val totalBytes: Long,
        private val onProgress: (Long, Long, Long) -> Unit,
    ) {
        private var lastReportNs = System.nanoTime()
        private var lastReportedBytes = 0L
        private var lastSpeed = 0L

        fun report(downloaded: Long) {
            val nowNs = System.nanoTime()
            val elapsedNs = nowNs - lastReportNs
            if (elapsedNs < PROGRESS_INTERVAL_NS) return
            val delta = (downloaded - lastReportedBytes).coerceAtLeast(0L)
            lastSpeed = ((delta * NANOS_PER_SECOND) / elapsedNs).coerceAtLeast(0L)
            lastReportedBytes = downloaded
            lastReportNs = nowNs
            onProgress(downloaded, totalBytes, lastSpeed)
        }

        fun flush(downloaded: Long) {
            onProgress(downloaded, totalBytes, lastSpeed)
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_NS = 200_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val HASH_BUFFER_SIZE = 128 * 1024
    }
}
