package dev.gyro.feature.player.component

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import dev.gyro.core.model.PlaybackOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSystemEffectsTest {

    @Test
    fun `shouldRequestHighRefreshRate enables high refresh for playing high fps video or sheet motion`() {
        assertTrue(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = false,
                isPlaying = true,
                videoFrameRate = 75.07f,
                isPipLayout = false,
            ),
        )
        assertTrue(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = false,
                isPlaying = true,
                videoFrameRate = 90f,
                isPipLayout = false,
            ),
        )
        assertTrue(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = true,
                isPlaying = false,
                videoFrameRate = 24f,
                isPipLayout = false,
            ),
        )
        assertFalse(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = false,
                isPlaying = true,
                videoFrameRate = 60f,
                isPipLayout = false,
            ),
        )
        assertFalse(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = false,
                isPlaying = false,
                videoFrameRate = 90f,
                isPipLayout = false,
            ),
        )
        assertFalse(
            shouldRequestHighRefreshRate(
                isSheetMotionActive = true,
                isPlaying = true,
                videoFrameRate = 90f,
                isPipLayout = true,
            ),
        )
    }

    @Test
    fun `selectHighRefreshMode picks 120Hz at current resolution on multi-mode display table`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1272, height = 2772, refreshRate = 120.00001f),
            DisplayModeCandidate(modeId = 2, width = 1272, height = 2772, refreshRate = 60.000004f),
            DisplayModeCandidate(modeId = 3, width = 1272, height = 2772, refreshRate = 90.0f),
            DisplayModeCandidate(modeId = 4, width = 1272, height = 2772, refreshRate = 144.00002f),
            DisplayModeCandidate(modeId = 5, width = 1272, height = 2772, refreshRate = 165.0f),
            DisplayModeCandidate(modeId = 6, width = 1080, height = 2354, refreshRate = 120.00001f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1272,
            currentHeight = 2772,
            candidates = candidates,
        )

        assertEquals(1, selected?.modeId)
        assertEquals(120.00001f, selected?.refreshRate)
    }

    @Test
    fun `selectHighRefreshMode picks 90Hz when 90Hz is highest within cap`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1080, height = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 1080, height = 2400, refreshRate = 90f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1080,
            currentHeight = 2400,
            candidates = candidates,
        )

        assertEquals(2, selected?.modeId)
    }

    @Test
    fun `selectHighRefreshMode returns null on 60Hz-only panel`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1080, height = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 720, height = 1600, refreshRate = 120f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1080,
            currentHeight = 2400,
            candidates = candidates,
        )

        assertNull(selected)
    }

    @Test
    fun `selectHighRefreshMode falls back to 144Hz when no high mode is at or below 120Hz`() {
        val candidates = listOf(
            DisplayModeCandidate(modeId = 1, width = 1272, height = 2772, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, width = 1272, height = 2772, refreshRate = 144f),
            DisplayModeCandidate(modeId = 3, width = 1272, height = 2772, refreshRate = 165f),
        )

        val selected = selectHighRefreshMode(
            currentWidth = 1272,
            currentHeight = 2772,
            candidates = candidates,
        )

        assertEquals(2, selected?.modeId)
    }

    @Test
    fun `auto rotate off restores the orientation the player opened with after exit`() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolvePlayerExitOrientation(
                autoRotateEnabled = false,
                entryOrientation = Configuration.ORIENTATION_PORTRAIT,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolvePlayerExitOrientation(
                autoRotateEnabled = false,
                entryOrientation = Configuration.ORIENTATION_LANDSCAPE,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            resolvePlayerExitOrientation(
                autoRotateEnabled = true,
                entryOrientation = Configuration.ORIENTATION_PORTRAIT,
            ),
        )
    }

    @Test
    fun `system orientation keeps pre-player lock while auto rotate is off`() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveRequestedOrientation(
                policy = PlaybackOrientation.SYSTEM,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
                autoRotateEnabled = false,
                entryOrientation = Configuration.ORIENTATION_PORTRAIT,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            resolveRequestedOrientation(
                policy = PlaybackOrientation.SYSTEM,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
                autoRotateEnabled = true,
                entryOrientation = Configuration.ORIENTATION_PORTRAIT,
            ),
        )
    }

    @Test
    fun `resolveTargetHdrHeadroom prefers live ratio when above clamped baseline`() {
        assertEquals(
            4.926f,
            resolveTargetHdrHeadroom(
                isHdrSdrRatioAvailable = true,
                currentHdrSdrRatio = 4.926f,
                panelPeakNits = 2000f,
            ),
            0.001f,
        )
    }

    @Test
    fun `resolveTargetHdrHeadroom estimates from panel peak when ratio is clamped to 1x`() {
        assertEquals(
            5.0f,
            resolveTargetHdrHeadroom(
                isHdrSdrRatioAvailable = true,
                currentHdrSdrRatio = 1.0f,
                panelPeakNits = 2000f,
            ),
            0.001f,
        )
        assertEquals(
            4.0f,
            resolveTargetHdrHeadroom(
                isHdrSdrRatioAvailable = true,
                currentHdrSdrRatio = 1.0f,
                panelPeakNits = 1000f,
            ),
            0.001f,
        )
    }

    @Test
    fun `resolveTargetHdrHeadroom falls back to 3x when ratio and peak are unavailable`() {
        assertEquals(
            3.0f,
            resolveTargetHdrHeadroom(
                isHdrSdrRatioAvailable = false,
                currentHdrSdrRatio = 0f,
                panelPeakNits = 0f,
            ),
            0.001f,
        )
    }
}
