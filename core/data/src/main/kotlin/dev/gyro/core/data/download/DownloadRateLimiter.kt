package dev.gyro.core.data.download

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Shared token-bucket / pacing limiter enforcing a global download bandwidth ceiling.
 *
 * Setting [limitKbps] to `0` (or negative) disables throttling with minimal overhead.
 */
class DownloadRateLimiter(
    private val limitKbpsProvider: () -> Int = { 0 },
    private val nanoTimeProvider: () -> Long = { System.nanoTime() },
    private val sleepFn: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var nextAllowedNano = 0L

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0) return
        val limitKbps = limitKbpsProvider()
        if (limitKbps <= 0) return
        val bytesPerSecond = limitKbps.toDouble() * 1024.0
        val durationNanos = ((bytes.toDouble() / bytesPerSecond) * NANOS_PER_SECOND).toLong()
        if (durationNanos <= 0L) return

        val waitMs = mutex.withLock {
            val now = nanoTimeProvider()
            val scheduledStart = maxOf(now, nextAllowedNano)
            // Keep burst window bounded so idle periods never accumulate huge debt/credit.
            nextAllowedNano = minOf(
                scheduledStart + durationNanos,
                now + MAX_QUEUE_NANOS,
            )
            val waitNanos = scheduledStart - now
            if (waitNanos >= MIN_SLEEP_NANOS) waitNanos / NANOS_PER_MILLISECOND else 0L
        }
        if (waitMs > 0L) {
            sleepFn(waitMs)
        }
    }

    private companion object {
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val MIN_SLEEP_NANOS = 1_000_000L
        const val MAX_QUEUE_NANOS = 2_000_000_000L
    }
}
