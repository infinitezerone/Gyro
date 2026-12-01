package dev.gyro.engine.model

/**
 * Why playback failed, classified by the only layer that can know: the engine.
 *
 * Consumers branch on the type. No layer above the engine may inspect message text to infer a
 * cause — mpv's wording is an implementation detail that changes between releases, so matching on
 * it silently misclassifies failures (and, for decoder failures, sends the hwdec fallback down the
 * wrong path).
 *
 * The hierarchy is deliberately as shallow as the available evidence:
 * - The resolve stage knows whether the source was refused or simply could not be opened.
 * - mpv's `end-file` reports `reason=error` with no structured cause, so playback failures are
 *   not split into codec vs demux here. `PlaybackFailed` means "mpv could not decode or demux
 *   this within the active configuration"; the caller's decoder mode is the missing discriminator.
 */
sealed class PlaybackError(
    message: String?,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** The source could not be opened: missing file, or an unreadable/revoked descriptor. */
    class SourceUnreadable(
        message: String?,
        cause: Throwable? = null,
    ) : PlaybackError(message, cause)

    /** The source exists but reading it was refused (SAF / ContentProvider permission). */
    class SourcePermissionDenied(
        message: String?,
        cause: Throwable? = null,
    ) : PlaybackError(message, cause)

    /** mpv terminated the file with `reason=error` while decoding or demuxing. */
    class PlaybackFailed(
        message: String?,
        cause: Throwable? = null,
    ) : PlaybackError(message, cause)

    /**
     * A submitted load stopped making observable progress, and why.
     *
     * This is a *fact*, not a verdict about what to do with it. The engine states what it saw and
     * what configuration it saw it under; whether that is worth another attempt — and with which
     * decoder — is a product decision that belongs to the session layer, not here.
     *
     * @param trigger what was missing, see [NoProgressCause]
     * @param waitedMs how long the engine waited before reporting
     * @param hwdecInUse decoder that was active when progress stopped, if it had reported one
     */
    class NoProgress(
        val trigger: NoProgressCause,
        val waitedMs: Long,
        val hwdecInUse: String = "",
    ) : PlaybackError(
        when (trigger) {
            NoProgressCause.NO_DATA -> "Playback made no progress for ${waitedMs / 1000}s"
            NoProgressCause.CORE_UNRESPONSIVE ->
                "Playback engine stopped responding after ${waitedMs / 1000}s"
            NoProgressCause.NO_PICTURE ->
                "No picture ${waitedMs / 1000}s after the file was loaded"
            NoProgressCause.DECODER_INTEROP ->
                "Hardware decoder interop failed ${waitedMs / 1000}s into playback"
        }
    )

    /** The engine could not attribute the failure to a source or a playback stage. */
    class Unknown(
        message: String?,
        cause: Throwable? = null,
    ) : PlaybackError(message, cause)
}

/** What a [PlaybackError.NoProgress] was missing, in the engine's own terms. */
enum class NoProgressCause {
    /** Nothing arrived within the timeout while the native core is still responsive. */
    NO_DATA,

    /** Nothing arrived and the native mpv core failed to answer a liveness probe. */
    CORE_UNRESPONSIVE,

    /** The file opened and the event pump works, but not a single frame was presented. */
    NO_PICTURE,

    /** A frame pipeline reported itself broken repeatedly (zero-copy interop handoff). */
    DECODER_INTEROP,
}
