package dev.gyro.core.playback.session

import dev.gyro.core.playback.model.NetworkErrorKind
import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.engine.model.PlaybackFact
import java.util.Locale

/**
 * The single rule book that says what a playback fact means for recovery.
 *
 * Stateless on purpose: every input it needs is passed in, and the only thing that accumulates
 * across attempts — the budget — has its own object with its own lifetime ([RecoveryBudget]). Facts
 * arrive from exactly one channel ([PlaybackFact]), so a decision here can never depend on which of
 * several callbacks happened to fire first.
 */
class PlaybackRecoveryPolicy {

    /** What the session layer should do next. */
    sealed interface Action {
        /** Retry the same network source after a short backoff without changing hwdec. */
        data class RetryAfterDelay(val delayMs: Long) : Action

        /** Stop trying: surface this reason to the user. */
        data class Fail(val reason: PlaybackFailureReason) : Action

        /** Nothing to do: the fact is informational, or it is already being handled. */
        data object Ignore : Action
    }

    /**
     * @param fact what the engine observed, with the decoder it observed it under
     * @param budget attempts this source still has
     */
    fun decide(
        fact: PlaybackFact,
        budget: RecoveryBudget,
        isNetworkSource: Boolean = false,
    ): Action = when (fact) {
        is PlaybackFact.EndFileError -> decideEndFileError(
            detail = fact.detail,
            afterFileLoaded = fact.afterFileLoaded,
            mpvErrorCode = fact.mpvErrorCode,
            budget = budget,
            isNetworkSource = isNetworkSource,
        )

        // Source problems are not decoder problems: the session layer reports them with the URI it
        // knows, and no retry can fix them.
        is PlaybackFact.SourceUnavailable -> Action.Ignore

        PlaybackFact.Unattributed -> Action.Fail(PlaybackFailureReason.Unknown)
    }

    /**
     * mpv reported `end-file(reason=error)` or a fatal curl stream error.
     *
     * Frame-level hardware decode failures are handled inside mpv by `hwdec-software-fallback`,
     * whereas `end-file(error)` covers network timeouts, TLS errors, HTTP errors, demux failures,
     * and corrupt streams. Never downgrade hwdec from here. Transient network failures retry up to
     * budget: mid-stream drops after the file loaded, plus pre-open TLS/timeout errors (which
     * commonly occur on rapid reconnects to signed CDNs). Permanent auth/404/format errors fail
     * immediately.
     */
    private fun decideEndFileError(
        detail: String?,
        afterFileLoaded: Boolean,
        mpvErrorCode: Int,
        budget: RecoveryBudget,
        isNetworkSource: Boolean,
    ): Action {
        val rawDetail = detail?.takeIf { it.isNotBlank() } ?: REASON_PLAYBACK_FAILED
        classifyTerminalMpvError(mpvErrorCode, rawDetail)?.let { reason ->
            return Action.Fail(reason)
        }

        val networkKind = if (isNetworkSource) classifyNetworkError(rawDetail) else null
        val isTransientNetworkError = networkKind == NetworkErrorKind.SSL ||
            networkKind == NetworkErrorKind.TIMEOUT
        val isPermanentNetworkError = networkKind == NetworkErrorKind.AUTH_OR_FORBIDDEN ||
            networkKind == NetworkErrorKind.NOT_FOUND
        val retryable = isNetworkSource &&
            !isPermanentNetworkError &&
            (afterFileLoaded || isTransientNetworkError)

        if (retryable) {
            val attempt = budget.nextNetworkRetryAttempt()
            if (attempt != null) {
                return Action.RetryAfterDelay(backoffDelayMs(attempt))
            }
        }
        return Action.Fail(
            if (networkKind != null) {
                PlaybackFailureReason.NetworkError(
                    kind = networkKind,
                    detail = sanitizeNetworkDetail(rawDetail),
                )
            } else {
                PlaybackFailureReason.DemuxError(rawDetail)
            }
        )
    }

    private fun classifyNetworkError(detail: String): NetworkErrorKind? {
        val lowered = detail.lowercase(Locale.ROOT)
        return when {
            lowered.contains("ssl") || lowered.contains("tls") -> NetworkErrorKind.SSL
            lowered.contains("timeout") || lowered.contains("timed out") -> NetworkErrorKind.TIMEOUT
            lowered.contains("401") ||
                lowered.contains("403") ||
                lowered.contains("unauthorized") ||
                lowered.contains("forbidden") -> NetworkErrorKind.AUTH_OR_FORBIDDEN
            lowered.contains("404") || lowered.contains("not found") -> NetworkErrorKind.NOT_FOUND
            lowered.contains("could not resolve") ||
                lowered.contains("couldn't connect") ||
                lowered.contains("connection reset") ||
                lowered.contains("connection refused") ||
                lowered.contains("transfer failed") ||
                lowered.contains("network") -> NetworkErrorKind.CONNECTION
            else -> null
        }
    }

    private fun sanitizeNetworkDetail(raw: String): String {
        val beforeTarget = raw
            .substringBefore("; mpv failed")
            .substringBefore(", target=")
            .removePrefix("mpv stream error (")
            .removePrefix("error:")
            .removePrefix("transfer failed:")
            .trim()
        return beforeTarget.take(MAX_DETAIL_LENGTH)
    }

    /** Maps terminal `mpv_error` codes (from `include/mpv/client.h`) that retrying cannot fix. */
    private fun classifyTerminalMpvError(code: Int, detail: String): PlaybackFailureReason? =
        when (code) {
            MPV_ERROR_AO_INIT_FAILED -> PlaybackFailureReason.AudioOutputFailed(detail)
            MPV_ERROR_VO_INIT_FAILED -> PlaybackFailureReason.VideoOutputFailed(detail)
            MPV_ERROR_NOTHING_TO_PLAY -> PlaybackFailureReason.NothingToPlay(detail)
            MPV_ERROR_UNKNOWN_FORMAT,
            MPV_ERROR_UNSUPPORTED -> PlaybackFailureReason.UnsupportedFormat(detail)
            else -> null
        }

    private fun backoffDelayMs(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, MAX_BACKOFF_SHIFT)
        return (NETWORK_RETRY_BASE_DELAY_MS shl shift).coerceAtMost(NETWORK_RETRY_MAX_DELAY_MS)
    }

    private companion object {
        const val NETWORK_RETRY_BASE_DELAY_MS = 1_000L
        const val NETWORK_RETRY_MAX_DELAY_MS = 8_000L
        const val MAX_BACKOFF_SHIFT = 4
        // Exact enum values from upstream libmpv `include/mpv/client.h`.
        const val MPV_ERROR_AO_INIT_FAILED = -14
        const val MPV_ERROR_VO_INIT_FAILED = -15
        const val MPV_ERROR_NOTHING_TO_PLAY = -16
        const val MPV_ERROR_UNKNOWN_FORMAT = -17
        const val MPV_ERROR_UNSUPPORTED = -18
        const val REASON_PLAYBACK_FAILED = "mpv failed to load or play the media"
        const val MAX_DETAIL_LENGTH = 80
    }
}
