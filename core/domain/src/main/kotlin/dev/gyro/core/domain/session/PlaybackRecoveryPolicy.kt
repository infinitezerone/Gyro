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
        /** Reload the same source with a cheaper decoder. */
        data class ReloadWith(val hwdec: HwdecMode) : Action

        /** Retry the same network source after a short backoff without downgrading hwdec. */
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

        is PlaybackFact.PipelineBroken -> decideNoProgress(
            // A broken picture pipeline is the same situation for policy purposes: the session is
            // alive, the picture is not, and only the decoder can be changed.
            cause = NoProgressCause.NO_PICTURE,
            decoderInUse = fact.decoderInUse,
            budget = budget,
            configuredHwdec = configuredHwdec,
            failedSourceLabel = failedSourceLabel,
            isNetworkSource = false,
        )

        is PlaybackFact.DecoderFailed -> decideOnDecoderError(
            hwdecInUse = fact.decoderInUse,
            budget = budget,
            failedSourceLabel = failedSourceLabel,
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
        val cheaper = running.nextCheaper
        // Already at the bottom of the ladder: this source genuinely cannot be decoded.
        if (cheaper == null) return Action.Fail(PlaybackFailureReason.DemuxError(REASON_EXHAUSTED))
        if (!budget.trySpendLadderStep()) {
            return Action.Fail(codecFailure(running, failedSourceLabel))
        }
        return Action.ReloadWith(cheaper)
    }

    /**
     * mpv reported a decoder/demux error for the file itself.
     *
     * A decoder that returned an error is unlikely to behave better one rung down, so the ladder
     * skips straight past copy-back to software. No decoder ever reporting means the failure was in
     * opening or demuxing, and blaming the decoder would be a guess.
     */
    private fun decideOnDecoderError(
        hwdecInUse: String,
        budget: RecoveryBudget,
        failedSourceLabel: String,
        isNetworkSource: Boolean,
    ): Action {
        val running = HwdecMode.fromRuntimeValue(hwdecInUse)
        if (running == null) {
            if (isNetworkSource && budget.trySpendNetworkRetry()) {
                return Action.RetryAfterDelay(NETWORK_RETRY_DELAY_MS)
            }
            return Action.Fail(PlaybackFailureReason.DemuxError(REASON_BEFORE_DECODE))
        }
        if (!running.isHardware) return Action.Fail(PlaybackFailureReason.DemuxError(REASON_EXHAUSTED))
        if (!budget.trySpendDecoderRetry()) {
            return Action.Fail(codecFailure(running, failedSourceLabel))
        }
        return Action.ReloadWith(HwdecMode.SOFTWARE)
    }

    private fun String.toHwdecMode(configuredHwdec: String): HwdecMode =
        HwdecMode.fromRuntimeValue(this)
            ?: HwdecMode.fromRuntimeValue(configuredHwdec)
            ?: HwdecMode.HARDWARE_DIRECT

    private fun codecFailure(mode: HwdecMode, label: String): PlaybackFailureReason =
        if (mode.isHardware) {
            PlaybackFailureReason.CodecCrash(label)
        } else {
            PlaybackFailureReason.DemuxError(REASON_EXHAUSTED)
        }

    private companion object {
        const val NETWORK_RETRY_DELAY_MS = 1_500L
        const val REASON_EXHAUSTED = "This source could not be decoded with any available decoder"
        const val REASON_BEFORE_DECODE = "Playback failed before any decoder reported for this file"
        const val REASON_NO_DATA = "No data arrived before the load timed out"
    }
}
