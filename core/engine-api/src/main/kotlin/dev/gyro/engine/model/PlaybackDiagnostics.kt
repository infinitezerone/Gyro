package dev.gyro.engine.model

/**
 * Telemetry that changes while a file plays: dropped frames, presented fps, vsync ratio and
 * instantaneous bitrates.
 *
 * Deliberately not part of [PlaybackSnapshot]. These values tick on their own schedule (mpv
 * reports them per second, sometimes faster), and folding them into the playback snapshot made
 * every tick invalidate every consumer of playback state - the whole player screen recomposed
 * because one dropped-frame counter moved.
 *
 * Consumers that render diagnostics subscribe to this flow; consumers that drive layout and
 * transport subscribe to [PlaybackSnapshot]. The split is by change frequency, not by ownership:
 * both are still written by the same engine on the same dispatcher.
 */
data class PlaybackDiagnostics(
    val fps: Double = 0.0,
    val droppedFrames: Long = 0L,
    val decoderDroppedFrames: Long = 0L,
    val voDroppedFrames: Long = 0L,
    val mistimedFrames: Long = 0L,
    val voDelayedFrames: Long = 0L,
    val vsyncRatio: Double = 0.0,
    val videoBitrate: Long = 0L,
    val audioBitrate: Long = 0L,
    val avSyncSec: Double = 0.0,
    val totalAvSyncChangeSec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    val displayFps: Double = 0.0,
    val estimatedDisplayFps: Double = 0.0,
    val containerFps: Double = 0.0,
    val cacheDurationSec: Double = 0.0,
    val cacheForwardBytes: Long = 0L,
    val cacheTotalBytes: Long = 0L,
    val cacheSpeedBytesPerSec: Long = 0L,
    val cacheBufferingPercent: Int = 0,
)
