package dev.gyro.feature.player.component

import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuOverlayLayoutTest {

    @Test
    fun isScrollTrackSafe_detectsEntryOverlapAndRearEndCollision() {
        val canvasWidth = 1000f
        val durationMs = 8_000L
        val shortFirst = DanmakuItem(timeMs = 1_000L, text = "hi")
        val immediateSecond = DanmakuItem(timeMs = 1_050L, text = "hello")

        assertFalse(
            isScrollTrackSafe(
                lastItem = shortFirst,
                lastWidth = 200f,
                newItem = immediateSecond,
                newWidth = 200f,
                canvasWidth = canvasWidth,
                durationMs = durationMs,
            )
        )

        val laterShort = DanmakuItem(timeMs = 3_000L, text = "ok")
        assertTrue(
            isScrollTrackSafe(
                lastItem = shortFirst,
                lastWidth = 200f,
                newItem = laterShort,
                newWidth = 100f,
                canvasWidth = canvasWidth,
                durationMs = durationMs,
            )
        )
    }

    @Test
    fun computeDanmakuLayout_separatesBurstScrollItemsAcrossTracks() {
        val items = listOf(
            DanmakuItem(timeMs = 1_000L, text = "First", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 1_010L, text = "Second", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 1_020L, text = "Third", mode = DanmakuMode.SCROLL),
        )
        val laidOut = computeDanmakuLayout(
            danmakus = items,
            canvasWidth = 1200f,
            canvasHeight = 720f,
            trackHeightPx = 40f,
            durationMs = 8_500L,
            measureTextWidth = { it.length * 20f },
            displayAreaRatio = 0.50f,
        )
        assertEquals(3, laidOut.size)
        assertEquals(0, laidOut[0].trackIndex)
        assertEquals(1, laidOut[1].trackIndex)
        assertEquals(2, laidOut[2].trackIndex)
    }

    @Test
    fun findActivePositionedDanmakus_returnsOnlyWindowVisibleItems() {
        val items = listOf(
            DanmakuItem(timeMs = 1_000L, text = "Expired", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 10_000L, text = "Active Scroll", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 11_000L, text = "Active Top", mode = DanmakuMode.TOP),
            DanmakuItem(timeMs = 20_000L, text = "Future", mode = DanmakuMode.SCROLL),
        )
        val laidOut = computeDanmakuLayout(
            danmakus = items,
            canvasWidth = 1200f,
            canvasHeight = 720f,
            trackHeightPx = 40f,
            durationMs = 8_500L,
            measureTextWidth = { 100f },
        )
        val active = findActivePositionedDanmakus(laidOut, currentMs = 12_000L, scrollDurationMs = 8_500L)
        assertEquals(2, active.size)
        assertEquals("Active Scroll", active[0].item.text)
        assertEquals("Active Top", active[1].item.text)
    }
}
