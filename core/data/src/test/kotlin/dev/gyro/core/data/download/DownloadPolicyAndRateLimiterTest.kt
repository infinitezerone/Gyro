package dev.gyro.core.data.download

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPolicyAndRateLimiterTest {

    @Test
    fun retryPolicySkipsNonRetryableHttpAndStorageAndCancellation() {
        assertTrue(DownloadRetryPolicy.isRetryable(IOException("Connection reset")))
        assertTrue(DownloadRetryPolicy.isRetryable(IOException("HTTP 503")))
        assertFalse(DownloadRetryPolicy.isRetryable(IOException("HTTP 401")))
        assertFalse(DownloadRetryPolicy.isRetryable(IOException("HTTP 403")))
        assertFalse(DownloadRetryPolicy.isRetryable(IOException("HTTP 404")))
        assertFalse(DownloadRetryPolicy.isRetryable(IOException("HTTP 410")))
        assertFalse(DownloadRetryPolicy.isRetryable(IOException("HTTP 416")))
        assertFalse(DownloadRetryPolicy.isRetryable(InsufficientStorageException("No space")))
        assertFalse(DownloadRetryPolicy.isRetryable(CancellationException("Paused")))
        assertFalse(DownloadRetryPolicy.isRetryable(IllegalStateException("Bug")))
    }

    @Test
    fun retryPolicyUsesExponentialBackoff() {
        assertEquals(500L, DownloadRetryPolicy.backoffMs(1))
        assertEquals(1_000L, DownloadRetryPolicy.backoffMs(2))
        assertEquals(2_000L, DownloadRetryPolicy.backoffMs(3))
    }

    @Test
    fun rateLimiterDoesNotSleepWhenUnlimited() = runTest {
        val sleeps = mutableListOf<Long>()
        val limiter = DownloadRateLimiter(
            limitKbpsProvider = { 0 },
            nanoTimeProvider = { 0L },
            sleepFn = { sleeps += it },
        )
        limiter.acquire(1024 * 1024)
        limiter.acquire(1024 * 1024)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun rateLimiterPacesSubsequentChunksAtConfiguredRate() = runTest {
        var nowNanos = 0L
        val sleeps = mutableListOf<Long>()
        val limiter = DownloadRateLimiter(
            limitKbpsProvider = { 1024 }, // 1 MB/s
            nanoTimeProvider = { nowNanos },
            sleepFn = { ms ->
                sleeps += ms
                nowNanos += ms * 1_000_000L
            },
        )
        // First 512 KB starts immediately, reserves 500 ms window.
        limiter.acquire(512 * 1024)
        assertTrue(sleeps.isEmpty())
        // Second 512 KB immediately after must wait ~500 ms.
        limiter.acquire(512 * 1024)
        assertEquals(listOf(500L), sleeps)
    }
}
