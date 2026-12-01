package dev.gyro.core.domain.session

import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.DegradationSignal
import dev.gyro.engine.model.NoProgressCause

/**
 * The single place that decides what to do about a playback that is going wrong.
 *
 * Everything upstream reports facts: the engine says *what* happened (no data, no picture,
 * interop failure) and *under which decoder*; the session layer asks this policy what that means.
 * Keeping the decision here is what stops a rule from being re-implemented at three layers —
 * previously the engine reloaded on one signal, the session layer reloaded on another, and the
 * decoder ladder was implied in both.
 *
 * The policy is stateful only in one respect: how many degradations a given source has already
 * spent. One counter, one ladder, no per-uri flags scattered around.
 */
class PlaybackRecoveryPolicy(
    /** How many rungs of the decoder ladder one source may descend before it is declared broken. */
    private val maxDegradationsPerSource: Int = 2,
) {

    /** What the session layer should do next. */
    sealed interface Action {
        /** Reload the same source with a cheaper decoder. */
        data class ReloadWith(val hwdec: HwdecMode) : Action

        /** Stop trying: surface this reason to the user. */
        data class Fail(val reason: PlaybackFailureReason) : Action
    }

    private var source: String? = null

    /** Rungs descended for a broken picture (interop failure / no frame presented). */
    private var ladderStepsUsed: Int = 0

    /** Attempts spent on files mpv itself reported as undecodable. */
    private var decoderRetriesUsed: Int = 0

    /** Forgets the budget when the user moves to a different source. */
    fun onSourceChanged(uri: String?) {
        if (uri == source) return
        source = uri
        ladderStepsUsed = 0
        decoderRetriesUsed = 0
    }

    /**
     * @param trigger what the engine reported
     * @param hwdecInUse decoder active when it was reported (blank when nothing decoded yet)
     * @param hwdecPinnedByUser the mode came from the user's own configuration
     */
    fun decide(
        trigger: NoProgressCause,
        hwdecInUse: String,
        hwdecPinnedByUser: Boolean,
        failedSourceLabel: String,
    ): Action {
        // No data at all means the native core stopped answering. A reload would queue behind the
        // same wall and hang again, so there is nothing to try — only something to report.
        if (trigger == NoProgressCause.NO_DATA) {
            return Action.Fail(PlaybackFailureReason.PlayerUnresponsive)
        }

        val running = HwdecMode.fromRuntimeValue(hwdecInUse) ?: HwdecMode.HARDWARE_DIRECT
        // A user who pinned the decoder asked for it explicitly; degrading behind their back is a
        // surprise, not a rescue. Only an auto-resolved default may be walked down the ladder.
        if (hwdecPinnedByUser) {
            return Action.Fail(codecFailure(running, failedSourceLabel))
        }

        val cheaper = running.nextCheaper
        if (cheaper == null) {
            // Already at the bottom of the ladder: this source genuinely cannot be decoded.
            return Action.Fail(PlaybackFailureReason.DemuxError(REASON_EXHAUSTED))
        }
        if (ladderStepsUsed >= maxDegradationsPerSource) {
            return Action.Fail(codecFailure(running, failedSourceLabel))
        }

        ladderStepsUsed += 1
        return Action.ReloadWith(cheaper)
    }

    /**
     * A degradation signal is not an error: the session is alive, a sub-pipeline is broken. It uses
     * the same ladder and the same budget, so a source cannot be degraded twice for the same reason.
     */
    fun decideOnSignal(signal: DegradationSignal, failedSourceLabel: String): Action = decide(
        // Both signals mean the same thing for policy purposes: a picture pipeline that is not
        // delivering, on a session that is still alive.
        trigger = NoProgressCause.NO_PICTURE,
        hwdecInUse = signal.hwdecInUse,
        hwdecPinnedByUser = signal.hwdecPinnedByUser,
        failedSourceLabel = failedSourceLabel,
    )

    /**
     * mpv reported a decoder/demux error for the file itself.
     *
     * This is a different situation from a broken frame handoff: a decoder that returned an error
     * is unlikely to behave better one rung down, so the ladder skips straight past copy-back to
     * software. A user-pinned decoder is still degraded — an error is not a preference.
     */
    fun decideOnDecoderError(hwdecInUse: String, failedSourceLabel: String): Action {
        // No decoder ever reported for this file: the failure was opening or demuxing it, so
        // blaming the decoder and spending a retry on it would be a guess.
        val running = HwdecMode.fromRuntimeValue(hwdecInUse)
            ?: return Action.Fail(PlaybackFailureReason.DemuxError(REASON_BEFORE_DECODE))
        if (!running.isHardware) {
            return Action.Fail(PlaybackFailureReason.DemuxError(REASON_EXHAUSTED))
        }
        // An errored decoder jumps straight to software, so there is exactly one rung to spend.
        if (decoderRetriesUsed >= 1) {
            return Action.Fail(codecFailure(running, failedSourceLabel))
        }
        decoderRetriesUsed += 1
        return Action.ReloadWith(HwdecMode.SOFTWARE)
    }

    private fun codecFailure(mode: HwdecMode, label: String): PlaybackFailureReason =
        if (mode.isHardware) {
            PlaybackFailureReason.CodecCrash(label)
        } else {
            PlaybackFailureReason.DemuxError(REASON_EXHAUSTED)
        }

    private companion object {
        const val REASON_EXHAUSTED = "This source could not be decoded with any available decoder"
        const val REASON_BEFORE_DECODE = "Playback failed before any decoder reported for this file"
    }
}
