package dev.gyro.core.playback.session

import android.content.Context
import android.content.ContextWrapper
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.DefaultPlaybackHistoryRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.model.PlaybackSource
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.fakes.FakeMediaResourceResolver
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.engine.GyroPlayerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SessionSkipCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mockUriRule = MockUriRule()

    private var testDispatcher = StandardTestDispatcher()
    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine
    private lateinit var settingsFlow: MutableStateFlow<UserSettings>
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var skipRepo: InMemorySkipProfileRepository
    private lateinit var session: DefaultPlaybackSession
    private lateinit var testScope: CoroutineScope

    private class InMemorySkipProfileRepository : SkipProfileRepository {
        val store = mutableMapOf<String, SkipProfile>()
        override suspend fun resolve(scopeKey: String?): SkipProfile? = scopeKey?.let { store[it] }
        override suspend fun get(scopeKey: String): SkipProfile? = store[scopeKey]
        override suspend fun save(profile: SkipProfile) {
            store[profile.scopeKey] = profile
        }
        override suspend fun delete(scopeKey: String) {
            store.remove(scopeKey)
        }
    }

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        val filesDir = tempFolder.newFolder("skip_coord_test")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
            override fun getPackageName(): String = "dev.gyro.player"
        }
        fakeBridge = FakeMpvNativeBridge()
        engine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge,
            resolver = FakeMediaResourceResolver(),
            ioDispatcher = testDispatcher,
            defaultDispatcher = testDispatcher,
        )
        testScope = CoroutineScope(SupervisorJob() + testDispatcher)
        val dataStore = UserSettingsDataStoreFactory.createForFile(File(filesDir, "user_settings.json"), testScope)
        val backingSettings = DefaultSettingsRepository(dataStore)
        settingsFlow = MutableStateFlow(UserSettings())
        settingsRepo = object : SettingsRepository by backingSettings {
            override val settings: Flow<UserSettings> = settingsFlow
            override suspend fun updateSettings(transform: (UserSettings) -> UserSettings): UserSettings {
                val next = transform(settingsFlow.value)
                settingsFlow.value = next
                return next
            }
            override suspend fun setAutoSkipIntroOutro(enabled: Boolean) = updateSettings { it.copy(autoSkipIntroOutro = enabled) }
            override suspend fun setSkipIntroSeconds(seconds: Int) = updateSettings { it.copy(skipIntroSeconds = seconds) }
            override suspend fun setSkipOutroSeconds(seconds: Int) = updateSettings { it.copy(skipOutroSeconds = seconds) }
        }
        skipRepo = InMemorySkipProfileRepository()
        val historyRepo = DefaultPlaybackHistoryRepository(FakePlaybackHistoryDao(), testScope)
        val mediaRepo = object : MediaRepository {
            override suspend fun getVideos(): List<VideoMediaItem> = emptyList()
            override suspend fun getDisplayName(uri: Uri): String = uri.lastPathSegment ?: "Video"
        }
        val subtitleRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?) = emptyList<Uri>()
        }
        val thumbnailRepo = object : ThumbnailRepository {
            override suspend fun getThumbnail(uri: Uri?, timeMs: Long) = null
            override fun release() = Unit
        }
        session = DefaultPlaybackSession(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = MpvConfigRepository.Empty,
            subtitleRepository = subtitleRepo,
            thumbnailRepository = thumbnailRepo,
            serviceLauncher = PlaybackServiceLauncher.NoOp,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            scope = testScope,
            sessionStateHolder = PlaybackSessionStateHolder(),
            playlistStateHolder = PlaylistStateHolder(),
            skipProfileRepository = skipRepo,
        )
    }

    @After
    fun tearDown() {
        session.endSession()
        engine.release()
        testScope.cancel()
        Dispatchers.resetMain()
    }

    private fun runSkipTest(block: suspend TestScope.() -> Unit) = runTest(testDispatcher) {
        try {
            block()
        } finally {
            session.endSession()
            testScope.cancel()
        }
    }

    @Test
    fun calibrationSaveAndClearUpdatesCurrentProfileAndPersistence() = runSkipTest {
        val item = VideoMediaItem(1L, "file:///shows/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows", folderKey = "shows_key")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        session.skip.saveCalibration(
            intro = SkipRange(0L, 45_000L),
            outro = SkipRange(250_000L, 300_000L),
        )
        runCurrent()

        val saved = session.skip.currentProfile.value
        assertNotNull(saved)
        assertEquals(45_000L, saved!!.intro?.endMs)
        assertTrue(skipRepo.store.isNotEmpty())

        session.skip.clearCalibration()
        runCurrent()

        assertNull(session.skip.currentProfile.value)
        assertTrue(skipRepo.store.isEmpty())
    }

    @Test
    fun autoSkipRunsInSessionOncePerKindAndHonorsCalibrationOpen() = runSkipTest {
        settingsRepo.setAutoSkipIntroOutro(true)
        settingsRepo.setSkipIntroSeconds(60)
        settingsRepo.setSkipOutroSeconds(30)
        runCurrent()

        val item1 = VideoMediaItem(1L, "file:///shows/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows")
        val item2 = VideoMediaItem(2L, "file:///shows/ep2.mkv", "Ep2", 300_000L, 100L, 0, 0, 0L, "Shows")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        // While calibration sheet is open, auto-skip must stay suppressed even at 0s..5s.
        session.skip.setCalibrationOpen(true)
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 5.0)
        runCurrent()
        assertEquals(0, fakeBridge.findCommands("seek").size)

        // Closing calibration allows INTRO auto-skip to seek to 60s.
        session.skip.setCalibrationOpen(false)
        runCurrent()
        val seeksAfterIntro = fakeBridge.findCommands("seek")
        assertEquals(1, seeksAfterIntro.size)
        assertEquals("60.0", seeksAfterIntro.single()[1])

        // Settle the intro seek so subsequent time-pos updates are accepted by PlaybackTimelineController.
        fakeBridge.emitPropertyDouble("time-pos", 60.0)
        runCurrent()

        // Re-entering intro range on the same URI must not trigger a second auto-skip.
        fakeBridge.emitPropertyDouble("time-pos", 10.0)
        runCurrent()
        assertEquals(1, fakeBridge.findCommands("seek").size)

        // Entering OUTRO without post-credits advances to next episode.
        fakeBridge.emitPropertyDouble("time-pos", 275.0)
        runCurrent()
        assertEquals(1, session.playlist.currentIndex.value)
        assertEquals(TestUri("file:///shows/ep2.mkv"), session.currentUri.value)
    }

    @Test
    fun performSkipOutroWithPostCreditsSeeksInsteadOfAdvancing() = runSkipTest {
        val item1 = VideoMediaItem(1L, "file:///shows/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows")
        val item2 = VideoMediaItem(2L, "file:///shows/ep2.mkv", "Ep2", 300_000L, 100L, 0, 0, 0L, "Shows")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        runCurrent()

        session.skip.performSkip(SkipSegmentKind.OUTRO, endMs = 280_000L)
        runCurrent()

        assertEquals(0, session.playlist.currentIndex.value)
        val seekCmd = fakeBridge.findCommands("seek").single()
        assertEquals("280.0", seekCmd[1])
    }

    @Test
    fun autoSkipEmitsUndoEventAndUndoSeeksBackWithoutReTriggering() = runSkipTest {
        settingsRepo.setAutoSkipIntroOutro(true)
        settingsRepo.setSkipIntroSeconds(60)
        runCurrent()

        val events = mutableListOf<PlaybackSessionEvent>()
        val collectorJob = launch { session.events.collect { events.add(it) } }
        runCurrent()

        val item = VideoMediaItem(1L, "https://example.com/anime/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Anime")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 5.0)
        runCurrent()

        val undoEvent = events.filterIsInstance<PlaybackSessionEvent.AutoSkipped>().single()
        assertEquals(SkipSegmentKind.INTRO, undoEvent.kind)
        assertEquals(5_000L, undoEvent.fromPositionMs)
        assertEquals(60_000L, undoEvent.toPositionMs)

        // Settle the auto-skip seek, then undo back to 5s.
        fakeBridge.emitPropertyDouble("time-pos", 60.0)
        runCurrent()

        session.skip.undoAutoSkip(undoEvent.kind, undoEvent.fromPositionMs)
        runCurrent()

        val seeks = fakeBridge.findCommands("seek")
        assertEquals(2, seeks.size)
        assertEquals("5.0", seeks.last()[1])

        // Further playback inside intro must not trigger auto-skip again on the same episode.
        fakeBridge.emitPropertyDouble("time-pos", 5.0)
        fakeBridge.emitPropertyDouble("time-pos", 12.0)
        runCurrent()
        assertEquals(2, fakeBridge.findCommands("seek").size)

        collectorJob.cancel()
    }

    @Test
    fun suppressAutoSkipForCurrentItemPreventsAutoSkipAndClearsOnNextEpisode() = runSkipTest {
        settingsRepo.setAutoSkipIntroOutro(true)
        settingsRepo.setSkipOutroSeconds(30)
        runCurrent()

        val item1 = VideoMediaItem(1L, "file:///shows/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows")
        val item2 = VideoMediaItem(2L, "file:///shows/ep2.mkv", "Ep2", 300_000L, 100L, 0, 0, 0L, "Shows")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 268.0) // 2s before 270s outro
        runCurrent()

        // User cancels upcoming outro skip during countdown
        session.skip.suppressAutoSkipForCurrentItem(SkipSegmentKind.OUTRO)
        assertTrue(SkipSegmentKind.OUTRO in session.skip.suppressedAutoSkipKinds.value)

        // Crossing into outro must NOT auto-skip or switch episode
        fakeBridge.emitPropertyDouble("time-pos", 272.0)
        runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)
        assertEquals(0, fakeBridge.findCommands("seek").size)

        // Loading next episode resets suppressed state
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item2))
        runCurrent()
        assertTrue(session.skip.suppressedAutoSkipKinds.value.isEmpty())
    }

    @Test
    fun outroAutoSkip_doesNotAdvanceToNextUnderStopLoopOneOrEndOfEpisodeTimer() = runSkipTest {
        settingsRepo.setAutoSkipIntroOutro(true)
        settingsRepo.setSkipOutroSeconds(30)
        runCurrent()

        val ep1 = VideoMediaItem(1L, "file:///shows/guard1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows")
        val ep2 = VideoMediaItem(2L, "file:///shows/guard2.mkv", "Ep2", 300_000L, 100L, 0, 0, 0L, "Shows")
        val ep3 = VideoMediaItem(3L, "file:///shows/guard3.mkv", "Ep3", 300_000L, 100L, 0, 0, 0L, "Shows")
        engine.attachSurface()

        // 1. STOP mode: seeks to outro end instead of advancing to ep2
        session.setPlaylistRepeatMode(PlaylistRepeatMode.STOP)
        session.load(PlaybackSource.FromPlaylist(listOf(ep1, ep2), ep1))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 272.0)
        runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)
        assertEquals("299.5", fakeBridge.findCommands("seek").last()[1])

        // 2. LOOP_ONE: seeks to outro end on ep2 instead of advancing to ep3
        fakeBridge.commands.clear()
        session.setPlaylistRepeatMode(PlaylistRepeatMode.LOOP_ONE)
        session.load(PlaybackSource.FromPlaylist(listOf(ep2, ep3), ep2))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 272.0)
        runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)
        assertEquals("299.5", fakeBridge.findCommands("seek").last()[1])

        // 3. SleepTimer EndOfCurrentEpisode: stays on current episode even under SEQUENTIAL
        fakeBridge.commands.clear()
        session.setPlaylistRepeatMode(PlaylistRepeatMode.SEQUENTIAL)
        session.setSleepTimerEndOfEpisode()
        session.load(PlaybackSource.FromPlaylist(listOf(ep1, ep2), ep1))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        fakeBridge.emitPropertyDouble("time-pos", 272.0)
        runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)
        assertEquals("299.5", fakeBridge.findCommands("seek").last()[1])
    }

    @Test
    fun activeAbLoopSuspendsAutoSkipAndClearingAbLoopRestoresIt() = runSkipTest {
        settingsRepo.setAutoSkipIntroOutro(true)
        settingsRepo.setSkipIntroSeconds(60)
        runCurrent()

        val item = VideoMediaItem(1L, "file:///shows/ep1.mkv", "Ep1", 300_000L, 100L, 0, 0, 0L, "Shows")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item), item))
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyFlag("pause", false)
        assertTrue(session.setAbLoopA(2.0))
        assertTrue(session.setAbLoopB(20.0))
        runCurrent()

        fakeBridge.emitPropertyDouble("time-pos", 5.0)
        runCurrent()
        assertEquals(0, fakeBridge.findCommands("seek").size)

        // Clearing A-B loop restores auto-skip immediately inside the intro range.
        session.clearAbLoop()
        runCurrent()
        val seeks = fakeBridge.findCommands("seek")
        assertEquals(1, seeks.size)
        assertEquals("60.0", seeks.single()[1])
    }
}
