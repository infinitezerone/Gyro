package dev.gyro.engine.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Edge-case coverage complementing GyroPlayerEngineTest's mainline cases for the pure display
 * fit math. These run on the JVM with no Android dependencies by construction.
 */
class DisplayFitTest {

    @Test
    fun fpsToleranceWindowBoundaryInsideSnapsOutsideKeeps() {
        // Nominal rates match in list order: 59.94 precedes 60.0, and |62-59.94|/59.94 = 3.44%
        // is within the 3.5% window, so 62.0 snaps to 59.94. 62.2 (3.77%) is outside → passthrough.
        assertEquals(59.94f, normalizeContentFps(62.0f), 0.001f)
        assertEquals(62.2f, normalizeContentFps(62.2f), 0.001f)
    }

    @Test
    fun fpsAboveThousandClampsToZero() {
        assertEquals(0f, normalizeContentFps(1500f), 0.001f)
    }

    @Test
    fun fpsJustAboveOnePassesThrough() {
        assertEquals(1.1f, normalizeContentFps(1.1f), 0.001f)
    }
}
