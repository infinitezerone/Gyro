package dev.gyro.core.playback.session

import dev.gyro.core.playback.model.PlaybackFailureReason
import dev.gyro.engine.model.PlaybackFact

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
     * mpv reported `end-file(reason=error)`.
     *
     * Frame-level hardware decode failures are handled inside mpv by `hwdec-software-fallback`,
     * whereas `end-file(error)` is opaque across network timeouts, HTTP errors, demux failures, and
     * corrupt streams. Never downgrade hwdec from here: only mid-stream drops after the file
     * already opened (`afterFileLoaded`) and without an unretryable format error (`-12`/`-17`)
     * warrant a network reconnect; pre-open failures (401/403/404/connect timeout) fail at once.
     */
    private fun decideEndFileError(
        detail: String?,
        afterFileLoaded: Boolean,
        mpvErrorCode: Int,
        budget: RecoveryBudget,
        isNetworkSource: Boolean,
    ): Action {
        val retryable = isNetworkSource &&
            afterFileLoaded &&
            mpvErrorCode !in UNRETRYABLE_MPV_ERRORS
        if (retryable && budget.trySpendNetworkRetry()) {
            return Action.RetryAfterDelay(NETWORK_RETRY_DELAY_MS)
        }
        return Action.Fail(
            PlaybackFailureReason.DemuxError(
                detail?.takeIf { it.isNotBlank() } ?: REASON_PLAYBACK_FAILED
            )
        )
    }

    private companion object {
        const val NETWORK_RETRY_DELAY_MS = 1_500L
        const val MPV_ERROR_UNKNOWN_FORMAT = -12
        const val MPV_ERROR_UNSUPPORTED = -17
        val UNRETRYABLE_MPV_ERRORS = setOf(MPV_ERROR_UNKNOWN_FORMAT, MPV_ERROR_UNSUPPORTED)
        const val REASON_PLAYBACK_FAILED = "mpv failed to load or play the media"
    }
}
