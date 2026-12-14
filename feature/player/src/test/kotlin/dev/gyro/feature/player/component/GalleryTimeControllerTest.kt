package dev.gyro.feature.player.component

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryTimeControllerTest {

    @Test
    fun onEnterGallery_selectsDriverFromInitialState() {
        val controller = GalleryTimeController()

        controller.onEnterGallery(isScrubActive = true, isPlaying = false)
        assertEquals(GalleryTimeDriver.TIMELINE_DRAG, controller.driver)

        controller.onEnterGallery(isScrubActive = false, isPlaying = true)
        assertEquals(GalleryTimeDriver.ENGINE_PLAYING, controller.driver)

        controller.onEnterGallery(isScrubActive = false, isPlaying = false)
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)
    }

    @Test
    fun filmstripAndTimelineTransitions_followStrictSingleDriverOwnership() {
        val controller = GalleryTimeController(GalleryTimeDriver.ENGINE_PLAYING)

        controller.onFilmstripUserInput()
        assertEquals(GalleryTimeDriver.FILMSTRIP_DRAG, controller.driver)

        controller.onFilmstripSettled()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)

        controller.onPlayingChanged(true)
        assertEquals(GalleryTimeDriver.ENGINE_PLAYING, controller.driver)

        controller.onFrameStep()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)

        controller.onTimelineDragStart()
        assertEquals(GalleryTimeDriver.TIMELINE_DRAG, controller.driver)

        controller.onTimelineDragEnd()
        assertEquals(GalleryTimeDriver.ENGINE_PAUSED, controller.driver)
    }

    @Test
    fun resolveEffectiveTimeMs_readsOnlyAuthoritativeSource() {
        val controller = GalleryTimeController()

        controller.onTimelineDragStart()
        assertEquals(
            25_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                interpolatedMs = 10_000L,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onPlayingChanged(true)
        assertEquals(
            10_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                interpolatedMs = 10_000L,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onFrameStep()
        assertEquals(
            11_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                interpolatedMs = 10_000L,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )

        controller.onFilmstripUserInput()
        assertEquals(
            12_000L,
            controller.resolveEffectiveTimeMs(
                durationMs = 100_000L,
                scrubFraction = 0.25f,
                interpolatedMs = 10_000L,
                engineTimeMs = 11_000L,
                filmstripScrollMs = 12_000L,
            ),
        )
    }
}
