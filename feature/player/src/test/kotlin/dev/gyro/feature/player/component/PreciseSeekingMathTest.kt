package dev.gyro.feature.player.component

import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.GalleryRangeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreciseSeekingMathTest {

    @Test
    fun stepCountAndSlotFraction_exactMultipleHasNoExtraTrailingSlot() {
        val durationMs = 12_000L
        val stepMs = filmstripStepMs(durationMs) // 1s
        assertEquals(1_000L, stepMs)
        assertEquals(12, filmstripStepCount(durationMs, stepMs))
        assertEquals(1f, filmstripSlotFraction(0, durationMs, stepMs), 0.0001f)
        assertEquals(1f, filmstripSlotFraction(11, durationMs, stepMs), 0.0001f)
    }

    @Test
    fun stepCountAndSlotFraction_nonMultipleSizesTailProportionalToRemainder() {
        val durationMs = 100_000L // 100s -> step 3s
        val stepMs = filmstripStepMs(durationMs)
        assertEquals(3_000L, stepMs)
        // 33 full slots (0..99s) + 1 tail slot (99..100s, 1/3 width) = 34
        assertEquals(34, filmstripStepCount(durationMs, stepMs))
        assertEquals(1f, filmstripSlotFraction(32, durationMs, stepMs), 0.0001f)
        assertEquals(1f / 3f, filmstripSlotFraction(33, durationMs, stepMs), 0.001f)
    }

    @Test
    fun scrollTargetAndInverse_alignStartAndEndExactlyWithThumbnailEdges() {
        val durationMs = 100_000L
        val stepMs = 3_000L
        val slotWidthPx = 120f
        val viewportWidth = 1000
        val viewportStart = -(viewportWidth / 2)
        val viewportEnd = viewportWidth - (viewportWidth / 2)

        // Start (0ms): left edge of item 0 aligns with center -> scroll (0, 0), inverse = 0ms
        assertEquals(0 to 0, filmstripScrollTarget(0L, durationMs, stepMs, slotWidthPx))
        assertEquals(
            0L,
            filmstripTimeFromVisibleItem(
                firstVisibleIndex = 0,
                firstVisibleOffsetPx = 0,
                viewportStartOffsetPx = viewportStart,
                viewportEndOffsetPx = viewportEnd,
                slotWidthPx = slotWidthPx,
                stepMs = stepMs,
                durationMs = durationMs,
            )
        )

        // Midpoint inside item 1 (4.5s -> index 1, offset 60px)
        assertEquals(1 to 60, filmstripScrollTarget(4_500L, durationMs, stepMs, slotWidthPx))
        assertEquals(
            4_500L,
            filmstripTimeFromVisibleItem(
                firstVisibleIndex = 1,
                firstVisibleOffsetPx = -60,
                viewportStartOffsetPx = viewportStart,
                viewportEndOffsetPx = viewportEnd,
                slotWidthPx = slotWidthPx,
                stepMs = stepMs,
                durationMs = durationMs,
            )
        )

        // End (100s): right edge of last item (index 33, width 40px) aligns with center -> (33, 40)
        assertEquals(33 to 40, filmstripScrollTarget(durationMs, durationMs, stepMs, slotWidthPx))
        assertEquals(
            durationMs,
            filmstripTimeFromVisibleItem(
                firstVisibleIndex = 33,
                firstVisibleOffsetPx = -40,
                viewportStartOffsetPx = viewportStart,
                viewportEndOffsetPx = viewportEnd,
                slotWidthPx = slotWidthPx,
                stepMs = stepMs,
                durationMs = durationMs,
            )
        )

        // Exact-multiple end (e.g. 120s, step 3s -> 40 slots, last idx 39, width 120px)
        assertEquals(39 to 120, filmstripScrollTarget(120_000L, 120_000L, stepMs, slotWidthPx))
        assertEquals(
            120_000L,
            filmstripTimeFromVisibleItem(
                firstVisibleIndex = 39,
                firstVisibleOffsetPx = -120,
                viewportStartOffsetPx = viewportStart,
                viewportEndOffsetPx = viewportEnd,
                slotWidthPx = slotWidthPx,
                stepMs = stepMs,
                durationMs = 120_000L,
            )
        )
    }

    @Test
    fun rangeOverlayBounds_computesCenteredPartiallyVisibleAndOffscreenRanges() {
        // viewportWidth=1000 -> centerX=500; stepMs=3000, slotWidthPx=120 -> 40px per second
        val centered = filmstripRangeOverlayBoundsPx(
            startMs = 6_000L,
            endMs = 12_000L,
            centerTimeMs = 9_000L,
            stepMs = 3_000L,
            slotWidthPx = 120f,
            viewportWidthPx = 1000f,
        )!!
        assertEquals(380f, centered.first, 0.01f)
        assertEquals(620f, centered.second, 0.01f)

        // Partially offscreen on the left (start=-700px, end=500px)
        val partial = filmstripRangeOverlayBoundsPx(
            startMs = 0L,
            endMs = 30_000L,
            centerTimeMs = 30_000L,
            stepMs = 3_000L,
            slotWidthPx = 120f,
            viewportWidthPx = 1000f,
        )!!
        assertEquals(-700f, partial.first, 0.01f)
        assertEquals(500f, partial.second, 0.01f)

        // Completely offscreen to the right
        assertNull(
            filmstripRangeOverlayBoundsPx(
                startMs = 60_000L,
                endMs = 90_000L,
                centerTimeMs = 10_000L,
                stepMs = 3_000L,
                slotWidthPx = 120f,
                viewportWidthPx = 1000f,
            )
        )

        // Degenerate / invalid inputs
        assertNull(
            filmstripRangeOverlayBoundsPx(
                startMs = 10_000L,
                endMs = 10_000L,
                centerTimeMs = 10_000L,
                stepMs = 3_000L,
                slotWidthPx = 120f,
                viewportWidthPx = 1000f,
            )
        )
        assertNull(
            filmstripRangeOverlayBoundsPx(
                startMs = 0L,
                endMs = 10_000L,
                centerTimeMs = 5_000L,
                stepMs = 0L,
                slotWidthPx = 120f,
                viewportWidthPx = 1000f,
            )
        )
    }

    @Test
    fun modeAutoScrollTarget_scrollsOnlyWhenCalibratedAndFarFromSegment() {
        val intro = SkipRange(0L, 90_000L)
        val outro = SkipRange(1_320_000L, 1_440_000L)

        // Far from calibrated intro -> jumps to intro.endMs
        assertEquals(
            90_000L,
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_INTRO, 600_000L, intro, outro),
        )
        // Near calibrated intro (within 15s margin) -> stays put
        assertNull(
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_INTRO, 100_000L, intro, outro),
        )
        // Uncalibrated intro -> stays put
        assertNull(
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_INTRO, 600_000L, null, outro),
        )

        // Far from calibrated outro -> jumps to outro.startMs
        assertEquals(
            1_320_000L,
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_OUTRO, 600_000L, intro, outro),
        )
        // Near calibrated outro -> stays put
        assertNull(
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_OUTRO, 1_310_000L, intro, outro),
        )
        // Uncalibrated outro -> stays put
        assertNull(
            galleryModeAutoScrollTargetMs(GalleryRangeMode.SKIP_OUTRO, 600_000L, intro, null),
        )

        // AB_LOOP / null never auto-scroll
        assertNull(galleryModeAutoScrollTargetMs(GalleryRangeMode.AB_LOOP, 600_000L, intro, outro))
        assertNull(galleryModeAutoScrollTargetMs(null, 600_000L, intro, outro))
    }

    @Test
    fun interpolatedPlayback_advancesSmoothlyAndReanchorsOnLargeDrift() {
        // 16ms frame at 1.0x speed
        assertEquals(
            10_016L,
            advanceInterpolatedPlaybackMs(
                currentInterpolatedMs = 10_000L,
                engineTimeMs = 10_000L,
                deltaNanos = 16_000_000L,
                playbackSpeed = 1.0f,
                durationMs = 100_000L,
            ),
        )
        // 16ms frame at 2.0x speed
        assertEquals(
            10_032L,
            advanceInterpolatedPlaybackMs(
                currentInterpolatedMs = 10_000L,
                engineTimeMs = 10_000L,
                deltaNanos = 16_000_000L,
                playbackSpeed = 2.0f,
                durationMs = 100_000L,
            ),
        )
        // Re-anchors to engineTimeMs when drift exceeds threshold (e.g. A-B loop wrap)
        assertEquals(
            5_000L,
            advanceInterpolatedPlaybackMs(
                currentInterpolatedMs = 25_000L,
                engineTimeMs = 5_000L,
                deltaNanos = 16_000_000L,
                playbackSpeed = 1.0f,
                durationMs = 100_000L,
            ),
        )
        // Clamps to durationMs
        assertEquals(
            100_000L,
            advanceInterpolatedPlaybackMs(
                currentInterpolatedMs = 99_990L,
                engineTimeMs = 99_990L,
                deltaNanos = 32_000_000L,
                playbackSpeed = 1.0f,
                durationMs = 100_000L,
            ),
        )
    }
}
