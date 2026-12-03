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
        // 表面层不跟随 graphicsLayer 的 scaleX，镜像只有走矩阵才生效。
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
        // PiP 由系统壳层缩放，矩阵在窗口内没有意义。
        assertFalse(needsTransform(isPipLayout = true))
        assertFalse(needsTransform(isPipLayout = true, hFlip = true))
        assertFalse(needsTransform(isPipLayout = true, sheetActive = true, isTransformed = true))
    }
}
