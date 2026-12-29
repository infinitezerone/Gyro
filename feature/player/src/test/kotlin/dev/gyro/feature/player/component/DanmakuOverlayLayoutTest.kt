package dev.gyro.feature.player.component

import dev.gyro.core.model.DanmakuItem
import dev.gyro.core.model.DanmakuMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuOverlayLayoutTest {

    @Test
    fun isScrollTrackSafe_detectsEntryClearanceAtConstantSpeed() {
        val speedPxPerSec = 200f // 200px per second -> 200px + 32px spacing clears in 1160ms
        assertFalse(
            isScrollTrackSafe(
                lastTimeMs = 1_000L,
                lastWidth = 200f,
                newTimeMs = 1_500L,
                speedPxPerSec = speedPxPerSec,
            ),
        )
        assertTrue(
            isScrollTrackSafe(
                lastTimeMs = 1_000L,
                lastWidth = 200f,
                newTimeMs = 2_200L,
                speedPxPerSec = speedPxPerSec,
            ),
        )
    }

    @Test
    fun computeDanmakuLayout_usesConstantSpeedAndDropsOverflowWhenTracksFull() {
        val items = listOf(
            DanmakuItem(timeMs = 1_000L, text = "Short", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 1_010L, text = "A much longer danmaku line", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 1_020L, text = "Third overflow", mode = DanmakuMode.SCROLL),
        )
        // canvasHeight=160 * 0.50 = 80px, trackHeightPx=40 -> 2 scroll tracks; 3rd burst item is dropped.
        val laidOut = computeDanmakuLayout(
            danmakus = items,
            canvasWidth = 1_000f,
            canvasHeight = 160f,
            trackHeightPx = 40f,
            speedPxPerSec = 200f,
            measureTextWidth = { it.length * 20f },
            displayAreaRatio = 0.50f,
        )
        assertEquals(2, laidOut.size)
        assertEquals(0, laidOut[0].trackIndex)
        assertEquals(1, laidOut[1].trackIndex)
        assertTrue(laidOut[1].durationMs > laidOut[0].durationMs)
    }

    @Test
    fun findActivePositionedDanmakus_respectsPerItemDurationAndMaxVisibleCap() {
        val items = listOf(
            DanmakuItem(timeMs = 1_000L, text = "Expired", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 10_000L, text = "Active Scroll", mode = DanmakuMode.SCROLL),
            DanmakuItem(timeMs = 11_000L, text = "Active Top", mode = DanmakuMode.TOP),
            DanmakuItem(timeMs = 20_000L, text = "Future", mode = DanmakuMode.SCROLL),
        )
        val laidOut = computeDanmakuLayout(
            danmakus = items,
            canvasWidth = 1_200f,
            canvasHeight = 720f,
            trackHeightPx = 40f,
            speedPxPerSec = 200f,
            measureTextWidth = { 100f },
        )
        val maxDuration = laidOut.maxOf { it.durationMs }
        val active = findActivePositionedDanmakus(laidOut, currentMs = 12_000L, maxDurationMs = maxDuration)
        assertEquals(2, active.size)
        assertEquals("Active Scroll", active[0].item.text)
        assertEquals("Active Top", active[1].item.text)

        val capped = findActivePositionedDanmakus(
            laidOut,
            currentMs = 12_000L,
            maxDurationMs = maxDuration,
            maxVisible = 1,
        )
        assertEquals(1, capped.size)
    }
}
