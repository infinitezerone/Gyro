package dev.gyro.core.data.download

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class HlsProgressTracker(
    private val totalSegments: Int,
    private val initialEstimatedBytes: Long,
    private val onProgress: suspend (HlsDownloadProgress) -> Unit,
) {
    private val completed = AtomicInteger(0)
    private val committedBytes = AtomicLong(0L)
    private val inFlightBytes = AtomicLong(0L)
    private val lastEmitMs = AtomicLong(0L)
    private val emitMutex = Mutex()

    suspend fun onBytesDelta(delta: Long) {
        inFlightBytes.addAndGet(delta)
        if (delta <= 0L) return
        val now = System.nanoTime() / 1_000_000L
        if (now - lastEmitMs.get() < PROGRESS_THROTTLE_MS) return
        if (!emitMutex.tryLock()) return
        try {
            val done = completed.get()
            val totalDownloaded = (committedBytes.get() + inFlightBytes.get()).coerceAtLeast(0L)
            lastEmitMs.set(now)
            onProgress(
                HlsDownloadProgress(
                    downloadedBytes = totalDownloaded,
                    estimatedTotalBytes = estimateTotal(done, totalDownloaded),
                    completedSegments = done,
                    totalSegments = totalSegments,
                ),
            )
        } finally {
            emitMutex.unlock()
        }
    }

    suspend fun onSegmentComplete(segmentBytes: Long, streamedBytes: Long = 0L) {
        if (streamedBytes > 0L) {
            inFlightBytes.addAndGet(-streamedBytes)
        }
        val done = completed.incrementAndGet()
        val committed = committedBytes.addAndGet(segmentBytes)
        val totalDownloaded = (committed + inFlightBytes.get()).coerceAtLeast(committed)
        val now = System.nanoTime() / 1_000_000L
        val prev = lastEmitMs.get()
        if (done < totalSegments && now - prev < PROGRESS_THROTTLE_MS) return
        emitMutex.withLock {
            val estimatedTotal = estimateTotal(done, totalDownloaded)
            lastEmitMs.set(now)
            onProgress(
                HlsDownloadProgress(
                    downloadedBytes = totalDownloaded,
                    estimatedTotalBytes = estimatedTotal,
                    completedSegments = done,
                    totalSegments = totalSegments,
                ),
            )
        }
    }

    suspend fun emitComplete(finalBytes: Long) {
        emitMutex.withLock {
            onProgress(
                HlsDownloadProgress(
                    downloadedBytes = finalBytes,
                    estimatedTotalBytes = finalBytes,
                    completedSegments = totalSegments,
                    totalSegments = totalSegments,
                ),
            )
        }
    }

    private fun estimateTotal(done: Int, totalDownloaded: Long): Long {
        val baseline = initialEstimatedBytes.takeIf { it > 0L } ?: 0L
        if (totalSegments <= 0) return maxOf(totalDownloaded, baseline)
        if (done <= 0) return maxOf(totalDownloaded, baseline)
        val extrapolated = (totalDownloaded.toDouble() / done * totalSegments).toLong()
        return if (done >= totalSegments) {
            totalDownloaded
        } else {
            maxOf(extrapolated, totalDownloaded, baseline)
        }
    }

    private companion object {
        const val PROGRESS_THROTTLE_MS = 400L
    }
}
