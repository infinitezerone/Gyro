package dev.gyro.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FloatSampleRingTest {
    @Test
    fun wrapsAndRetainsAbsoluteSamplePositions() {
        val ring = FloatSampleRing(5)
        ring.append(floatArrayOf(0f, 1f, 2f))
        ring.append(floatArrayOf(3f, 4f, 5f, 6f))
        assertEquals(2L, ring.startSample)
        assertEquals(7L, ring.endSample)
        assertArrayEquals(floatArrayOf(2f, 3f, 4f, 5f, 6f), ring.copyRange(2, 7)!!, 0f)
        assertArrayEquals(floatArrayOf(4f, 5f), ring.copyRange(4, 6)!!, 0f)
        assertNull(ring.copyRange(1, 4))
        assertNull(ring.copyRange(6, 8))
    }

    @Test
    fun oversizedAppendAndResetKeepCorrectOffsets() {
        val ring = FloatSampleRing(3)
        ring.append(floatArrayOf(0f, 1f))
        ring.append(floatArrayOf(2f, 3f, 4f, 5f, 6f))
        assertEquals(4L, ring.startSample)
        assertArrayEquals(floatArrayOf(4f, 5f, 6f), ring.copyRange(4, 7)!!, 0f)
        ring.clear()
        assertEquals(0L, ring.endSample)
        ring.append(floatArrayOf(9f))
        assertArrayEquals(floatArrayOf(9f), ring.copyRange(0, 1)!!, 0f)
    }
}
