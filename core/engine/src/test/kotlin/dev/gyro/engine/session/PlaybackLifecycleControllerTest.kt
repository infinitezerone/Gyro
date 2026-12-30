package dev.gyro.engine.session

import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.audio.AudioFocusController
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.state.PlaybackStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackLifecycleControllerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var store: PlaybackStore
    private lateinit var controller: PlaybackLifecycleController
    private var audioFocusGranted = true
    private var abandonCalled = false
    private var releaseCalled = false

    private val fakeAudioFocus = object : AudioFocusController {
        override fun requestPlay(): Boolean = audioFocusGranted
        override fun notifyUserPaused() {}
        override fun abandon() { abandonCalled = true }
        override fun reset() {}
        override fun release() { releaseCalled = true }
    }

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        store = PlaybackStore()
        controller = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 1000L },
            getRequestedTitle = { "" }
        )
    }

    @Test
    fun play_whenAudioFocusGranted_setsPauseFalse() {
        audioFocusGranted = true
        controller.play()
        assertEquals(false, bridge.properties["pause"])
    }

    @Test
    fun play_whenAudioFocusDenied_suppressesPlayback() {
        audioFocusGranted = false
        controller.play()
        assertFalse(bridge.properties.containsKey("pause"))
    }

    @Test
    fun pause_setsPauseTrue() {
        controller.pause()
        assertEquals(true, bridge.properties["pause"])
    }

    @Test
    fun togglePlayPause_switchesStateCorrectly() {
        store.update { it.copy(isPlaying = true) }
        controller.togglePlayPause()
        assertEquals(true, bridge.properties["pause"])

        store.update { it.copy(isPlaying = false) }
        controller.togglePlayPause()
        assertEquals(false, bridge.properties["pause"])
    }

    @Test
    fun setSpeed_clampsAndDispatches() {
        controller.setSpeed(1.5f)
        assertEquals(1.5, bridge.properties["speed"] as Double, 0.001)

        controller.setSpeed(10.0f)
        assertEquals(4.0, bridge.properties["speed"] as Double, 0.001)

        controller.setSpeed(0.1f)
        assertEquals(0.25, bridge.properties["speed"] as Double, 0.001)
    }

    @Test
    fun onEvent_lifecycleAndProperties_updateStore() {
        controller.onEvent(MpvEvent.FlagProperty("pause", false))
        assertTrue(store.current.isPlaying)
        assertEquals(PlaybackState.READY, store.current.playbackState)

        controller.onEvent(MpvEvent.FlagProperty("pause", true))
        assertFalse(store.current.isPlaying)

        controller.onEvent(MpvEvent.FlagProperty("paused-for-cache", true))
        assertEquals(PlaybackState.BUFFERING, store.current.playbackState)

        controller.onEvent(MpvEvent.DoubleProperty("speed", 1.75))
        assertEquals(1.75f, store.current.speed, 0.001f)

        controller.onEvent(MpvEvent.LongProperty("frame-drop-count", 42L))
        assertEquals(42L, store.diagnostics.value.droppedFrames)

        controller.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.END_FILE))
        assertEquals(PlaybackState.ENDED, store.current.playbackState)
        assertFalse(store.current.isPlaying)

        controller.abandonAudioFocus()
        assertTrue(abandonCalled)

        controller.release()
        assertTrue(releaseCalled)
    }

    @Test
    fun desync_reconcilesTerminalStateFromMpvProperties() {
        store.update {
            it.copy(
                session = SessionPhase.Loaded("/tmp/a.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = true
            )
        }
        // The END_FILE transition was dropped on the way in; the flag is the only surviving trace.
        bridge.setPropertyBoolean("eof-reached", true)

        controller.onEvent(MpvEvent.Desync(droppedEvents = 2))

        assertEquals(PlaybackState.ENDED, store.current.playbackState)
        assertFalse(store.current.isPlaying)
    }

    @Test
    fun desync_withoutTerminalStateAdoptsMpvPauseFlag() {
        store.update {
            it.copy(
                session = SessionPhase.Loaded("/tmp/a.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = false
            )
        }
        bridge.setPropertyBoolean("eof-reached", false)
        bridge.setPropertyBoolean("idle-active", false)
        bridge.setPropertyBoolean("pause", false)

        controller.onEvent(MpvEvent.Desync())

        assertTrue(store.current.isPlaying)
        assertEquals(PlaybackState.READY, store.current.playbackState)
    }

    @Test
    fun desync_ignoredWhileSessionIsNotLoaded() {
        bridge.setPropertyBoolean("eof-reached", true)

        controller.onEvent(MpvEvent.Desync())

        assertEquals(PlaybackState.IDLE, store.current.playbackState)
    }

    @Test
    fun play_whenEnded_replaysFromBeginning() {
        var replayInvoked = false
        val replayController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 10_000L },
            onReplay = { replayInvoked = true }
        )
        store.update { it.copy(playbackState = PlaybackState.ENDED, durationMs = 10_000L) }

        replayController.play()

        assertTrue(replayInvoked)
        assertEquals(PlaybackState.READY, store.current.playbackState)
        assertEquals(false, bridge.properties["pause"])
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun seeking_under500ms_doesNotEnterBuffering() = runTest {
        val seekController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("http://example.com/v.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = true,
            )
        }

        seekController.onEvent(MpvEvent.FlagProperty("seeking", true))
        advanceTimeBy(499)
        assertEquals(PlaybackState.READY, store.current.playbackState)

        seekController.onEvent(MpvEvent.FlagProperty("seeking", false))
        advanceTimeBy(500)
        assertEquals(PlaybackState.READY, store.current.playbackState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun seeking_atOrAbove500ms_entersBufferingAndRestoresReadyWhenFinished() = runTest {
        val seekController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("http://example.com/v.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = false,
            )
        }

        seekController.onEvent(MpvEvent.FlagProperty("seeking", true))
        advanceTimeBy(499)
        runCurrent()
        assertEquals(PlaybackState.READY, store.current.playbackState)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(PlaybackState.BUFFERING, store.current.playbackState)

        seekController.onEvent(MpvEvent.FlagProperty("seeking", false))
        assertEquals(PlaybackState.READY, store.current.playbackState)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun seeking_endsWhilePausedForCache_keepsBufferingUntilCacheClears() = runTest {
        val seekController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("http://example.com/v.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = true,
            )
        }

        seekController.onEvent(MpvEvent.FlagProperty("seeking", true))
        advanceTimeBy(500)
        runCurrent()
        assertEquals(PlaybackState.BUFFERING, store.current.playbackState)

        seekController.onEvent(MpvEvent.FlagProperty("paused-for-cache", true))
        seekController.onEvent(MpvEvent.FlagProperty("seeking", false))
        assertEquals(PlaybackState.BUFFERING, store.current.playbackState)

        seekController.onEvent(MpvEvent.FlagProperty("paused-for-cache", false))
        assertEquals(PlaybackState.READY, store.current.playbackState)
    }

    @Test
    fun registerObservers_observesEofReachedFlag() {
        controller.registerObservers()
        assertEquals(MpvNativeBridge.Format.FLAG, bridge.observedProperties["eof-reached"])
    }

    @Test
    fun eofReached_transitionsToEndedUnlessAbLoopActiveOrInError() {
        store.update {
            it.copy(
                session = SessionPhase.Loaded("file:///tmp/a.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = true,
            )
        }

        // Active A-B loop: eof-reached is handled by AbLoopController and must not end playback.
        store.update { it.copy(abLoopASeconds = 2.0, abLoopBSeconds = 8.0) }
        controller.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(PlaybackState.READY, store.current.playbackState)
        assertTrue(store.current.isPlaying)

        // Normal playback without A-B loop: keep-open=yes reports EOF via eof-reached=true.
        store.update { it.copy(abLoopASeconds = -1.0, abLoopBSeconds = -1.0) }
        controller.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(PlaybackState.ENDED, store.current.playbackState)
        assertFalse(store.current.isPlaying)

        // Seeking back or replaying clears eof-reached and returns state to READY.
        controller.onEvent(MpvEvent.FlagProperty("eof-reached", false))
        assertEquals(PlaybackState.READY, store.current.playbackState)

        // ERROR terminal state must not be overwritten by eof-reached.
        store.update { it.copy(playbackState = PlaybackState.ERROR, isPlaying = false) }
        controller.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(PlaybackState.ERROR, store.current.playbackState)
    }

    @Test
    fun beginFrameStep_suppressesTransientUnpauseFlickerUntilPausedOrPlayRequested() {
        var nowMs = 1_000L
        val stepController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            elapsedRealtimeMs = { nowMs },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("file:///tmp/a.mp4"),
                playbackState = PlaybackState.READY,
                isPlaying = true,
            )
        }

        stepController.beginFrameStep()
        assertFalse(store.current.isPlaying)

        // mpv emits pause=false briefly while decoding the stepped frame, then pause=true.
        nowMs += 50L
        stepController.onEvent(MpvEvent.FlagProperty("pause", false))
        assertFalse(store.current.isPlaying)

        nowMs += 50L
        stepController.onEvent(MpvEvent.FlagProperty("pause", true))
        assertFalse(store.current.isPlaying)

        // Explicit user play() cancels any remaining suppression immediately.
        stepController.beginFrameStep()
        stepController.play()
        stepController.onEvent(MpvEvent.FlagProperty("pause", false))
        assertTrue(store.current.isPlaying)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cacheSpeed_clearsAfterStaleWindowWithoutNewSpeedOrBufferGrowth() = runTest {
        val cacheController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )

        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 8_192L))
        assertEquals(8_192L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Remains visible just before the staleness window expires.
        advanceTimeBy(PlaybackLifecycleController.DEFAULT_CACHE_SPEED_STALE_TIMEOUT_MS - 1L)
        runCurrent()
        assertEquals(8_192L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Flat cache duration / buffering percent must NOT keep stale speed alive.
        cacheController.onEvent(MpvEvent.DoubleProperty("demuxer-cache-duration", 0.0))
        cacheController.onEvent(MpvEvent.LongProperty("cache-buffering-state", 0L))
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(0L, store.diagnostics.value.cacheSpeedBytesPerSec)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cacheSpeed_staysAliveWhileBufferGrowsThenClearsOnceStalled() = runTest {
        val cacheController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )

        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 8_192L))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(8_192L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Forward cache duration grows: refreshes the staleness window even if cache-speed stayed flat.
        cacheController.onEvent(MpvEvent.DoubleProperty("demuxer-cache-duration", 1.5))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(8_192L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Caching percentage grows: refreshes the window again.
        cacheController.onEvent(MpvEvent.LongProperty("cache-buffering-state", 35L))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(8_192L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Once both stop growing, speed zeroes after the full stale window.
        advanceTimeBy(PlaybackLifecycleController.DEFAULT_CACHE_SPEED_STALE_TIMEOUT_MS)
        runCurrent()
        assertEquals(0L, store.diagnostics.value.cacheSpeedBytesPerSec)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cacheSpeed_resetsImmediatelyOnZeroOrFileLoadedAndCancelsDecayJob() = runTest {
        val cacheController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            scopeProvider = { this },
        )

        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 16_384L))
        assertEquals(16_384L, store.diagnostics.value.cacheSpeedBytesPerSec)

        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 0L))
        assertEquals(0L, store.diagnostics.value.cacheSpeedBytesPerSec)

        // Pending timer from earlier file must not wipe speed emitted after a new load.
        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 4_096L))
        advanceTimeBy(2_000L)
        runCurrent()
        cacheController.onLoadStarted()
        assertEquals(0L, store.diagnostics.value.cacheSpeedBytesPerSec)

        cacheController.onEvent(MpvEvent.LongProperty("cache-speed", 32_768L))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(32_768L, store.diagnostics.value.cacheSpeedBytesPerSec)

        cacheController.release()
    }

    @Test
    fun prematureEof_pausesWithoutMarkingEnded() {
        val prematureController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 356_770L },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("https://cdn.example/video.mp4"),
                durationMs = 978_048L,
                playbackState = PlaybackState.BUFFERING,
                isPlaying = true,
            )
        }

        prematureController.onEvent(MpvEvent.FlagProperty("eof-reached", true))

        assertEquals(PlaybackState.READY, store.current.playbackState)
        assertFalse(store.current.isPlaying)
    }

    @Test
    fun streamError_transitionsLoadedToErrorAndEmitsRetryableFact() {
        val facts = mutableListOf<dev.gyro.engine.model.PlaybackFact>()
        val streamController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 356_770L },
            onFact = { facts.add(it) },
        )
        store.update {
            it.copy(
                session = SessionPhase.Loaded("https://cdn.example/video.mp4"),
                durationMs = 978_048L,
                playbackState = PlaybackState.READY,
                isPlaying = true,
                hwdecCurrent = "mediacodec",
            )
        }

        streamController.onEvent(MpvEvent.StreamError("transfer failed: SSL connect error"))

        assertEquals(PlaybackState.ERROR, store.current.playbackState)
        assertFalse(store.current.isPlaying)
        assertTrue(store.current.session is SessionPhase.Failed)
        val fact = facts.single() as dev.gyro.engine.model.PlaybackFact.EndFileError
        assertTrue(fact.afterFileLoaded)
        assertEquals(0, fact.mpvErrorCode)
        assertTrue(fact.detail.orEmpty().contains("SSL connect error"))
    }

    @Test
    fun preOpenStreamError_isAttachedToSubsequentEndFileError() {
        val facts = mutableListOf<dev.gyro.engine.model.PlaybackFact>()
        val preOpenController = PlaybackLifecycleController(
            bridge = bridge,
            store = store,
            audioFocusManager = fakeAudioFocus,
            getTimePosMs = { 0L },
            onFact = { facts.add(it) },
        )
        store.update {
            it.copy(
                session = SessionPhase.Submitting("https://cdn.example/video.mp4"),
                playbackState = PlaybackState.BUFFERING,
                isPlaying = true,
            )
        }

        preOpenController.onEvent(MpvEvent.StreamError("error: SSL connect error"))
        assertTrue(facts.isEmpty())

        preOpenController.onEvent(
            MpvEvent.EndFile(reason = MpvNativeBridge.EndReason.ERROR, error = -13),
        )
        val fact = facts.single() as dev.gyro.engine.model.PlaybackFact.EndFileError
        assertFalse(fact.afterFileLoaded)
        assertEquals(-13, fact.mpvErrorCode)
        assertTrue(fact.detail.orEmpty().contains("SSL connect error"))
    }
}
