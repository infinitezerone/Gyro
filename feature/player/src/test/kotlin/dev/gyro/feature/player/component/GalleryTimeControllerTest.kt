package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryTimeControllerTest {

    @Test
    fun onEnterGallery_selectsDriverAndSeedsInterpolatedTime() {
        val controller = GalleryTimeController()

        controller.onEnterGallery(isScrubActive = true, isPlaying = false, currentTimeMs = 15_000L)
        assertEquals(GalleryTimeDriver.TIMELINE_DRAG, controller.driver)
        assertEquals(15_000L, controller.interpolatedTimeMs)

        controller.onEnterGallery(isScrubActive = false, isPlaying = true, currentTimeMs = 42_000L)
        assertEquals(GalleryTimeDriver.ENGINE_PLAYING, controller.driver)
        assertEquals(42_000L, controller.interpolatedTimeMs)

        controller.onEnterGallery(isScrubActive = false, isPlaying = false, currentTimeMs = 8_500L)
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)
        assertEquals(8_500L, controller.interpolatedTimeMs)
    }

    @Test
    fun filmstripAndTimelineTransitions_followStrictSingleDriverOwnership() {
        val controller = GalleryTimeController(GalleryTimeDriver.ENGINE_PLAYING)

        controller.onFilmstripUserInput()
        assertEquals(GalleryTimeDriver.FILMSTRIP_DRAG, controller.driver)

        controller.onFilmstripSettled()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)

        controller.onPlayingChanged(isPlaying = true, currentTimeMs = 22_000L)
        assertEquals(GalleryTimeDriver.ENGINE_PLAYING, controller.driver)
        assertEquals(22_000L, controller.interpolatedTimeMs)

        controller.onFrameStep()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)

        controller.onTimelineDragStart()
        assertEquals(GalleryTimeDriver.TIMELINE_DRAG, controller.driver)

        controller.onTimelineDragEnd()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)
    }

    @Test
    fun resolveEffectiveTimeMs_readsOnlyAuthoritativeSourceWithoutStaleResumeJump() {
        val controller = GalleryTimeController()

        controller.onTimelineDragStart()
        assertEquals(
            25_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onTimelineDragEnd()
        controller.onPlayingChanged(isPlaying = true, currentTimeMs = 25_000L)
        assertEquals(
            25_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.updateInterpolatedTime(25_400L)
        assertEquals(
            25_400L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                engineTimeMs = 25_200L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onFrameStep()
        assertEquals(
            25_200L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                engineTimeMs = 25_200L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onFilmstripUserInput()
        assertEquals(
            12_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                engineTimeMs = 25_200L,
                filmstripScrollMs = 12_000L,
            ),
        )
    }

    @Test
    fun pendingSeekTarget_preventsStaleEngineJumpBackUntilReachedOrCleared() {
        val controller = GalleryTimeController()

        controller.onFilmstripUserInput()
        controller.onFilmstripSettled(targetMs = 45_000L)
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)
        assertEquals(45_000L, controller.pendingSeekTargetMs)

        // While mpv still reports the old 12s position, effective time stays pinned to 45s.
        controller.clearPendingSeekIfReached(engineTimeMs = 12_000L)
        assertEquals(45_000L, controller.pendingSeekTargetMs)
        assertEquals(
            45_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.45f,
                engineTimeMs = 12_000L,
                filmstripScrollMs = 45_000L,
            ),
        )

        // Once mpv lands near 45s, the pending guard clears automatically.
        controller.clearPendingSeekIfReached(engineTimeMs = 44_900L)
        assertEquals(null, controller.pendingSeekTargetMs)
        assertEquals(
            44_900L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.45f,
                engineTimeMs = 44_900L,
                filmstripScrollMs = 45_000L,
            ),
        )

        // Safety timeout / explicit clear also releases a programmatic jump hold.
        controller.onProgrammaticJump(targetMs = 80_000L)
        assertEquals(80_000L, controller.pendingSeekTargetMs)
        controller.clearPendingSeek()
        assertEquals(null, controller.pendingSeekTargetMs)
    }
}
