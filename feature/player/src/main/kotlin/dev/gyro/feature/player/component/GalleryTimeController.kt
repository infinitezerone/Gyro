package dev.gyro.feature.player.component

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * Exclusive owner of the Gallery playhead at any moment.
 *
 * Only [TIMELINE_DRAG] and [FILMSTRIP_DRAG] may issue seeks to the playback engine;
 * [ENGINE_PLAYING] and [ENGINE_PAUSED] are strictly one-way visual followers of mpv state.
 */
internal enum class GalleryTimeDriver {
    ENGINE_PLAYING,
    ENGINE_PAUSED,
    TIMELINE_DRAG,
    FILMSTRIP_DRAG,
}

/**
 * Unidirectional state holder coordinating the four Gallery timeline inputs
 * (engine playback, paused/frame-stepped engine time, timeline scrubbing, and filmstrip scrolling)
 * and owning the vsync [interpolatedTimeMs] so mode transitions never expose stale 0ms state.
 */
@Stable
internal class GalleryTimeController(
    initialDriver: GalleryTimeDriver = GalleryTimeDriver.ENGINE_PAUSED,
    initialInterpolatedTimeMs: Long = 0L,
) {
    var driver: GalleryTimeDriver by mutableStateOf(initialDriver)
        private set

    var interpolatedTimeMs: Long by mutableLongStateOf(initialInterpolatedTimeMs.coerceAtLeast(0L))
        private set

    var pendingSeekTargetMs: Long? by mutableStateOf(null)
        private set

    fun onEnterGallery(
        isScrubActive: Boolean,
        isPlaying: Boolean,
        currentTimeMs: Long = 0L,
    ) {
        pendingSeekTargetMs = null
        interpolatedTimeMs = currentTimeMs.coerceAtLeast(0L)
        driver = when {
            isScrubActive -> GalleryTimeDriver.TIMELINE_DRAG
            isPlaying -> GalleryTimeDriver.ENGINE_PLAYING
            else -> GalleryTimeDriver.ENGINE_PAUSED
        }
    }

    fun onTimelineDragStart() {
        pendingSeekTargetMs = null
        driver = GalleryTimeDriver.TIMELINE_DRAG
    }

    fun onTimelineDragEnd(targetMs: Long? = null) {
        if (driver == GalleryTimeDriver.TIMELINE_DRAG) {
            pendingSeekTargetMs = targetMs?.coerceAtLeast(0L)
            driver = GalleryTimeDriver.ENGINE_PAUSED
        }
    }

    fun onFilmstripUserInput() {
        pendingSeekTargetMs = null
        driver = GalleryTimeDriver.FILMSTRIP_DRAG
    }

    fun onFilmstripSettled(targetMs: Long? = null) {
        if (driver == GalleryTimeDriver.FILMSTRIP_DRAG) {
            pendingSeekTargetMs = targetMs?.coerceAtLeast(0L)
            driver = GalleryTimeDriver.ENGINE_PAUSED
        }
    }

    fun onFrameStep() {
        pendingSeekTargetMs = null
        driver = GalleryTimeDriver.ENGINE_PAUSED
    }

    fun onProgrammaticJump(targetMs: Long? = null) {
        pendingSeekTargetMs = targetMs?.coerceAtLeast(0L)
        driver = GalleryTimeDriver.ENGINE_PAUSED
    }

    fun clearPendingSeekIfReached(engineTimeMs: Long, toleranceMs: Long = 350L) {
        val target = pendingSeekTargetMs ?: return
        if (abs(engineTimeMs - target) <= toleranceMs) {
            pendingSeekTargetMs = null
        }
    }

    fun clearPendingSeek() {
        pendingSeekTargetMs = null
    }

    fun onPlayingChanged(
        isPlaying: Boolean,
        currentTimeMs: Long = interpolatedTimeMs,
    ) {
        if (isPlaying) {
            pendingSeekTargetMs = null
            interpolatedTimeMs = currentTimeMs.coerceAtLeast(0L)
            driver = GalleryTimeDriver.ENGINE_PLAYING
        } else if (driver == GalleryTimeDriver.ENGINE_PLAYING) {
            driver = GalleryTimeDriver.ENGINE_PAUSED
        }
    }

    fun updateInterpolatedTime(timeMs: Long) {
        interpolatedTimeMs = timeMs.coerceAtLeast(0L)
    }

    fun resolveEffectiveTimeMs(
        durationMs: Long,
        scrubFraction: Float,
        engineTimeMs: Long,
        filmstripScrollMs: Long,
    ): Long = when (driver) {
        GalleryTimeDriver.TIMELINE_DRAG -> if (durationMs > 0L) {
            (scrubFraction.coerceIn(0f, 1f) * durationMs).toLong()
        } else {
            0L
        }
        GalleryTimeDriver.ENGINE_PLAYING -> interpolatedTimeMs
        GalleryTimeDriver.ENGINE_PAUSED -> (pendingSeekTargetMs ?: engineTimeMs)
            .coerceIn(0L, durationMs.coerceAtLeast(0L))
        GalleryTimeDriver.FILMSTRIP_DRAG -> filmstripScrollMs
    }
}
