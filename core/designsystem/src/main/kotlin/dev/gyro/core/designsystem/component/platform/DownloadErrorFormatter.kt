package dev.gyro.core.designsystem.component.platform

import android.content.Context
import dev.gyro.core.designsystem.R

private val HTTP_SERVER_ERROR_REGEX = Regex("""\bHTTP\s+5\d\d\b""")
private val HTTP_AUTH_ERROR_REGEX = Regex("""\bHTTP\s+(401|403)\b""")
private val HTTP_NOT_FOUND_REGEX = Regex("""\bHTTP\s+(404|410)\b""")
private val HTTP_RATE_LIMIT_REGEX = Regex("""\bHTTP\s+429\b""")

/**
 * Maps raw download exception messages into concise localized user-facing copy.
 * Falls back to the trimmed raw message for unexpected errors so diagnostics stay visible.
 */
fun formatDownloadErrorMessage(context: Context, rawError: String?): String? {
    val message = rawError?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val lower = message.lowercase()
    return when {
        "insufficient storage" in lower ->
            context.getString(R.string.download_error_insufficient_storage)
        HTTP_AUTH_ERROR_REGEX.containsMatchIn(message) ->
            context.getString(R.string.download_error_auth_or_expired)
        HTTP_NOT_FOUND_REGEX.containsMatchIn(message) ->
            context.getString(R.string.download_error_not_found)
        HTTP_RATE_LIMIT_REGEX.containsMatchIn(message) ->
            context.getString(R.string.download_error_rate_limited)
        HTTP_SERVER_ERROR_REGEX.containsMatchIn(message) ->
            context.getString(R.string.download_error_server)
        "timed out" in lower || "timeout" in lower ->
            context.getString(R.string.download_error_timeout)
        "unable to resolve host" in lower ||
            "unknownhost" in lower ||
            "connection reset" in lower ||
            "failed to connect" in lower ||
            "no route to host" in lower ||
            "network is unreachable" in lower ->
            context.getString(R.string.download_error_network)
        "live hls" in lower ->
            context.getString(R.string.download_hls_live_unsupported)
        "unsupported hls encryption" in lower ->
            context.getString(R.string.download_error_encrypted)
        else -> message
    }
}
