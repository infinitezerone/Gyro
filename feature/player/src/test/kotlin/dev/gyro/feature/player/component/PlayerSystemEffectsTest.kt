package dev.gyro.feature.player.component

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.feature.player.ManualOrientationOverride
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerState
import dev.gyro.feature.player.gesture.GestureHudStateHolder
import dev.gyro.feature.player.gesture.PlayerZoomState
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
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
    fun `manual portrait override persists for same uri in BY_VIDEO mode`() {
        val override = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.BY_VIDEO,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.BY_VIDEO,
                activeUri = "content://video/1",
                manualOverride = override,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
            ),
        )
    }

    @Test
    fun `manual override is ignored when uri changes in BY_VIDEO mode`() {
        val override = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.BY_VIDEO,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.BY_VIDEO,
                activeUri = "content://video/2",
                manualOverride = override,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
            ),
        )
    }

    @Test
    fun `manual override is invalidated when orientation policy changes`() {
        val override = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.BY_VIDEO,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.LANDSCAPE,
                activeUri = "content://video/1",
                manualOverride = override,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
            ),
        )
    }

    @Test
    fun `manual override persists across uri changes in SYSTEM and LANDSCAPE modes`() {
        val systemOverride = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.SYSTEM,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.SYSTEM,
                activeUri = "content://video/2",
                manualOverride = systemOverride,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
            ),
        )

        val landscapeOverride = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.LANDSCAPE,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.LANDSCAPE,
                activeUri = "content://video/2",
                manualOverride = landscapeOverride,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
            ),
        )
    }

    @Test
    fun `screen lock freezes orientation regardless of policy or manual override`() {
        val manualOverride = ManualOrientationOverride(
            uri = "content://video/1",
            policy = PlaybackOrientation.BY_VIDEO,
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        )
        listOf(
            PlaybackOrientation.BY_VIDEO,
            PlaybackOrientation.SYSTEM,
            PlaybackOrientation.LANDSCAPE,
        ).forEach { policy ->
            assertEquals(
                ActivityInfo.SCREEN_ORIENTATION_LOCKED,
                resolveEffectiveRequestedOrientation(
                    policy = policy,
                    activeUri = "content://video/1",
                    manualOverride = manualOverride,
                    videoWidth = 1920,
                    videoHeight = 1080,
                    geometryReady = true,
                    isLocked = true,
                ),
            )
        }

        // Unlocking restores the manual override / policy orientation.
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.BY_VIDEO,
                activeUri = "content://video/1",
                manualOverride = manualOverride,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
                isLocked = false,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveEffectiveRequestedOrientation(
                policy = PlaybackOrientation.LANDSCAPE,
                activeUri = "content://video/1",
                manualOverride = manualOverride,
                videoWidth = 1920,
                videoHeight = 1080,
                geometryReady = true,
                isLocked = false,
            ),
        )
    }

    @Test
    fun `canAutoHide pauses while top bar menu is open and resumes when closed`() {
        val state = PlayerState(
            scrubState = PlayerScrubState(),
            zoomState = PlayerZoomState(),
            gestureHud = GestureHudStateHolder(CoroutineScope(EmptyCoroutineContext)),
            activity = null,
        )
        state.showControls = true
        assertTrue(state.canAutoHide(isScrubbing = false, isPipLayout = false))

        state.isTopBarMenuOpen = true
        assertFalse(state.canAutoHide(isScrubbing = false, isPipLayout = false))

        state.isTopBarMenuOpen = false
        assertTrue(state.canAutoHide(isScrubbing = false, isPipLayout = false))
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
