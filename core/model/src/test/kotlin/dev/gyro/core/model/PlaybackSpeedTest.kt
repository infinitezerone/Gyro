package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSpeedTest {

    @Test
    fun `catalog values stay inside the supported range`() {
        (PlaybackSpeed.all + PlaybackSpeed.shortcuts + PlaybackSpeed.longPress).forEach { speed ->
            assertTrue("$speed 越界", speed >= PlaybackSpeed.MIN && speed <= PlaybackSpeed.MAX)
        }
    }

    @Test
    fun `rows flatten to all and keep ascending order`() {
        assertEquals(PlaybackSpeed.all, PlaybackSpeed.rows.flatten())
        assertEquals(PlaybackSpeed.all.sorted(), PlaybackSpeed.all)
        assertEquals("行内顺序也必须升序", PlaybackSpeed.rows.all { it == it.sorted() }, true)
    }

    @Test
    fun `secondary lists are subsets of the full catalog`() {
        assertTrue(PlaybackSpeed.shortcuts.all { it in PlaybackSpeed.all })
        assertTrue(PlaybackSpeed.longPress.all { it in PlaybackSpeed.all })
    }

    @Test
    fun `long press only speeds up`() {
        assertTrue("长按档位不应低于 1x", PlaybackSpeed.longPress.all { it > 1f })
        assertTrue("长按档位不得超过全局上限", PlaybackSpeed.longPress.max() <= PlaybackSpeed.MAX)
    }

    @Test
    fun `snap follows the step grid and clamps to range`() {
        assertEquals(1.0f, PlaybackSpeed.snap(1.02f), 0.001f)
        assertEquals(1.05f, PlaybackSpeed.snap(1.06f), 0.001f)
        assertEquals(PlaybackSpeed.MIN, PlaybackSpeed.snap(0.01f), 0.001f)
        assertEquals(PlaybackSpeed.MAX, PlaybackSpeed.snap(9f), 0.001f)
    }

    @Test
    fun `nearest folds values missing from the step list onto the closest step`() {
        assertEquals(2.0f, PlaybackSpeed.nearest(2.1f, PlaybackSpeed.longPress), 0.001f)
        assertEquals(3.0f, PlaybackSpeed.nearest(2.6f, PlaybackSpeed.longPress), 0.001f)
        assertEquals(4.0f, PlaybackSpeed.nearest(4f), 0.001f)
        // With an empty list still clamp to the valid range rather than returning NaN or the raw out-of-range value.
        assertEquals(PlaybackSpeed.MAX, PlaybackSpeed.nearest(9f, emptyList()), 0.001f)
    }

    @Test
    fun `format keeps at most two decimals without trailing zeros`() {
        assertEquals("1.0", PlaybackSpeed.format(1f))
        assertEquals("1.5", PlaybackSpeed.format(1.5f))
        assertEquals("1.25", PlaybackSpeed.format(1.25f))
        assertEquals("0.75", PlaybackSpeed.format(0.75f))
        assertEquals("4.0", PlaybackSpeed.format(4f))
    }
}
