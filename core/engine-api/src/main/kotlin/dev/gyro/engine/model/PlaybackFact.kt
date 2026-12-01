package dev.gyro.engine.model

/**
 * One thing the engine observed about a playback, reported as a fact.
 *
 * Facts are what the session layer's recovery policy consumes. They exist as a single channel so a
 * decision never has to be assembled from three differently-shaped sources: the snapshot carries
 * state (what the player is doing now), while this flow carries occurrences (what happened, and
 * under which decoder). The engine never acts on a fact itself.
 */
sealed interface PlaybackFact {

    /** Decoder that was in play when the fact was observed; blank when none had reported yet. */
    val decoderInUse: String

    /**
     * A load stopped making observable progress.
     *
     * [NoProgressCause.CORE_UNRESPONSIVE] means nothing arrived and the native core failed a
     * liveness probe — the core is wedged, which is the only case that is not retryable in-process.
     */
    data class NoProgress(
        val cause: NoProgressCause,
        val waitedMs: Long,
        override val decoderInUse: String = "",
    ) : PlaybackFact

    /** mpv reported a decoder or demux error for the file itself. */
    data class DecoderFailed(
        override val decoderInUse: String = "",
        val detail: String? = null,
    ) : PlaybackFact

    /** The source itself could not be opened at all. */
    data class SourceUnavailable(
        override val decoderInUse: String = "",
        val permissionDenied: Boolean = false,
    ) : PlaybackFact

    /** A sub-pipeline reported itself broken while the session is otherwise alive. */
    data class PipelineBroken(
        val fault: PipelineFault,
        override val decoderInUse: String = "",
    ) : PlaybackFact

    /** The engine could not attribute the failure. */
    data object Unattributed : PlaybackFact {
        override val decoderInUse: String get() = ""
    }
}

/** Which sub-pipeline reported itself broken. */
enum class PipelineFault {
    /** The zero-copy hardware handoff failed repeatedly. */
    HWDEC_INTEROP,

    /** The file has a video track but the output stayed empty after a re-arm. */
    VIDEO_OUTPUT_DROPPED,
}

/**
 * Expresses an already-classified [PlaybackError] as a fact.
 *
 * Kept here so the snapshot's error (state, for the UI and media3) and the fact channel (events,
 * for the policy) can never disagree about what happened.
 */
fun PlaybackError.toFact(decoderInUse: String): PlaybackFact = when (this) {
    is PlaybackError.NoProgress -> PlaybackFact.NoProgress(
        cause = trigger,
        waitedMs = waitedMs,
        decoderInUse = hwdecInUse.ifBlank { decoderInUse },
    )

    is PlaybackError.PlaybackFailed -> PlaybackFact.DecoderFailed(decoderInUse, message)
    is PlaybackError.SourcePermissionDenied -> PlaybackFact.SourceUnavailable(decoderInUse, permissionDenied = true)
    is PlaybackError.SourceUnreadable -> PlaybackFact.SourceUnavailable(decoderInUse, permissionDenied = false)
    is PlaybackError.Unknown -> PlaybackFact.Unattributed
}
