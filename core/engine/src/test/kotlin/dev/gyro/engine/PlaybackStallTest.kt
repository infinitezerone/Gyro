package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.session.MediaLoadCoordinator
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackStallTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildEngine(
        bridge: FakeMpvNativeBridge,
        dispatcher: CoroutineDispatcher,
    ): GyroPlayerEngine {
        val filesDir = tempFolder.newFolder("stall_${System.nanoTime()}")
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        return GyroPlayerEngine(
            context = context,
            bridge = bridge,
            ioDispatcher = dispatcher,
            defaultDispatcher = dispatcher,
        )
    }

    @Test
    fun `a local load with no signal fails as NO_DATA and stops the stalled load when core is alive`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/wedged.mp4")

            assertTrue(engine.state.value.session is SessionPhase.Submitting)
            assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)

            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS)
            runCurrent()
            assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)

            // One poll later the local window is spent, long before the network bound.
            advanceTimeBy(1_000)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.NO_DATA, verdict?.trigger)
            assertTrue(bridge.commands.any { it.firstOrNull() == "stop" })
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a local load with no signal and unresponsive core fails as CORE_UNRESPONSIVE without queueing stop`() = runTest {
        val bridge = FakeMpvNativeBridge(coreResponsive = false)
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/wedged.mp4")

            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS + 1_000)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.CORE_UNRESPONSIVE, verdict?.trigger)
            assertTrue(bridge.commands.none { it.firstOrNull() == "stop" })
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a network load keeps the long window even when a local one would have given up`() = runTest {
        val engine = buildEngine(FakeMpvNativeBridge(), StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("https://cdn.example.com/stream.m3u8")

            // A slow stream may legitimately take longer than a local file: mpv's own
            // network-timeout alone exceeds the local window.
            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS + 1_000)
            runCurrent()
            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)

            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS)
            runCurrent()
            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a load that keeps delivering data is never failed as a stall`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("https://cdn.example.com/stream.m3u8")

            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS / 2)
            // The source is slow, not dead: the demuxer cache reports throughput.
            bridge.emitPropertyLong("cache-speed", 4_096L)
            runCurrent()

            // Past the first deadline the window is re-armed because data moved.
            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS)
            runCurrent()
            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)

            // With no further movement the stale value only bought one window, so the next
            // deadline still fails instead of masking a hang.
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a playing file that never presents a frame is reported as a decoder failure`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/blind.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()

            // Loaded, unpaused, yet the clock never starts and no frame arrives: exactly the shape
            // of a vendor decoder that silently produces nothing. The generic stall verdict would
            // be wrong here (the core is answering), so it must be a decoder failure.
            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS + 1)
            runCurrent()
            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)

            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.NO_PICTURE, verdict?.trigger)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a failed render backend is never reported as a decoder that presents nothing`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/black-screen.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()

            // 渲染上下文建不出来时，"已加载但没有首帧"是必然现象而非解码故障；这里判超时
            // 只会在后端失败卡片下面再叠一张误归因的播放错误卡。
            bridge.renderBackendFailureResult = -20
            advanceTimeBy(
                MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS +
                    MediaLoadCoordinator.STALL_TIMEOUT_MS
            )
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a file whose clock advances but never presents a frame is still a decoder failure`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/audio-only-output.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()

            // The classic silent failure: mpv decodes audio and the clock runs, while the video
            // output never presents anything. Position movement must not be mistaken for health.
            bridge.emitPropertyDouble("time-pos", 1.0)
            runCurrent()

            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS + 1_000)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.NO_PICTURE, verdict?.trigger)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a loaded file that presents its first frame is left alone`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/loaded.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()
            bridge.emitEvent(MpvNativeBridge.Event.FIRST_FRAME)

            advanceTimeBy(MediaLoadCoordinator.STALL_TIMEOUT_MS + 1)
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a paused file that has not presented a frame yet is not judged`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/paused.mp4")
            // Opened, but the user paused before the first frame: an idle clock here is expected.
            bridge.emitPropertyFlag("pause", true)
            bridge.emitFileLoaded()

            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS * 4L)
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `commandIfEpoch drops stale stop commands when epoch has advanced`() {
        val bridge = FakeMpvNativeBridge()
        val epoch1 = bridge.nextEpoch()

        bridge.commandIfEpoch(epoch1, arrayOf("stop"))
        assertEquals(1, bridge.commands.count { it == listOf("stop") })

        bridge.nextEpoch()
        bridge.commandIfEpoch(epoch1, arrayOf("stop"))
        assertEquals(1, bridge.commands.count { it == listOf("stop") })
    }

    @Test
    fun `a network stream actively buffering before first frame is not judged as NO_PICTURE`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("https://cdn.example.com/slow_4k.mkv")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()
            runCurrent()

            // Simulate slow network buffering every few seconds without advancing the playback clock.
            repeat(5) { step ->
                advanceTimeBy(4_000L)
                bridge.emitPropertyLong("cache-speed", 500_000L + step * 100L)
                runCurrent()
            }

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `a headless background load without a surface never triggers NO_PICTURE`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.setBackgroundPlaybackAllowed(true)
            engine.load("file:///tmp/background.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded()
            bridge.emitPropertyDouble("time-pos", 2.0)
            runCurrent()

            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS + 2_000L)
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `an audio-only track list never triggers NO_PICTURE`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/audio.flac")
            bridge.emitPropertyFlag("pause", false)
            bridge.properties["track-list/count"] = 1L
            bridge.properties["track-list/0/id"] = 1L
            bridge.properties["track-list/0/type"] = "audio"
            bridge.properties["track-list/0/selected"] = true
            bridge.emitTracksChanged()
            bridge.emitFileLoaded(hwdec = "")
            bridge.emitPropertyDouble("time-pos", 2.0)
            runCurrent()

            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS + 2_000L)
            runCurrent()

            assertNotEquals(PlaybackState.ERROR, engine.playbackState.value)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `CORE_UNRESPONSIVE sets wedgedUnderHardware only when file loaded under hardware decode`() = runTest {
        val bridgeBeforeLoad = FakeMpvNativeBridge(coreResponsive = false)
        val engineBeforeLoad = buildEngine(bridgeBeforeLoad, StandardTestDispatcher(testScheduler))
        try {
            engineBeforeLoad.warmUp()
            engineBeforeLoad.attachSurface(Any())
            engineBeforeLoad.load("file:///tmp/pre_load.mp4")

            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS + 1_000L)
            runCurrent()

            val preLoadError = engineBeforeLoad.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.CORE_UNRESPONSIVE, preLoadError?.trigger)
            assertEquals(false, preLoadError?.wedgedUnderHardware)
        } finally {
            engineBeforeLoad.release()
        }

        val bridgeDuringHw = FakeMpvNativeBridge(coreResponsive = false)
        val engineDuringHw = buildEngine(bridgeDuringHw, StandardTestDispatcher(testScheduler))
        try {
            engineDuringHw.warmUp()
            engineDuringHw.setBackgroundPlaybackAllowed(true)
            engineDuringHw.load("file:///tmp/hw_load.mp4")
            bridgeDuringHw.emitPropertyFlag("pause", false)
            bridgeDuringHw.emitFileLoaded(hwdec = "mediacodec")
            runCurrent()

            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS + 1_000L)
            runCurrent()

            val hwError = engineDuringHw.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.CORE_UNRESPONSIVE, hwError?.trigger)
            assertEquals(true, hwError?.wedgedUnderHardware)
        } finally {
            engineDuringHw.release()
        }
    }

    @Test
    fun `cache-buffering-state updates diagnostics percentage clamped and resets on FILE_LOADED`() = runTest {
        val bridge = FakeMpvNativeBridge()
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("https://cdn.example.com/stream.mkv")
            runCurrent()

            bridge.emitPropertyLong("cache-buffering-state", 68L)
            runCurrent()
            assertEquals(68, engine.diagnostics.value.cacheBufferingPercent)

            bridge.emitPropertyLong("cache-buffering-state", 140L)
            runCurrent()
            assertEquals(100, engine.diagnostics.value.cacheBufferingPercent)

            bridge.emitFileLoaded()
            runCurrent()
            assertEquals(0, engine.diagnostics.value.cacheBufferingPercent)
        } finally {
            engine.release()
        }
    }

    @Test
    fun `NO_PICTURE timeout promotes to CORE_UNRESPONSIVE with wedgedUnderHardware when core stops answering`() = runTest {
        val bridge = FakeMpvNativeBridge(coreResponsive = false)
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/hw_surface_wedge.mp4")
            bridge.emitPropertyFlag("pause", false)
            bridge.emitFileLoaded(hwdec = "mediacodec")
            runCurrent()

            advanceTimeBy(MediaLoadCoordinator.NO_PICTURE_TIMEOUT_MS + 1_000L)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.CORE_UNRESPONSIVE, verdict?.trigger)
            assertEquals(true, verdict?.wedgedUnderHardware)
            assertTrue(bridge.commands.none { it.firstOrNull() == "stop" })
        } finally {
            engine.release()
        }
    }

    @Test
    fun `native FILE_LOADED unlocks wedgedUnderHardware even when event queue delays SessionPhase Loaded`() = runTest {
        val bridge = FakeMpvNativeBridge(coreResponsive = false)
        val engine = buildEngine(bridge, StandardTestDispatcher(testScheduler))
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.setHwdec(HwdecMode.HARDWARE_DIRECT)
            engine.load("file:///tmp/hw_queue_blocked.mp4")
            engine.loadCoordinator.onNativeFileLoaded(bridge.currentEpoch())

            advanceTimeBy(MediaLoadCoordinator.LOCAL_STALL_TIMEOUT_MS + 1_000L)
            runCurrent()

            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            val verdict = engine.state.value.error as? PlaybackError.NoProgress
            assertEquals(NoProgressCause.CORE_UNRESPONSIVE, verdict?.trigger)
            assertEquals(true, verdict?.wedgedUnderHardware)
        } finally {
            engine.release()
        }
    }
}
