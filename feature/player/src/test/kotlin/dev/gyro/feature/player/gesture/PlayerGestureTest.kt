package dev.gyro.feature.player.gesture

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import dev.gyro.core.model.VerticalSwipeMode
import dev.gyro.feature.player.effectiveGestureConfig
import dev.gyro.feature.player.PlayerScrubState
import androidx.compose.ui.geometry.Offset
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.gyro.core.model.PlayerGestureConfig

class PlayerGestureTest {

    @Test
    fun testDefaultConfigAlignsWithMxPlayerStandards() {
        val config = PlayerGestureConfig()
        assertFalse(config.isLocked)
        assertTrue(config.isPlaybackReadyForGestures)
        assertTrue(config.isVolumeEnabled)
        assertTrue(config.isBrightnessEnabled)
        assertTrue(config.isSeekEnabled)
        assertTrue(config.isZoomEnabled)
        assertTrue(config.isDoubleTapSeekEnabled)
        assertTrue(config.isDoubleTapPlayPauseEnabled)
        assertTrue(config.isLongPressSpeedEnabled)
        assertFalse(config.swapVolumeAndBrightness)
        assertEquals(10, config.doubleTapSeekSeconds)
        assertEquals(2.0f, config.longPressSpeed, 0.001f)
        assertEquals(72f, config.edgeExclusionPx, 0.001f)
        assertEquals(1.0f, config.volumeSensitivity, 0.001f)
        assertEquals(1.0f, config.brightnessSensitivity, 0.001f)
        assertEquals(1.0f, config.seekSensitivity, 0.001f)
        assertEquals(450L, config.longPressTimeoutMs)
        assertEquals(320L, config.doubleTapTimeoutMs)
        assertEquals(260L, config.singleTapDelayMs)
    }

    @Test
    fun errorAndInitLeaveOnlyTapAndConfiguredVerticalMode() {
        val config = effectiveGestureConfig(
            base = PlayerGestureConfig(verticalSwipeMode = VerticalSwipeMode.BRIGHTNESS_AND_VOLUME),
            gesturesEnabled = true,
            locked = false,
            playbackReadyForGestures = false,
        )
        assertFalse(config.isPlaybackReadyForGestures)
        assertFalse(config.isSeekEnabled)
        assertFalse(config.isVolumeEnabled)
        assertFalse(config.isBrightnessEnabled)
        assertFalse(config.isDoubleTapSeekEnabled)
        assertFalse(config.isDoubleTapPlayPauseEnabled)
        assertFalse(config.isLongPressSpeedEnabled)
        assertFalse(config.isZoomEnabled)
        // Keep the user's mode. If it is SWITCH_VIDEO the pager still scrolls; if it is
        // BRIGHTNESS_AND_VOLUME the disabled handlers leave the drag alone - no silent override.
        assertEquals(VerticalSwipeMode.BRIGHTNESS_AND_VOLUME, config.verticalSwipeMode)
    }

    @Test
    fun errorAndInitKeepConfiguredFeedSwipe() {
        val config = effectiveGestureConfig(
            base = PlayerGestureConfig(verticalSwipeMode = VerticalSwipeMode.SWITCH_VIDEO),
            gesturesEnabled = true,
            locked = false,
            playbackReadyForGestures = false,
        )
        assertEquals(VerticalSwipeMode.SWITCH_VIDEO, config.verticalSwipeMode)
        assertFalse(config.isPlaybackReadyForGestures)
    }

    @Test
    fun readyPlaybackRestoresAllConfiguredGestures() {
        val base = PlayerGestureConfig(
            isZoomEnabled = false,
            verticalSwipeMode = VerticalSwipeMode.BRIGHTNESS_AND_VOLUME,
        )
        val config = effectiveGestureConfig(
            base = base,
            gesturesEnabled = true,
            locked = false,
            playbackReadyForGestures = true,
        )
        assertTrue(config.isPlaybackReadyForGestures)
        assertTrue(config.isSeekEnabled)
        assertFalse(config.isZoomEnabled)
        assertEquals(VerticalSwipeMode.BRIGHTNESS_AND_VOLUME, config.verticalSwipeMode)
    }

    @Test
    fun testCustomConfigTogglesAndSwapping() {
        val config = PlayerGestureConfig(
            isVolumeEnabled = false,
            swapVolumeAndBrightness = true,
            doubleTapSeekSeconds = 15,
            longPressSpeed = 3.0f,
            volumeSensitivity = 1.5f
        )
        assertFalse(config.isVolumeEnabled)
        assertTrue(config.swapVolumeAndBrightness)
        assertEquals(15, config.doubleTapSeekSeconds)
        assertEquals(3.0f, config.longPressSpeed, 0.001f)
        assertEquals(1.5f, config.volumeSensitivity, 0.001f)
    }

    @Test
    fun testPlayerGestureElementLifecycleAndEquality() {
        val config1 = PlayerGestureConfig(isLocked = false)
        val config2 = PlayerGestureConfig(isLocked = true)

        var singleTapCount = 0
        val callbacks1 = object : PlayerGestureCallbacks {
            override fun onSingleTap() { singleTapCount++ }
        }
        val callbacks2 = object : PlayerGestureCallbacks {
            override fun onSingleTap() { singleTapCount += 2 }
        }

        val element1 = PlayerGestureElement(config1, callbacks1)
        val element2 = PlayerGestureElement(config1, callbacks1)
        val element3 = PlayerGestureElement(config2, callbacks2)

        assertEquals(element1, element2)
        assertEquals(element1.hashCode(), element2.hashCode())
        assertFalse(element1 == element3)

        // Node creation and update
        val node = element1.create()
        assertEquals(config1, node.config)

        element3.update(node)
        assertEquals(config2, node.config)
    }

    @Test
    fun testDefaultPlayerGestureCallbacksSeekMath() {
        var relativeSeekDelta = 0L
        var hudState: GestureHudState = GestureHudState.Idle
        val scrubState = PlayerScrubState()

        val callbacks = DefaultPlayerGestureCallbacks(
            context = null,
            currentPosMs = { 10_000L },
            durationMs = { 100_000L },
            scrubState = scrubState,
            zoomScale = { 1.0f },
            onZoomChange = { _, _, _, _, _ -> },
            onResetZoom = {},
            onSettleZoom = {},
            onSingleTap = {},
            onDoubleTapSeek = { delta -> relativeSeekDelta = delta },
            onDoubleTapPlayPause = {},
            onFastForwardStart = {},
            onFastForwardEnd = {},
            onHudStateChange = { state -> hudState = state }
        )

        // Start scrub at 10s of 100s -> fraction = 0.1
        callbacks.onSeekStart(10_000L)
        assertTrue(scrubState.isActive)
        assertEquals(0.1f, scrubState.fraction, 0.001f)

        // Update scrub to 50s -> fraction = 0.5
        callbacks.onSeekUpdate(50_000L, 40_000L, 100_000L)
        assertEquals(0.5f, scrubState.fraction, 0.001f)
        assertTrue(hudState is GestureHudState.Seek)
        val seekHud = hudState as GestureHudState.Seek
        assertEquals(50_000L, seekHud.targetMs)
        assertEquals(40_000L, seekHud.deltaMs)
        assertEquals(100_000L, seekHud.totalMs)

        // End scrub at 50s -> commits relative seek of 50s - 10s = +40s
        callbacks.onSeekEnd(50_000L)
        assertFalse(scrubState.isActive)
        assertEquals(40_000L, relativeSeekDelta)
    }

    @Test
    fun testDefaultPlayerGestureCallbacksZoomDelegation() {
        var recordedZoom = 0f
        var recordedPan = Offset.Zero
        var recordedCentroid = Offset.Zero
        var recordedIsPinch = false
        var resetZoomCalled = false
        var settleZoomCalled = false

        val callbacks = DefaultPlayerGestureCallbacks(
            context = null,
            currentPosMs = { 0L },
            durationMs = { 0L },
            scrubState = null,
            zoomScale = { 2.5f },
            onZoomChange = { zoom, pan, centroid, isPinch, _ ->
                recordedZoom = zoom
                recordedPan = pan
                recordedCentroid = centroid
                recordedIsPinch = isPinch
            },
            onResetZoom = { resetZoomCalled = true },
            onSettleZoom = { settleZoomCalled = true },
            onSingleTap = {},
            onDoubleTapSeek = {},
            onDoubleTapPlayPause = {},
            onFastForwardStart = {},
            onFastForwardEnd = {},
            onHudStateChange = {}
        )

        assertEquals(2.5f, callbacks.getZoomScale(), 0.001f)

        callbacks.onZoomPan(1.2f, Offset(10f, 20f), Offset(300f, 400f), true)
        assertEquals(1.2f, recordedZoom, 0.001f)
        assertEquals(Offset(10f, 20f), recordedPan)
        assertEquals(Offset(300f, 400f), recordedCentroid)
        assertTrue(recordedIsPinch)

        callbacks.onResetZoom()
        assertTrue(resetZoomCalled)

        callbacks.onSettleZoom()
        assertTrue(settleZoomCalled)
    }

    @Test
    fun testDefaultPlayerGestureCallbacksVerticalSwitchDelegation() {
        var startCalled = false
        var recordedDeltaY = 0f
        var endRecordedDeltaY = 0f

        val callbacks = DefaultPlayerGestureCallbacks(
            context = null,
            currentPosMs = { 0L },
            durationMs = { 0L },
            scrubState = null,
            zoomScale = { 1.0f },
            onZoomChange = { _, _, _, _, _ -> },
            onResetZoom = {},
            onSettleZoom = {},
            onSingleTap = {},
            onDoubleTapSeek = {},
            onDoubleTapPlayPause = {},
            onFastForwardStart = {},
            onFastForwardEnd = {},
            onHudStateChange = {},
            onVerticalSwitchDragStart = { startCalled = true },
            onVerticalSwitchDragUpdate = { recordedDeltaY = it },
            onVerticalSwitchDragEnd = { endRecordedDeltaY = it }
        )

        callbacks.onVerticalSwitchDragStart()
        assertTrue(startCalled)

        callbacks.onVerticalSwitchDragUpdate(-150f)
        assertEquals(-150f, recordedDeltaY, 0.001f)

        callbacks.onVerticalSwitchDragEnd(-200f)
        assertEquals(-200f, endRecordedDeltaY, 0.001f)
    }

    @Test
    fun testDefaultPlayerGestureCallbacksVolumeGestureStopsAtSystemMaximum() {
        var systemVol = 15
        val audioManager = mockk<AudioManager>(relaxed = true)
        every { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } returns 15
        every { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) } answers { systemVol }
        every { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, any(), any()) } answers {
            systemVol = secondArg()
        }
        val fakeContext = object : ContextWrapper(null) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.AUDIO_SERVICE) audioManager else null
        }

        var latestHud: GestureHudState = GestureHudState.Idle
        val callbacks = DefaultPlayerGestureCallbacks(
            context = fakeContext,
            currentPosMs = { 0L },
            durationMs = { 0L },
            scrubState = null,
            zoomScale = { 1.0f },
            onZoomChange = { _, _, _, _, _ -> },
            onResetZoom = {},
            onSettleZoom = {},
            onSingleTap = {},
            onDoubleTapSeek = {},
            onDoubleTapPlayPause = {},
            onFastForwardStart = {},
            onFastForwardEnd = {},
            onHudStateChange = { latestHud = it }
        )

        callbacks.onVolumeStart()
        assertEquals(GestureHudState.Volume(percent = 100, volumeRatio = 1.0f), latestHud)

        // Swiping past 100% must not reach for software gain: the stream stays at maximum.
        callbacks.onVolumeUpdate(0.5f)
        assertEquals(15, systemVol)
        assertEquals(GestureHudState.Volume(percent = 100, volumeRatio = 1.0f), latestHud)

        callbacks.onVolumeUpdate(-0.4f)
        assertEquals(9, systemVol)
        val sixty = latestHud as GestureHudState.Volume
        assertEquals(60, sixty.percent)
        assertEquals(0.6f, sixty.volumeRatio, 0.001f)

        callbacks.onVolumeUpdate(-1.0f)
        assertEquals(0, systemVol)
        assertEquals(GestureHudState.Volume(percent = 0, volumeRatio = 0.0f), latestHud)
    }

    @Test
    fun testDefaultPlayerGestureCallbacksIgnoresFastForwardWhenPaused() {
        var playing = false
        var startedSpeed: Float? = null
        val callbacks = DefaultPlayerGestureCallbacks(
            context = null,
            currentPosMs = { 0L },
            durationMs = { 0L },
            scrubState = null,
            zoomScale = { 1.0f },
            onZoomChange = { _, _, _, _, _ -> },
            onResetZoom = {},
            onSettleZoom = {},
            onSingleTap = {},
            onDoubleTapSeek = {},
            onDoubleTapPlayPause = {},
            onFastForwardStart = { startedSpeed = it },
            onFastForwardEnd = {},
            onHudStateChange = {},
            isPlaying = { playing },
        )

        assertFalse(callbacks.isPlaying())
        callbacks.onFastForwardStart(2.0f)
        assertEquals(null, startedSpeed)

        playing = true
        assertTrue(callbacks.isPlaying())
        callbacks.onFastForwardStart(2.0f)
        assertEquals(2.0f, startedSpeed ?: 0f, 0.001f)
    }
}
