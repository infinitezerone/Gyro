package dev.gyro.engine.model

/**
 * A recoverable observation the engine can *see* but must not act on.
 *
 * Recovery decisions (retry, degrade the decoder, give up) are product policy and live in one
 * place: the session layer. The engine's job is to report what the frame pipeline did, with enough
 * context for that policy to decide. Without this channel a signal turns into an action inside the
 * engine — which is how the same rule ended up implemented three times at three layers.
 */
sealed interface DegradationSignal {

    /** Decoder reported active when the pipeline broke, so policy can pick the next rung. */
    val hwdecInUse: String

    /** Whether that decoder came from the user's own configuration. */
    val hwdecPinnedByUser: Boolean

    /**
     * The zero-copy hardware handoff failed repeatedly while the session is otherwise alive.
     */
    data class HwdecInteropFailed(
        override val hwdecInUse: String,
        override val hwdecPinnedByUser: Boolean = false,
    ) : DegradationSignal

    /**
     * The file has a video track but the output stayed empty after a native re-arm.
     *
     * This is the case where playback "looks" fine — audio decodes, the clock runs — and the user
     * stares at a black screen. It is only distinguishable from an audio file natively, which is
     * why it is reported from there.
     */
    data class VideoOutputDropped(
        override val hwdecInUse: String,
        override val hwdecPinnedByUser: Boolean = false,
    ) : DegradationSignal
}
