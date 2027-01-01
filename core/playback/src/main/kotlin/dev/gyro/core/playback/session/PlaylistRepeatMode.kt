package dev.gyro.core.playback.session

/** Playlist play mode: single (pause after finish), sequential, playlist loop, single-track loop. */
enum class PlaylistRepeatMode {
    STOP,
    SEQUENTIAL,
    LOOP_ALL,
    LOOP_ONE
}
