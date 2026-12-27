package dev.gyro.core.playback.session

/**
 * Active sleep timer mode owned by [PlaybackSession].
 */
sealed interface SleepTimerMode {
    data object Off : SleepTimerMode
    data class AfterDuration(val remainingSeconds: Long, val initialMinutes: Int = 0) : SleepTimerMode
    data object EndOfCurrentEpisode : SleepTimerMode
}
