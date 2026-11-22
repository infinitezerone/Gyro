package dev.gyro.core.domain.session

/** 列表播放模式：单集播放（播完暂停）、顺序连播、列表循环、单片循环。 */
enum class PlaylistRepeatMode {
    STOP,
    SEQUENTIAL,
    LOOP_ALL,
    LOOP_ONE
}
