package dev.gyro.feature.player.component

import androidx.compose.ui.graphics.Color
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.GalleryRangeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryPanelContractsTest {

    private val loopAccent = Color.Cyan
    private val skipAccent = Color.Yellow

    private val fullState = GalleryRangeState(
        abLoopASeconds = 12.0,
        abLoopBSeconds = 36.0,
        skipIntroRange = SkipRange(0L, 90_000L),
        skipOutroRange = SkipRange(1_200_000L, 1_290_000L),
        skipIntroCalibrated = true,
        skipOutroCalibrated = true,
        skipCalibrationAvailable = true,
    )

    @Test
    fun abLoopMode_highlightsOnlyAbLoopAndClearsMarkersWhenBothEndsSet() {
        val result = resolveGalleryTimelineAnnotations(
            rangeMode = GalleryRangeMode.AB_LOOP,
            rangeState = fullState,
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )

        assertEquals(12_000L, result.abStartMs)
        assertEquals(36_000L, result.abEndMs)
        assertEquals(1, result.timelineRanges.size)
        assertEquals(GalleryRangeIds.AB, result.timelineRanges.first().id)
        assertTrue(result.timelineRanges.first().highlighted)
        assertTrue(result.timelineMarkers.isEmpty())
    }

    @Test
    fun singleEndpointAbLoop_exposesMarkerAndPartialEndpointTime() {
        val result = resolveGalleryTimelineAnnotations(
            rangeMode = GalleryRangeMode.AB_LOOP,
            rangeState = GalleryRangeState(abLoopASeconds = 18.5, abLoopBSeconds = -1.0),
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )

        assertEquals(18_500L, result.abStartMs)
        assertNull(result.abEndMs)
        assertTrue(result.timelineRanges.isEmpty())
        assertEquals(listOf(GalleryTimelineMarker(18_500L, loopAccent)), result.timelineMarkers)
    }

    @Test
    fun skipModes_highlightEditedSegmentAndDimSibling() {
        val introResult = resolveGalleryTimelineAnnotations(
            rangeMode = GalleryRangeMode.SKIP_INTRO,
            rangeState = fullState,
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )
        assertEquals(2, introResult.timelineRanges.size)
        assertEquals(GalleryRangeIds.INTRO, introResult.timelineRanges[0].id)
        assertTrue(introResult.timelineRanges[0].highlighted)
        assertEquals(GalleryRangeIds.OUTRO, introResult.timelineRanges[1].id)
        assertFalse(introResult.timelineRanges[1].highlighted)

        val outroResult = resolveGalleryTimelineAnnotations(
            rangeMode = GalleryRangeMode.SKIP_OUTRO,
            rangeState = fullState,
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )
        assertEquals(GalleryRangeIds.INTRO, outroResult.timelineRanges[0].id)
        assertFalse(outroResult.timelineRanges[0].highlighted)
        assertEquals(GalleryRangeIds.OUTRO, outroResult.timelineRanges[1].id)
        assertTrue(outroResult.timelineRanges[1].highlighted)
    }

    @Test
    fun overviewMode_rendersAllConfiguredRangesDimmed() {
        val result = resolveGalleryTimelineAnnotations(
            rangeMode = null,
            rangeState = fullState,
            loopAccent = loopAccent,
            skipAccent = skipAccent,
        )

        assertEquals(
            listOf(GalleryRangeIds.AB, GalleryRangeIds.INTRO, GalleryRangeIds.OUTRO),
            result.timelineRanges.map { it.id },
        )
        assertTrue(result.timelineRanges.none { it.highlighted })
    }
}
