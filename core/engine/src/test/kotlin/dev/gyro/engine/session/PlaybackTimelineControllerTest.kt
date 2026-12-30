package dev.gyro.engine.session

import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.tracks.TrackAndChapterManager
import dev.gyro.engine.video.GeometrySessionState
import dev.gyro.engine.video.VideoGeometryCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackTimelineControllerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var store: PlaybackStore
    private lateinit var geometry: VideoGeometryCoordinator
    private lateinit var trackManager: TrackAndChapterManager
    private lateinit var timeline: PlaybackTimelineController
    private var nowMs = 10_000L

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        store = PlaybackStore()
        geometry = VideoGeometryCoordinator(bridge, store)
        trackManager = TrackAndChapterManager(bridge, store)
        nowMs = 10_000L
        timeline = PlaybackTimelineController(
            bridge = bridge,
            geometry = geometry,
            trackManager = trackManager,
            elapsedRealtimeMs = { nowMs },
            store = store,
        )
    }

    @Test
    fun initialStateAndLoadedFlag_followGeometryWithoutIssuingSeeks() {
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(0L, timeline.durationMs.value)
        assertEquals(0L, timeline.bufferedPosMs.value)
        assertFalse(timeline.isFileLoaded)

        geometry.onSwitchStarted("test://video", 0L)
        assertFalse(timeline.isFileLoaded)
        fileLoaded()
        assertTrue(geometry.sessionState.value is GeometrySessionState.Demuxed)
        assertTrue(timeline.isFileLoaded)
        geometry.onFirstFramePresented()
        assertTrue(timeline.isFileLoaded)
        geometry.onSessionEnded()
        assertFalse(timeline.isFileLoaded)
        geometry.reset()
        assertFalse(timeline.isFileLoaded)
        assertTrue(bridge.commands.isEmpty())
    }

    @Test
    fun propertyReports_convertToNonNegativeMillisecondsAndClampBufferToDisplay() {
        timeline.onPositionChanged(1.2345)
        timeline.onDurationChanged(12.3456)
        timeline.onBufferedPositionChanged(4.5678)
        assertEquals(1234L, timeline.timePosMs.value)
        assertEquals(12345L, timeline.durationMs.value)
        assertEquals(4567L, timeline.bufferedPosMs.value)

        timeline.onPositionChanged(-2.0)
        timeline.onDurationChanged(-3.0)
        timeline.onBufferedPositionChanged(-4.0)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(0L, timeline.durationMs.value)
        assertEquals(0L, timeline.bufferedPosMs.value)

        fileLoaded()
        timeline.seekTo(8000L)
        timeline.onPositionChanged(1.0)
        timeline.onBufferedPositionChanged(2.0)
        assertEquals(8000L, timeline.bufferedPosMs.value)
        timeline.onBufferedPositionChanged(9.5)
        assertEquals(9500L, timeline.bufferedPosMs.value)
    }

    @Test
    fun absoluteSeek_publishesClampedTargetButSendsOriginalPosition() {
        fileLoaded()
        timeline.seekTo(5250L)
        assertEquals(5250L, timeline.timePosMs.value)
        timeline.seekTo(-2250L)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(
            listOf(listOf("seek", "5.25", "absolute"), listOf("seek", "-2.25", "absolute")),
            bridge.commands
        )
    }

    @Test
    fun lowerToleranceBoundary_rejects1501msAndAccepts1500msThenClearsPending() {
        fileLoaded()
        timeline.seekTo(10_000L)
        timeline.onPositionChanged(8.499)
        assertEquals(10_000L, timeline.timePosMs.value)
        timeline.onPositionChanged(8.5)
        assertEquals(8500L, timeline.timePosMs.value)
        timeline.onPositionChanged(1.0)
        assertEquals(1000L, timeline.timePosMs.value)
    }

    @Test
    fun upperToleranceBoundary_rejects1501msAndAccepts1500msThenClearsPending() {
        fileLoaded()
        timeline.seekTo(10_000L)
        timeline.onPositionChanged(11.501)
        assertEquals(10_000L, timeline.timePosMs.value)
        timeline.onPositionChanged(11.5)
        assertEquals(11_500L, timeline.timePosMs.value)
        timeline.onPositionChanged(20.0)
        assertEquals(20_000L, timeline.timePosMs.value)
    }

    @Test
    fun forwardAndBackwardSeeks_ignoreStaleReportsUntilLanding() {
        fileLoaded()
        timeline.onPositionChanged(2.0)
        timeline.seekTo(20_000L)
        timeline.onPositionChanged(2.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        timeline.onPositionChanged(20.25)
        assertEquals(20_250L, timeline.timePosMs.value)

        timeline.seekTo(3000L)
        timeline.onPositionChanged(20.25)
        assertEquals(3000L, timeline.timePosMs.value)
        timeline.onPositionChanged(3.25)
        assertEquals(3250L, timeline.timePosMs.value)
    }

    @Test
    fun seekTimeout_rejectsAt2499msAndAcceptsAt2500msAndAfter() {
        fileLoaded()
        timeline.seekTo(20_000L)
        nowMs += 2499L
        timeline.onPositionChanged(2.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        nowMs += 1L
        timeline.onPositionChanged(2.0)
        assertEquals(2000L, timeline.timePosMs.value)
        nowMs += 1L
        timeline.onPositionChanged(3.0)
        assertEquals(3000L, timeline.timePosMs.value)
    }

    @Test
    fun consecutiveAbsoluteSeeks_replaceTargetAndRestartTimeout() {
        fileLoaded()
        timeline.seekTo(10_000L)
        nowMs += 2400L
        timeline.seekTo(20_000L)
        nowMs += 100L
        timeline.onPositionChanged(10.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        nowMs += 2399L
        timeline.onPositionChanged(1.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        nowMs += 1L
        timeline.onPositionChanged(1.0)
        assertEquals(1000L, timeline.timePosMs.value)
        assertEquals(2, bridge.commands.size)
    }

    @Test
    fun relativeSeeks_accumulateOnDisplayedTargetAndSendUnclampedOffsets() {
        fileLoaded()
        timeline.seekTo(5000L)
        timeline.seekRelative(3000L)
        assertEquals(8000L, timeline.timePosMs.value)
        timeline.onPositionChanged(1.0)
        timeline.seekRelative(-2000L)
        assertEquals(6000L, timeline.timePosMs.value)
        timeline.seekRelative(-10_000L)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(
            listOf(
                listOf("seek", "5.0", "absolute"),
                listOf("seek", "3.0", "relative"),
                listOf("seek", "-2.0", "relative"),
                listOf("seek", "-10.0", "relative")
            ),
            bridge.commands
        )
    }

    @Test
    fun consecutiveRelativeSeeks_restartTimeout() {
        fileLoaded()
        timeline.seekRelative(10_000L)
        nowMs += 2400L
        timeline.seekRelative(10_000L)
        nowMs += 100L
        timeline.onPositionChanged(10.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        nowMs += 2399L
        timeline.onPositionChanged(1.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        nowMs += 1L
        timeline.onPositionChanged(1.0)
        assertEquals(1000L, timeline.timePosMs.value)
    }

    @Test
    fun relativeSeeks_whenNotLoadedAreIgnoredAndDoNotReplaceDeferredSeek() {
        timeline.onPositionChanged(2.0)
        timeline.seekTo(7000L)
        timeline.seekRelative(5000L)
        assertEquals(2000L, timeline.timePosMs.value)
        geometry.onSwitchStarted("test://video", 0L)
        timeline.seekRelative(-5000L)
        assertEquals(2000L, timeline.timePosMs.value)
        geometry.onSessionEnded()
        timeline.seekRelative(9000L)
        assertEquals(2000L, timeline.timePosMs.value)
        assertTrue(bridge.commands.isEmpty())

        fileLoaded()
        assertEquals(7000L, timeline.timePosMs.value)
        assertEquals(listOf(listOf("seek", "7.0", "absolute")), bridge.commands)
    }

    @Test
    fun deferredSeek_lastRequestIncludingZeroWinsAndIsConsumedOnlyOnce() {
        timeline.onPositionChanged(2.0)
        timeline.seekTo(5000L)
        timeline.seekTo(9000L)
        timeline.seekTo(0L)
        assertEquals(2000L, timeline.timePosMs.value)
        assertTrue(bridge.commands.isEmpty())

        fileLoaded()
        assertEquals(0L, timeline.timePosMs.value)
        timeline.onPositionChanged(0.25)
        fileLoaded()
        assertEquals(250L, timeline.timePosMs.value)
        assertEquals(listOf(listOf("seek", "0.0", "absolute")), bridge.commands)
    }

    @Test
    fun negativeDeferredSeek_replacesEarlierRequestWithoutIssuingACommand() {
        timeline.onLoadStarted(2000L)
        timeline.seekTo(5000L)
        timeline.seekTo(-250L)
        fileLoaded()
        fileLoaded()
        assertEquals(2000L, timeline.timePosMs.value)
        assertTrue(bridge.commands.isEmpty())
    }

    @Test
    fun loadStarted_resetsPositionDurationAndBufferPreventingStaleBufferLeak() {
        fileLoaded()
        timeline.onDurationChanged(100.0)
        timeline.onBufferedPositionChanged(50.0)
        timeline.seekTo(20_000L)

        geometry.onSwitchStarted("test://next", 4000L)
        timeline.onLoadStarted(4000L)
        assertEquals(4000L, timeline.timePosMs.value)
        assertEquals(0L, timeline.durationMs.value)
        assertEquals(4000L, timeline.bufferedPosMs.value)
        timeline.onPositionChanged(1.0)
        assertEquals(1000L, timeline.timePosMs.value)
        timeline.onLoadStarted(-500L)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(0L, timeline.bufferedPosMs.value)
        assertEquals(1, bridge.commands.size)
    }

    @Test
    fun loadStarted_preservesDeferredSeekAcrossPositionReset() {
        timeline.seekTo(9000L)
        geometry.onSwitchStarted("test://video", 3000L)
        timeline.onLoadStarted(3000L)
        assertEquals(3000L, timeline.timePosMs.value)
        assertTrue(bridge.commands.isEmpty())

        fileLoaded()
        assertEquals(9000L, timeline.timePosMs.value)
        fileLoaded()
        assertEquals(listOf(listOf("seek", "9.0", "absolute")), bridge.commands)
    }

    @Test
    fun loadCommandIssued_clearsOnlyDeferredSeekNotFlowsOrInFlightTarget() {
        timeline.onLoadStarted(2000L)
        timeline.onDurationChanged(100.0)
        timeline.onBufferedPositionChanged(50.0)
        timeline.seekTo(9000L)
        timeline.onLoadCommandIssued()
        assertEquals(2000L, timeline.timePosMs.value)
        assertEquals(100_000L, timeline.durationMs.value)
        assertEquals(50_000L, timeline.bufferedPosMs.value)
        fileLoaded()
        assertTrue(bridge.commands.isEmpty())
        assertEquals(2000L, timeline.timePosMs.value)

        timeline.seekTo(20_000L)
        timeline.onLoadCommandIssued()
        timeline.onPositionChanged(1.0)
        assertEquals(20_000L, timeline.timePosMs.value)
        assertEquals(100_000L, timeline.durationMs.value)
        assertEquals(50_000L, timeline.bufferedPosMs.value)
        assertEquals(listOf(listOf("seek", "20.0", "absolute")), bridge.commands)
    }

    @Test
    fun loadedChapterSeek_updatesPositionPropertyAndManagerWithoutAbsoluteCommand() {
        chapters(2.25, 20.5)
        fileLoaded()
        timeline.seekToChapter(0)
        assertEquals(2250L, timeline.timePosMs.value)
        assertEquals(0L, bridge.properties["chapter"])
        assertEquals(0, trackManager.currentChapter.value)
        timeline.seekToChapter(1)
        assertEquals(20_500L, timeline.timePosMs.value)
        assertEquals(1L, bridge.properties["chapter"])
        assertEquals(1, trackManager.currentChapter.value)
        timeline.onPositionChanged(2.25)
        assertEquals(20_500L, timeline.timePosMs.value)
        timeline.onPositionChanged(20.5)
        timeline.onPositionChanged(3.0)
        assertEquals(3000L, timeline.timePosMs.value)
        assertTrue(bridge.commands.isEmpty())
    }

    @Test
    fun invalidChapterIndices_leavePositionPropertyAndManagerUnchanged() {
        fileLoaded()
        timeline.onPositionChanged(3.0)
        timeline.seekToChapter(0)
        assertEquals(3000L, timeline.timePosMs.value)
        assertFalse(bridge.properties.containsKey("chapter"))
        assertEquals(-1, trackManager.currentChapter.value)

        chapters(2.0, 20.0)
        timeline.seekToChapter(1)
        for (index in listOf(-1, 2, Int.MAX_VALUE)) {
            timeline.seekToChapter(index)
            assertEquals(20_000L, timeline.timePosMs.value)
            assertEquals(1L, bridge.properties["chapter"])
            assertEquals(1, trackManager.currentChapter.value)
        }
        assertTrue(bridge.commands.isEmpty())
    }

    @Test
    fun deferredChapterSeek_storesLastValidTimeAndIssuesOneAbsoluteSeekAfterLoad() {
        chapters(2.25, 20.5)
        timeline.seekTo(5000L)
        timeline.seekToChapter(0)
        timeline.seekToChapter(1)
        timeline.seekToChapter(-1)
        timeline.seekToChapter(2)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(-1, trackManager.currentChapter.value)
        assertFalse(bridge.properties.containsKey("chapter"))
        assertTrue(bridge.commands.isEmpty())

        chapters(1.0, 40.0)
        fileLoaded()
        assertEquals(20_500L, timeline.timePosMs.value)
        fileLoaded()
        assertEquals(listOf(listOf("seek", "20.5", "absolute")), bridge.commands)
        assertEquals(-1, trackManager.currentChapter.value)
        assertFalse(bridge.properties.containsKey("chapter"))
    }

    @Test
    fun deferredAbsoluteSeek_overridesEarlierChapterRequest() {
        chapters(2.0, 20.0)
        timeline.seekToChapter(1)
        timeline.seekTo(7250L)
        fileLoaded()
        assertEquals(7250L, timeline.timePosMs.value)
        fileLoaded()
        assertEquals(listOf(listOf("seek", "7.25", "absolute")), bridge.commands)
        assertEquals(-1, trackManager.currentChapter.value)
        assertFalse(bridge.properties.containsKey("chapter"))
    }

    @Test
    fun deferredSeek_doesNotDependOnGeometrySubscriptionOrder() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            timeline.observeEvents(scope)
            timeline.seekTo(12_000L)
            geometry.observeEvents(scope)

            bridge.emitFileLoaded()

            assertEquals(listOf(listOf("seek", "12.0", "absolute")), bridge.commands)
            assertEquals(12_000L, timeline.timePosMs.value)
            assertTrue(timeline.isFileLoaded)
            bridge.emitFileLoaded()
            assertEquals(1, bridge.commands.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun eventSubscription_receivesTimelinePropertiesAndStopsAfterCancellation() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        timeline.observeEvents(scope)
        try {
            bridge.emitPropertyDouble("time-pos", 12.5)
            bridge.emitPropertyDouble("duration", 120.0)
            bridge.emitPropertyDouble("demuxer-cache-time", 30.0)
            assertEquals(12_500L, timeline.timePosMs.value)
            assertEquals(120_000L, timeline.durationMs.value)
            assertEquals(30_000L, timeline.bufferedPosMs.value)
        } finally {
            scope.cancel()
        }
        bridge.emitPropertyDouble("time-pos", 1.0)
        assertEquals(12_500L, timeline.timePosMs.value)
    }

    @Test
    fun reset_clearsLoadedStatePendingSeeksAndTimelineFlows() {
        // 1. Standalone timeline (geometry = null): reset() clears fileLoaded, pendingSeek, pendingSeekMs, and flows
        val standalone = PlaybackTimelineController(
            bridge = bridge,
            geometry = null,
            trackManager = trackManager,
            elapsedRealtimeMs = { nowMs },
        )
        standalone.onFileLoaded()
        assertTrue(standalone.isFileLoaded)
        standalone.onDurationChanged(120.0)
        standalone.onPositionChanged(35.0)
        standalone.onBufferedPositionChanged(60.0)
        standalone.seekTo(50_000L)

        standalone.reset()

        assertFalse(standalone.isFileLoaded)
        assertEquals(0L, standalone.timePosMs.value)
        assertEquals(0L, standalone.durationMs.value)
        assertEquals(0L, standalone.bufferedPosMs.value)

        // Pre-reset pendingSeek must not suppress incoming position updates
        standalone.onPositionChanged(1.5)
        assertEquals(1500L, standalone.timePosMs.value)

        // Deferred seek queued while unloaded before reset must not fire when file loads later
        bridge.commands.clear()
        standalone.reset()
        standalone.seekTo(10_000L)
        standalone.reset()
        standalone.onFileLoaded()
        assertTrue(bridge.commands.isEmpty())

        // 2. Coupled with geometry (matching GyroPlayerEngine.release() resetting all subsystems)
        fileLoaded()
        timeline.onDurationChanged(120.0)
        timeline.onPositionChanged(35.0)
        timeline.onBufferedPositionChanged(60.0)
        timeline.seekTo(50_000L)

        geometry.reset()
        timeline.reset()

        assertFalse(timeline.isFileLoaded)
        assertEquals(0L, timeline.timePosMs.value)
        assertEquals(0L, timeline.durationMs.value)
        assertEquals(0L, timeline.bufferedPosMs.value)

        timeline.onPositionChanged(1.5)
        assertEquals(1500L, timeline.timePosMs.value)

        bridge.commands.clear()
        timeline.seekTo(10_000L)
        timeline.reset()
        fileLoaded()
        assertTrue(bridge.commands.isEmpty())
    }

    @Test
    fun eofReached_snapsTimePosToDurationKeepsFileLoadedAndIgnoresTrailingTimePos() {
        fileLoaded()
        timeline.onDurationChanged(60.0)
        timeline.onPositionChanged(59.85)
        assertEquals(59_850L, timeline.timePosMs.value)

        // Active A-B loop must not snap to end of video when eof-reached fires.
        store.update { it.copy(abLoopASeconds = 5.0, abLoopBSeconds = 60.0) }
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(59_850L, timeline.timePosMs.value)

        // Normal EOF under keep-open=yes snaps timePosMs to durationMs while keeping file loaded.
        store.update { it.copy(abLoopASeconds = -1.0, abLoopBSeconds = -1.0) }
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(60_000L, timeline.timePosMs.value)
        assertTrue(timeline.isFileLoaded)

        // Trailing pre-EOF time-pos emitted out of order after eof-reached must not regress position.
        timeline.onPositionChanged(59.9)
        assertEquals(60_000L, timeline.timePosMs.value)

        // Seeking back clears EOF latch and accepts subsequent position updates.
        timeline.seekTo(20_000L)
        assertEquals(20_000L, timeline.timePosMs.value)
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", false))
        timeline.onPositionChanged(20.5)
        assertEquals(20_500L, timeline.timePosMs.value)
    }

    @Test
    fun frameStep_issuesMpvStepCommandsClearsPendingSeekAndRequiresLoadedFile() {
        timeline.frameStep(forward = true)
        timeline.frameStep(forward = false)
        assertTrue(bridge.commands.isEmpty())

        fileLoaded()
        timeline.seekTo(10_000L)
        timeline.frameStep(forward = true)
        timeline.onPositionChanged(10.042)
        assertEquals(10_042L, timeline.timePosMs.value)

        timeline.frameStep(forward = false)
        assertEquals(
            listOf(
                listOf("seek", "10.0", "absolute"),
                listOf("frame-step"),
                listOf("frame-back-step"),
            ),
            bridge.commands,
        )
    }

    @Test
    fun playbackRestart_reconcilesPendingSeekWithActualMpvPosition() {
        fileLoaded()
        timeline.seekTo(20_000L)
        timeline.onPositionChanged(17.0)
        assertEquals(20_000L, timeline.timePosMs.value)

        bridge.properties["time-pos"] = 17.0
        timeline.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.PLAYBACK_RESTART))
        assertEquals(17_000L, timeline.timePosMs.value)

        timeline.onPositionChanged(17.2)
        assertEquals(17_200L, timeline.timePosMs.value)
    }

    @Test
    fun playbackRestart_whileAnotherSeekInFlight_preservesPendingSeek() {
        fileLoaded()
        timeline.seekTo(20_000L)

        bridge.properties["seeking"] = true
        bridge.properties["time-pos"] = 5.0
        timeline.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.PLAYBACK_RESTART))
        assertEquals(20_000L, timeline.timePosMs.value)
    }

    @Test
    fun prematureEof_preservesPositionInsteadOfSnappingToDuration() {
        fileLoaded()
        timeline.onDurationChanged(978.048)
        timeline.onPositionChanged(356.77)

        // Premature EOF far before tail keeps current position.
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(356_770L, timeline.timePosMs.value)

        // Normal tail EOF snaps cleanly to duration.
        timeline.onPositionChanged(970.0)
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(978_048L, timeline.timePosMs.value)
    }

    @Test
    fun streamError_suppressesEofSnapEvenAtZeroPosition() {
        fileLoaded()
        timeline.onDurationChanged(978.048)

        timeline.onEvent(MpvEvent.StreamError("transfer failed: SSL connect error"))
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(0L, timeline.timePosMs.value)

        // Subsequent load clears the latch.
        timeline.onLoadStarted(startPositionMs = 0L, initialDurationMs = 60_000L)
        fileLoaded()
        timeline.onDurationChanged(60.0)
        timeline.onPositionChanged(59.8)
        timeline.onEvent(MpvEvent.FlagProperty("eof-reached", true))
        assertEquals(60_000L, timeline.timePosMs.value)
    }

    private fun fileLoaded() {
        geometry.onFileLoaded("test://video", hasVideo = true)
        timeline.onFileLoaded()
    }

    private fun chapters(vararg timesSeconds: Double) {
        bridge.properties["chapter-list/count"] = timesSeconds.size.toLong()
        timesSeconds.forEachIndexed { index, seconds ->
            bridge.properties["chapter-list/$index/title"] = "Chapter $index"
            bridge.properties["chapter-list/$index/time"] = seconds
        }
        trackManager.refreshChapters()
        assertEquals(timesSeconds.size, trackManager.chapters.value.size)
    }
}
