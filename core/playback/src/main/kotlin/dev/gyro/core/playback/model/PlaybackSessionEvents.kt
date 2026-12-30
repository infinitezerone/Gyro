package dev.gyro.core.playback.model

import android.net.Uri
import dev.gyro.core.model.SkipSegmentKind

/** Source of a user-initiated or feed-driven item switch within a playback session. */
enum class PlaybackTriggerSource {
    USER_PLAYLIST_CLICK,
    SHORT_VIDEO_SWIPE,
    AUTO_PLAY_NEXT,
    SYSTEM_INTENT,
    RESTORE_FROM_BACKGROUND,
}

/** Fine-grained network failure categories surfaced to the player error overlay. */
enum class NetworkErrorKind {
    SSL,
    TIMEOUT,
    CONNECTION,
    AUTH_OR_FORBIDDEN,
    NOT_FOUND,
}

/** Classified reason for a terminal playback failure surfaced by the session layer. */
sealed interface PlaybackFailureReason {
    data class NetworkError(
        val kind: NetworkErrorKind,
        val detail: String = "",
    ) : PlaybackFailureReason
    data class UnsupportedFormat(val message: String) : PlaybackFailureReason
    data class NothingToPlay(val message: String) : PlaybackFailureReason
    data class AudioOutputFailed(val message: String) : PlaybackFailureReason
    data class VideoOutputFailed(val message: String) : PlaybackFailureReason
    data class DemuxError(val message: String) : PlaybackFailureReason
    data class FileNotFound(val uri: Uri) : PlaybackFailureReason
    data class PermissionDenied(val uri: Uri) : PlaybackFailureReason
    data object Unknown : PlaybackFailureReason
}

/** Session-level lifecycle, switch, decoder-fallback, and terminal error events. */
sealed interface PlaybackSessionEvent {
    data class SwitchInitiated(
        val fromIndex: Int,
        val toIndex: Int,
        val source: PlaybackTriggerSource,
    ) : PlaybackSessionEvent

    data class SwitchCompleted(
        val index: Int,
        val uri: Uri,
    ) : PlaybackSessionEvent

    data class ErrorOccurred(
        val reason: PlaybackFailureReason,
    ) : PlaybackSessionEvent

    data class AbLoopIntervalTooShort(
        val minDurationSeconds: Double = 0.5,
    ) : PlaybackSessionEvent

    data class AutoSkipped(
        val kind: SkipSegmentKind,
        val fromPositionMs: Long,
        val toPositionMs: Long,
    ) : PlaybackSessionEvent
}
