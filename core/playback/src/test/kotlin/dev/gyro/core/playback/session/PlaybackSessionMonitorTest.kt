package dev.gyro.core.playback.session

import android.content.Context
import android.content.ContextWrapper
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.DefaultPlaybackHistoryRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.model.SessionEndReason
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.fakes.FakeMediaResourceResolver
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.engine.GyroPlayerEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSessionMonitorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mockUriRule = MockUriRule()

    private var testDispatcher = StandardTestDispatcher()

    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var historyLookup: suspend (Uri) -> PlaybackProgress?
    private lateinit var mediaRepo: FakeMediaRepository
    private lateinit var sessionStateHolder: PlaybackSessionStateHolder
    private lateinit var playlistStateHolder: PlaylistStateHolder
    private lateinit var session: DefaultPlaybackSession
    private lateinit var saveProgressUseCase: SavePlaybackProgressUseCase
    private lateinit var testScope: CoroutineScope

    private class FakeMediaRepository : MediaRepository {
        val displayNames = mutableMapOf<String, String>()
        override suspend fun getVideos(): List<VideoMediaItem> = emptyList()
        override suspend fun getDisplayName(uri: Uri): String =
            displayNames[uri.toString()] ?: uri.lastPathSegment ?: "Unknown"
    }

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)

        val filesDir = tempFolder.newFolder("monitor_test")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getPackageName(): String = "dev.gyro.player"
        }

        fakeBridge = FakeMpvNativeBridge()
        engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge,
            resolver = FakeMediaResourceResolver()
        )

        testScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val settingsFile = File(filesDir, "user_settings.json")
        val dataStore = UserSettingsDataStoreFactory.createForFile(settingsFile, testScope)
        settingsRepo = DefaultSettingsRepository(dataStore)

        val fakeHistoryDao = FakePlaybackHistoryDao()
        val backingHistoryRepo = DefaultPlaybackHistoryRepository(fakeHistoryDao, testScope)
        historyLookup = backingHistoryRepo::getProgress
        historyRepo = object : PlaybackHistoryRepository by backingHistoryRepo {
            override suspend fun getProgress(uri: Uri): PlaybackProgress? = historyLookup(uri)
        }
        mediaRepo = FakeMediaRepository()
        val fakeSubtitleRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> = emptyList()
        }

        sessionStateHolder = PlaybackSessionStateHolder()
        playlistStateHolder = PlaylistStateHolder()
        saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val serviceLauncher = PlaybackServiceLauncher.NoOp

        val fakeThumbnailRepo = object : ThumbnailRepository {
            override suspend fun getThumbnail(uri: Uri?, timeMs: Long) = null
            override fun release() {}
        }

        session = DefaultPlaybackSession(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = MpvConfigRepository.Empty,
            subtitleRepository = fakeSubtitleRepo,
            thumbnailRepository = fakeThumbnailRepo,
            serviceLauncher = serviceLauncher,
            saveProgressUseCase = saveProgressUseCase,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
            scope = testScope,
        )
    }

    @After
    fun tearDown() {
        engine.release()
        testScope.cancel()
        Dispatchers.resetMain()
    }

    private fun runMonitorTest(body: suspend TestScope.() -> Unit) = runTest(testDispatcher) {
        try {
            body()
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun testAutoAdvance_advancesWhenPlaybackEnds() = runMonitorTest {
        val item1 = VideoMediaItem(1L, "file:///tmp/a.mp4", "A", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///tmp/b.mp4", "B", 2000L, 200L, 0, 0, 0L, "F")
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        assertEquals(0, playlistStateHolder.currentIndex.value)

        fakeBridge.emitEndFile()
        runCurrent()
        advanceTimeBy(600L)
        runCurrent()

        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertEquals("file:///tmp/b.mp4", engine.currentUri.value?.toString())
    }

    @Test
    fun testPeriodicCheckpoint_savesProgressWhilePlaying() = runMonitorTest {
        val item = VideoMediaItem(1L, "file:///tmp/checkpoint.mp4", "Checkpoint", 60000L, 100L, 0, 0, 0L, "F")
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        fakeBridge.emitPropertyDouble("duration", 60.0)
        fakeBridge.emitPropertyDouble("time-pos", 10.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        advanceTimeBy(10_500L)
        runCurrent()

        val progress = historyRepo.getProgress(TestUri("file:///tmp/checkpoint.mp4"))
        assertNotNull(progress)
        assertEquals(10000L, progress?.positionMs)
    }

    @Test
    fun testPeriodicCheckpoint_savesProgressAfterBackwardSeek() = runMonitorTest {
        val uri = TestUri("file:///tmp/rewind_checkpoint.mp4")
        val item = VideoMediaItem(1L, uri.toString(), "Rewind", 120_000L, 100L, 0, 0, 0L, "F")
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 50.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        advanceTimeBy(10_500L)
        runCurrent()
        assertEquals(50_000L, historyRepo.getProgress(uri)?.positionMs)

        // Rewind backward from 50s to 12s; next checkpoint must still persist 12s
        fakeBridge.emitPropertyDouble("time-pos", 12.0)
        runCurrent()

        advanceTimeBy(10_500L)
        runCurrent()
        assertEquals(12_000L, historyRepo.getProgress(uri)?.positionMs)
    }

    @Test
    fun testPauseTransition_savesProgressImmediately() = runMonitorTest {
        val uri = TestUri("file:///tmp/pause_save.mp4")
        val item = VideoMediaItem(1L, uri.toString(), "PauseSave", 90_000L, 100L, 0, 0, 0L, "F")
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        fakeBridge.emitPropertyDouble("duration", 90.0)
        fakeBridge.emitPropertyDouble("time-pos", 22.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        // No 10s interval elapsed yet -> nothing persisted prior to pause
        assertNull(historyRepo.getProgress(uri))

        fakeBridge.emitPropertyFlag("pause", true)
        runCurrent()

        val progress = historyRepo.getProgress(uri)
        assertNotNull(progress)
        assertEquals(22_000L, progress?.positionMs)
    }

    @Test
    fun testEndPlaybackSession_cancelsMonitorAndPreventsPostEndAutoAdvance() = runMonitorTest {
        val item1 = VideoMediaItem(1L, "file:///tmp/end1.mp4", "One", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///tmp/end2.mp4", "Two", 2000L, 200L, 0, 0, 0L, "F")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()
        assertEquals(1, fakeBridge.findCommands("loadfile").size)

        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        fakeBridge.emitEndFile()
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertFalse(sessionStateHolder.sessionActive.value)
        assertEquals(-1, playlistStateHolder.currentIndex.value)
        assertNull(engine.currentUri.value)
        assertEquals(1, fakeBridge.findCommands("loadfile").size)
    }

    @Test
    fun testPlaybackEndedWithoutAutoAdvanceTarget_cancelsSleepTimer() = runMonitorTest {
        val item = VideoMediaItem(1L, "file:///tmp/single_ended.mp4", "SingleEnded", 5000L, 100L, 0, 0, 0L, "F")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        // Set 30 min sleep timer
        sessionStateHolder.setSleepTimer(30, this) {}
        assertEquals(1800L, sessionStateHolder.sleepTimerSecondsRemaining.value)

        // Video ends with no more items to advance to
        fakeBridge.emitEndFile()
        runCurrent()

        assertEquals("Sleep timer must be canceled when playback finishes without next target", 0L, sessionStateHolder.sleepTimerSecondsRemaining.value)
        assertEquals(SleepTimerMode.Off, session.sleepTimerMode.value)
    }

    @Test
    fun testEndOfEpisodeSleepTimer_blocksAutoAdvanceAndResetsToOff() = runMonitorTest {
        val item1 = VideoMediaItem(1L, "file:///tmp/ep1.mp4", "Ep1", 5000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///tmp/ep2.mp4", "Ep2", 5000L, 100L, 0, 0, 0L, "F")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()
        assertEquals(1, fakeBridge.findCommands("loadfile").size)

        // Switching from timed sleep timer to end-of-episode clears countdown and arms EndOfCurrentEpisode.
        session.setSleepTimer(15)
        assertEquals(SleepTimerMode.AfterDuration(900L, initialMinutes = 15), session.sleepTimerMode.value)

        session.setSleepTimerEndOfEpisode()
        assertEquals(0L, session.sleepTimerSecondsRemaining.value)
        assertEquals(SleepTimerMode.EndOfCurrentEpisode, session.sleepTimerMode.value)

        // Episode 1 ends: must NOT auto-advance to Episode 2 and timer resets to Off.
        fakeBridge.emitEndFile()
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(1, fakeBridge.findCommands("loadfile").size)
        assertEquals(0, playlistStateHolder.currentIndex.value)
        assertEquals(SleepTimerMode.Off, session.sleepTimerMode.value)
    }

    @Test
    fun testAbLoop_minimumIntervalEnforced() = runMonitorTest {
        val capturedEvents = mutableListOf<PlaybackSessionEvent>()
        val collectJob = launch {
            session.events.collect { capturedEvents.add(it) }
        }
        runCurrent()

        // Setting A initially succeeds
        assertTrue(session.setAbLoopA(10.0))
        assertEquals(10.0, engine.state.value.abLoopASeconds, 0.001)

        // Setting B too close to A (0.2s < 0.5s) must be rejected
        assertFalse(session.setAbLoopB(10.2))
        assertEquals(-1.0, engine.state.value.abLoopBSeconds, 0.001)
        runCurrent()
        assertTrue(capturedEvents.last() is PlaybackSessionEvent.AbLoopIntervalTooShort)

        // Setting B with valid interval (1.0s >= 0.5s) succeeds
        assertTrue(session.setAbLoopB(11.0))
        assertEquals(11.0, engine.state.value.abLoopBSeconds, 0.001)

        // Now with A=10.0 and B=11.0, setting A too close to B (10.8 -> 0.2s diff) must be rejected
        assertFalse(session.setAbLoopA(10.8))
        assertEquals(10.0, engine.state.value.abLoopASeconds, 0.001)
        runCurrent()
        assertTrue(capturedEvents.last() is PlaybackSessionEvent.AbLoopIntervalTooShort)

        // Setting A before B with valid distance succeeds
        assertTrue(session.setAbLoopA(8.0))
        assertEquals(8.0, engine.state.value.abLoopASeconds, 0.001)
        assertEquals(11.0, engine.state.value.abLoopBSeconds, 0.001)

        // Setting A after B with valid distance swaps points
        assertTrue(session.setAbLoopA(13.0))
        assertEquals(11.0, engine.state.value.abLoopASeconds, 0.001)
        assertEquals(13.0, engine.state.value.abLoopBSeconds, 0.001)

        // Completing B at or behind current playhead immediately seeks back to A
        session.clearAbLoop()
        session.load(PlaybackSource.Single(android.net.TestUri("file:///tmp/loop.mp4")))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        runCurrent()
        assertEquals(20_000L, engine.timePosMs.value)
        assertTrue(session.setAbLoopA(10.0))
        assertTrue(session.setAbLoopB(20.0))
        assertEquals(listOf("seek", "10.0", "absolute"), fakeBridge.commands.last().toList())
        fakeBridge.emitPropertyDouble("time-pos", 10.0)
        runCurrent()
        assertEquals(10_000L, engine.timePosMs.value)

        collectJob.cancel()
    }

    @Test
    fun testPlaylistRepeatMode_persistsAndRestoresIntoFreshSession() = runMonitorTest {
        session.setPlaylistRepeatMode(PlaylistRepeatMode.LOOP_ALL)
        runCurrent()

        assertEquals(PlaylistRepeatMode.LOOP_ALL, session.playlist.repeatMode.value)
        assertEquals("LOOP_ALL", settingsRepo.settings.first().playlistRepeatMode)

        val restoredPlaylistState = PlaylistStateHolder()
        val restoredSession = DefaultPlaybackSession(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = object : MpvConfigRepository {
                override val parsedOptions: Flow<Map<String, String>> = kotlinx.coroutines.flow.flowOf(emptyMap())
                override suspend fun loadConfig(): String = ""
                override suspend fun saveConfig(content: String) {}
                override suspend fun resetToDefault(): String = ""
                override suspend fun getParsedOptions(): Map<String, String> = emptyMap()
            },
            subtitleRepository = object : SubtitleRepository {
                override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?) = emptyList<Uri>()
            },
            thumbnailRepository = object : ThumbnailRepository {
                override suspend fun getThumbnail(uri: Uri?, timeMs: Long) = null
                override suspend fun getArtwork(uri: Uri?, width: Int, height: Int) = null
                override fun release() {}
            },
            serviceLauncher = PlaybackServiceLauncher.NoOp,
            saveProgressUseCase = saveProgressUseCase,
            scope = testScope,
            sessionStateHolder = PlaybackSessionStateHolder(),
            playlistStateHolder = restoredPlaylistState,
        )
        runCurrent()

        assertEquals(PlaylistRepeatMode.LOOP_ALL, restoredSession.playlist.repeatMode.value)
    }

    @Test
    fun testKeepOpenEofReachedAfterPause_persistsCompletedProgressAndAdvancesPlaylist() = runMonitorTest {
        val item1 = VideoMediaItem(1L, "file:///tmp/keep_open_1.mp4", "Ep1", 60_000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///tmp/keep_open_2.mp4", "Ep2", 60_000L, 100L, 0, 0, 0L, "F")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 60.0)
        fakeBridge.emitPropertyDouble("time-pos", 59.8)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        // mpv with keep-open=yes pauses first, then emits eof-reached=true without END_FILE.
        fakeBridge.emitPropertyFlag("pause", true)
        runCurrent()
        fakeBridge.emitPropertyFlag("eof-reached", true)
        runCurrent()

        assertEquals(dev.gyro.engine.model.PlaybackState.ENDED, engine.playbackState.value)
        assertEquals(60_000L, engine.timePosMs.value)
        val saved = historyRepo.getProgress(TestUri("file:///tmp/keep_open_1.mp4"))
        assertNotNull(saved)
        assertEquals(60_000L, saved?.positionMs)
        assertTrue(saved?.isCompleted == true)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, fakeBridge.findCommands("loadfile").size)
        assertEquals(1, playlistStateHolder.currentIndex.value)
    }

    @Test
    fun testLoopOneAutoAdvance_restartsFromZeroEvenWithStaleHistoryCheckpoint() = runMonitorTest {
        val uri = TestUri("file:///tmp/loop_one.mp4")
        val item = VideoMediaItem(1L, uri.toString(), "LoopOne", 60_000L, 100L, 0, 0, 0L, "F")
        // Simulate an unflushed/stale mid-playback checkpoint still visible via getProgress().
        val staleCheckpoint = PlaybackProgress(
            uriString = uri.toString(),
            positionMs = 15_000L,
            durationMs = 60_000L,
            lastPlayedTimestamp = 1_000L,
        )
        historyLookup = { target -> if (target == uri) staleCheckpoint else null }

        engine.attachSurface()
        session.setPlaylistRepeatMode(PlaylistRepeatMode.LOOP_ONE)
        session.load(PlaybackSource.FromPlaylist(listOf(item), item, startPositionOverrideMs = 0L))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 60.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        fakeBridge.emitPropertyFlag("pause", true)
        fakeBridge.emitPropertyFlag("eof-reached", true)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        val loadCommands = fakeBridge.findCommands("loadfile")
        assertEquals(2, loadCommands.size)
        val replayOptions = loadCommands.last().getOrNull(4).orEmpty()
        assertFalse(
            "LOOP_ONE replay must start at 0 instead of resuming stale checkpoint: $replayOptions",
            replayOptions.contains("start=+"),
        )
    }

    @Test
    fun testTransientSslError_marksIsRetryingDuringBackoffAndClearsOnReloadOrExhaustion() = runMonitorTest {
        val url = "https://cdn.example.com/retry-ui.mp4"
        val uri = TestUri(url)
        engine.attachSurface()
        session.load(PlaybackSource.Single(uri))
        runCurrent()
        assertEquals(1, fakeBridge.findCommands("loadfile").size)
        assertFalse(session.isRetrying.value)

        // Attempt 1 fails with transient pre-open SSL error -> enters RetryAfterDelay (1.0s)
        fakeBridge.emitStreamError("error: SSL connect error")
        fakeBridge.emitEndFile(reason = 4, error = -13)
        runCurrent()

        assertTrue("isRetrying must be true during backoff", session.isRetrying.value)
        assertNull("failureReason must stay null during auto-retry", session.failureReason.value)

        // Before the 1.0s backoff elapses, snapshot is ERROR and isRetrying suppresses the card
        advanceTimeBy(500L)
        runCurrent()
        assertTrue(session.isRetrying.value)
        assertEquals(1, fakeBridge.findCommands("loadfile").size)

        // At 1.0s, reload dispatches -> engine transitions out of ERROR -> isRetrying clears
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(2, fakeBridge.findCommands("loadfile").size)
        assertFalse("isRetrying must clear once reload moves out of ERROR", session.isRetrying.value)

        // Attempt 2 fails with SSL -> exponential backoff (2.0s)
        fakeBridge.emitStreamError("error: SSL connect error")
        fakeBridge.emitEndFile(reason = 4, error = -13)
        runCurrent()
        assertTrue(session.isRetrying.value)
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue("second retry should still wait during 2.0s backoff", session.isRetrying.value)
        assertEquals(2, fakeBridge.findCommands("loadfile").size)
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(3, fakeBridge.findCommands("loadfile").size)
        assertFalse(session.isRetrying.value)

        // Attempt 3 fails with SSL -> budget exhausted (maxNetworkRetries = 2) -> Action.Fail
        fakeBridge.emitStreamError("error: SSL connect error")
        fakeBridge.emitEndFile(reason = 4, error = -13)
        runCurrent()
        assertFalse("isRetrying must be false after retry exhaustion", session.isRetrying.value)
        assertNotNull("failureReason must be populated after exhaustion", session.failureReason.value)
    }
}
