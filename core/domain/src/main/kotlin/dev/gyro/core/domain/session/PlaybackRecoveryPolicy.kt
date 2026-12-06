package dev.gyro.core.domain.session

import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PlaybackFact

/**
 * The single rule book that says what a playback fact means for recovery.
 *
 * Stateless on purpose: every input it needs is passed in, and the only thing that accumulates
 * across attempts — the budget — has its own object with its own lifetime ([RecoveryBudget]). Facts
 * arrive from exactly one channel ([PlaybackFact]), so a decision here can never depend on which of
 * several callbacks happened to fire first.
 *
 * The ladder itself lives in [HwdecMode.nextCheaper], so adding a rung never means editing this
 * class.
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
     * @param configuredHwdec decoder the engine is configured to use, when no decoder reported
     */
    fun decide(
        fact: PlaybackFact,
        budget: RecoveryBudget,
        configuredHwdec: String,
        failedSourceLabel: String,
        isNetworkSource: Boolean = false,
    ): Action = when (fact) {
        is PlaybackFact.NoProgress -> decideNoProgress(
            cause = fact.cause,
            decoderInUse = fact.decoderInUse,
            budget = budget,
            configuredHwdec = configuredHwdec,
            failedSourceLabel = failedSourceLabel,
            isNetworkSource = isNetworkSource,
        )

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

    private fun decideNoProgress(
        cause: NoProgressCause,
        decoderInUse: String,
        budget: RecoveryBudget,
        configuredHwdec: String,
        failedSourceLabel: String,
        isNetworkSource: Boolean,
    ): Action {
        // Native core failed the liveness probe: every later load would queue behind the same
        // wedged call, so there is nothing to try — only something to report.
        if (cause == NoProgressCause.CORE_UNRESPONSIVE) {
            return Action.Fail(PlaybackFailureReason.PlayerUnresponsive)
        }
        // Source delivered no data while the core is still responsive (e.g. hung network/provider).
        if (cause == NoProgressCause.NO_DATA) {
            if (isNetworkSource && budget.trySpendNetworkRetry()) {
                return Action.RetryAfterDelay(NETWORK_RETRY_DELAY_MS)
            }
            return Action.Fail(PlaybackFailureReason.DemuxError(REASON_NO_DATA))
        }

        val running = decoderInUse.toHwdecMode(configuredHwdec)
        // Never auto-downgrade hwdec: frame-level decode errors are handled inside mpv by
        // `hwdec-software-fallback`, while a blind hardware pipeline surfaces CodecCrash so the
        // user can explicitly choose software decoding on the error card.
        return if (running.isHardware) {
            Action.Fail(PlaybackFailureReason.CodecCrash(failedSourceLabel.ifBlank { running.persistedKey }))
        } else {
            Action.Fail(PlaybackFailureReason.DemuxError(REASON_EXHAUSTED))
        }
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

    private fun String.toHwdecMode(configuredHwdec: String): HwdecMode =
        HwdecMode.fromRuntimeValue(this)
            ?: HwdecMode.fromRuntimeValue(configuredHwdec)
            ?: HwdecMode.HARDWARE_DIRECT

    private companion object {
        const val NETWORK_RETRY_DELAY_MS = 1_500L
        const val MPV_ERROR_UNKNOWN_FORMAT = -12
        const val MPV_ERROR_UNSUPPORTED = -17
        val UNRETRYABLE_MPV_ERRORS = setOf(MPV_ERROR_UNKNOWN_FORMAT, MPV_ERROR_UNSUPPORTED)
        const val REASON_EXHAUSTED = "This source could not be decoded with any available decoder"
        const val REASON_PLAYBACK_FAILED = "mpv failed to load or play the media"
        const val REASON_NO_DATA = "No data arrived before the load timed out"
    }
}
