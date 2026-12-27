package dev.gyro.core.data.download

import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Shared retry classification and backoff timing for transient network failures during direct
 * HTTP/SMB/WebDAV downloads.
 */
internal object DownloadRetryPolicy {
    const val MAX_RETRIES = 3
    private const val BASE_BACKOFF_MS = 500L

    private val NON_RETRYABLE_HTTP_CODE = Regex("""\bHTTP\s+(400|401|403|404|405|410|416)\b""")

    fun isRetryable(error: Throwable): Boolean {
        if (error is CancellationException) return false
        if (error is InsufficientStorageException) return false
        if (error !is IOException) return false
        val message = error.message.orEmpty()
        if (NON_RETRYABLE_HTTP_CODE.containsMatchIn(message)) return false
        return true
    }

    fun backoffMs(attempt: Int): Long = BASE_BACKOFF_MS shl (attempt - 1).coerceAtLeast(0)
}

/** Raised before transferring when free space is below the required file size plus safety margin. */
internal class InsufficientStorageException(message: String) : IOException(message)
