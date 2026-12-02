package dev.gyro.core.domain.session

/**
 * Active sleep timer mode owned by [PlaybackSession].
 */
sealed interface SleepTimerMode {
    data object Off : SleepTimerMode
    data class AfterDuration(val remainingSeconds: Long) : SleepTimerMode
    data object EndOfCurrentEpisode : SleepTimerMode
}
