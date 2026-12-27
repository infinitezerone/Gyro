package dev.gyro.core.playback.model

/**
 * Cursor traversal steps within the active playlist for [dev.gyro.core.playback.session.PlaybackSession.navigate].
 */
sealed interface PlaylistStep {
    data object Next : PlaylistStep
    data object Previous : PlaylistStep
    data class AtIndex(val index: Int) : PlaylistStep
}
