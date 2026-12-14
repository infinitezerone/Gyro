package dev.gyro.core.network.aisubtitle

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal class OpenAiHttpException(
    val statusCode: Int,
    val retryAfterMs: Long? = null,
    message: String,
) : IOException(message)

internal fun parseRetryAfterMs(headerValue: String?): Long? {
    val seconds = headerValue?.trim()?.toDoubleOrNull() ?: return null
    if (seconds < 0.0) return null
    return (seconds * 1_000.0).toLong()
}

internal suspend fun <T> executeOpenAiWithRetry(
    maxAttempts: Int = 3,
    initialBackoffMs: Long = 500L,
    maxBackoffMs: Long = 10_000L,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    block: suspend () -> T,
): T {
    val attempts = maxAttempts.coerceAtLeast(1)
    var backoffMs = initialBackoffMs.coerceAtLeast(1L)
    var lastError: Throwable? = null

    for (attempt in 1..attempts) {
        try {
            return block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lastError = t
            val shouldRetry = attempt < attempts && isRetryableOpenAiError(t)
            if (!shouldRetry) throw t

            val retryAfter = (t as? OpenAiHttpException)?.retryAfterMs
            val waitMs = (retryAfter ?: backoffMs).coerceIn(0L, maxBackoffMs)
            delayFn(waitMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(maxBackoffMs)
        }
    }

    throw lastError ?: IOException("OpenAI request failed after $attempts attempts")
}

private fun isRetryableOpenAiError(error: Throwable): Boolean = when (error) {
    is OpenAiHttpException -> error.statusCode == 429 || error.statusCode in 500..599
    is SocketTimeoutException -> true
    else -> false
}
