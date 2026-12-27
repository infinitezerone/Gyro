package dev.gyro.core.playback.model

/**
 * Semantic reason for ending a playback session via [dev.gyro.core.playback.session.PlaybackSession.endSession].
 */
enum class SessionEndReason(internal val shouldStopService: Boolean) {
    /** User navigated away from the player UI (back button, predictive back, PiP close). */
    USER_EXIT(shouldStopService = true),

    /** System notification Stop/Dismiss or foreground service destruction initiated teardown. */
    SERVICE_STOPPED(shouldStopService = false),
}
