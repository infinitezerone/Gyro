package dev.gyro.feature.player.component

import dev.gyro.engine.model.ResizeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRenderPathTest {

    private fun needsTransform(
        isPipLayout: Boolean = false,
        isTransformed: Boolean = false,
        sheetActive: Boolean = false,
        resizeMode: ResizeMode = ResizeMode.FIT,
        hFlip: Boolean = false,
    ) = shouldUseContentTransformPath(
        isPipLayout = isPipLayout,
        isTransformed = isTransformed,
        sheetActive = sheetActive,
        resizeMode = resizeMode,
        hFlip = hFlip,
    )

    @Test
    fun `resting fullscreen fit stays on the zero copy path`() {
        assertFalse(needsTransform())
    }

    @Test
    fun `mirror flips the renderer to the matrix path`() {
        // The surface layer does not follow graphicsLayer scaleX; mirroring only works through the matrix.
        assertTrue(needsTransform(hFlip = true))
    }

    @Test
    fun `mirror keeps the matrix path even with an open sheet`() {
        assertTrue(needsTransform(hFlip = true, sheetActive = true))
    }

    @Test
    fun `zoom rotation and non fit resize modes use the matrix path`() {
        assertTrue(needsTransform(isTransformed = true))
        assertTrue(needsTransform(resizeMode = ResizeMode.CROP))
        assertTrue(needsTransform(resizeMode = ResizeMode.STRETCH))
    }

    @Test
    fun `picture in picture never uses the matrix path`() {
        // PiP is scaled by the system shell; a matrix is meaningless inside the window.
        assertFalse(needsTransform(isPipLayout = true))
        assertFalse(needsTransform(isPipLayout = true, hFlip = true))
        assertFalse(needsTransform(isPipLayout = true, sheetActive = true, isTransformed = true))
    }
}
