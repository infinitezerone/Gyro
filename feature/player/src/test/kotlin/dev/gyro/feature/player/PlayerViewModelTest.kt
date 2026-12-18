package dev.gyro.feature.player

import android.content.Context
import android.content.ContextWrapper
import android.net.TestUri
import android.net.Uri
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DefaultPlaybackHistoryRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.DefaultThumbnailRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.core.model.OnlineSubtitleSearchResult
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.DefaultPlaybackSession
import dev.gyro.core.domain.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.testing.fakes.FakeMediaResourceResolver
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.RenderBackendFailure
import dev.gyro.engine.model.RenderBackendState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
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
class PlayerViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mockUriRule = MockUriRule()

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var historyLookup: suspend (Uri) -> PlaybackProgress?
    private lateinit var mediaRepo: FakeMediaRepository
    private lateinit var viewModel: PlayerViewModel
    private lateinit var session: DefaultPlaybackSession
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        val filesDir = tempFolder.newFolder("player_vm_test")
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
        engine.warmUp()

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
            override suspend fun findCompanionSubtitles(videoUri: android.net.Uri, videoDisplayName: String?): List<Uri> = emptyList()
            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean =
                consume(subtitleUri.toString())
        }
        val fakeScreenshotRepo = object : ScreenshotRepository {
            override suspend fun saveScreenshot(bitmap: android.graphics.Bitmap, mediaTitle: String, positionMs: Long): Boolean = true
        }

        val saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val serviceLauncher = PlaybackServiceLauncher.NoOp
        val thumbnailRepo = DefaultThumbnailRepository(testContext, testScope, testDispatcher)
        session = DefaultPlaybackSession(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = MpvConfigRepository.Empty,
            subtitleRepository = fakeSubtitleRepo,
            thumbnailRepository = thumbnailRepo,
            serviceLauncher = serviceLauncher,
            saveProgressUseCase = saveProgressUseCase,
            scope = testScope,
        )

        viewModel = PlayerViewModel(
            session = session,
            settingsRepository = settingsRepo,
            thumbnailRepository = thumbnailRepo,
            screenshotRepository = fakeScreenshotRepo,
            subtitleRepository = object : SubtitleRepository {
                override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> = emptyList()
            },
            onlineSubtitleRepository = object : OnlineSubtitleRepository {
                override suspend fun search(query: String) = OnlineSubtitleSearchResult.Success(emptyList())
                override suspend fun downloadToCache(item: OnlineSubtitleItem): Uri? = null
            },
            customFolderRepository = object : CustomFolderRepository {
                override val savedFolderUris = kotlinx.coroutines.flow.flowOf(emptySet<Uri>())
                override suspend fun addFolder(treeUri: Uri) = true
                override suspend fun removeFolder(treeUri: Uri) {}
                override suspend fun getFolderDetails() = emptyList<dev.gyro.core.model.CustomFolderDetail>()
                override suspend fun scanCustomFolders() = emptyList<VideoMediaItem>()
            },
            subtitleFontRepository = object : dev.gyro.core.data.repository.SubtitleFontRepository {
                override val fonts = kotlinx.coroutines.flow.flowOf(emptyList<dev.gyro.core.model.SubtitleFont>())
                override suspend fun importFonts(uris: List<Uri>) = dev.gyro.core.model.SubtitleFontImportResult()
                override suspend fun scanFontFolder(treeUri: Uri) = dev.gyro.core.model.SubtitleFontFolderScan()
                override suspend fun importFontsFromFolder(treeUri: Uri) = dev.gyro.core.model.SubtitleFontImportResult()
                override suspend fun deleteFont(fileName: String) = false
                override suspend fun clearAllFonts() = 0
            },
            favoritesRepository = object : dev.gyro.core.data.repository.FavoritesRepository {
                override fun observeChildren(parentId: String?) = kotlinx.coroutines.flow.emptyFlow<List<dev.gyro.core.model.FavoriteNode>>()
                override fun observeNode(id: String) = kotlinx.coroutines.flow.emptyFlow<dev.gyro.core.model.FavoriteNode?>()
                override fun observeAll() = kotlinx.coroutines.flow.flowOf(emptyList<dev.gyro.core.model.FavoriteNode>())
                override suspend fun getNode(id: String): dev.gyro.core.model.FavoriteNode? = null
                override suspend fun createFolder(parentId: String?, title: String) = dev.gyro.core.model.FavoriteNode("f1", parentId, true, title, createdAtEpochMs = 0L)
                override suspend fun addItem(parentId: String?, targetUri: String, title: String) = dev.gyro.core.model.FavoriteNode("i1", parentId, false, title, targetUri, createdAtEpochMs = 0L)
                override suspend fun rename(id: String, title: String) {}
                override suspend fun move(id: String, newParentId: String?) {}
                override suspend fun delete(id: String) {}
                override fun observeOverview() = kotlinx.coroutines.flow.emptyFlow<dev.gyro.core.model.FavoritesOverview>()
            },
        )
    }

    @After
    fun tearDown() {
        viewModel.onUserExit()
        // The engine owns its own scope and audio-focus callbacks; leaving them alive makes the
        // next test inherit their dispatches after Main has been reset.
        engine.release()
        // DataStore/Room collectors live on this scope; cancelling it before resetMain keeps a
        // straggler from touching Dispatchers.Main after the rule has torn it down.
        testScope.cancel()
        Dispatchers.resetMain()
    }

    /**
     * Stops the ViewModel before `runTest` drains the scheduler.
     *
     * The checkpoint job is an unbounded `while (isActive) { delay(...) }` loop, so virtual time
     * always has a pending task. Without this teardown the drain spins forever — and it spins
     * *after* an assertion has already failed, which turns any red test into a hung build.
     */
    private fun runPlayerTest(body: suspend TestScope.() -> Unit) = runTest(testDispatcher) {
        try {
            body()
        } finally {
            viewModel.viewModelScope.cancel()
            // Must happen inside runTest, before its final advanceUntilIdle: the session
            // checkpoint ticker is an unbounded virtual-time loop on this scope, and the @After
            // teardown only runs after the drain - cancelling there is too late.
            testScope.cancel()
        }
    }

    /**
     * Room writes are fire-and-forget on the repository scope, so the row only becomes visible once
     * that coroutine runs. Virtual time makes the wait deterministic instead of wall-clock bound.
     */
    private suspend fun TestScope.awaitProgress(uri: android.net.Uri): PlaybackProgress? {
        repeat(200) {
            runCurrent()
            historyRepo.getProgress(uri)?.let { return it }
            // Virtual time alone is not enough: part of the engine -> ViewModel -> repository chain
            // resumes on real dispatchers, so give those threads a real slice before pumping again.
            withContext(Dispatchers.Default) { Thread.sleep(5) }
        }
        return null
    }

    @Test
    fun testExplicitTitleWinsOverPlaylistWithoutQueryingProvider() = runPlayerTest {
        val uri = TestUri("content://videos/explicit")
        viewModel.setSingleAndPlay(uri, "Playlist title")
        runCurrent()

        viewModel.openUri(uri, displayTitle = "Explicit title")
        runCurrent()

        assertEquals(uri, engine.currentUri.value)
        assertEquals("Explicit title", engine.mediaTitle.value)
        assertTrue(mediaRepo.queriedUris.isEmpty())
    }

    @Test
    fun testOpenUriFindsKnownTitleEvenWhenItemIsNotCurrent() = runPlayerTest {
        val current = VideoMediaItem(1L, "file:///current.mp4", "Current", 1000L, 100L, 0, 0, 0L, "F")
        val target = VideoMediaItem(2L, "file:///target.mp4", "Known target", 1000L, 100L, 0, 0, 0L, "F")
        viewModel.setPlaylistAndPlay(listOf(current, target), current)
        runCurrent()

        viewModel.openUri(TestUri(target.uriString))
        runCurrent()

        assertEquals("Known target", engine.mediaTitle.value)
        assertTrue(mediaRepo.queriedUris.isEmpty())
    }

    @Test
    fun testPlayMediaItemPassesItsTitleWithoutPlaylistMembership() = runPlayerTest {
        val item = VideoMediaItem(1L, "file:///standalone.mp4", "Standalone", 1000L, 100L, 0, 0, 0L, "F")

        viewModel.playMediaItem(item)
        runCurrent()

        assertEquals(item.uriString, engine.currentUri.value?.toString())
        assertEquals(item.displayName, engine.mediaTitle.value)
        assertTrue(mediaRepo.queriedUris.isEmpty())
    }

    @Test
    fun testUnknownTitleQueriesMediaRepository() = runPlayerTest {
        val uri = TestUri("content://videos/unknown")
        mediaRepo.displayNameLookup = { "Provider title.mkv" }

        viewModel.openUri(uri)
        runCurrent()

        assertEquals(listOf(uri), mediaRepo.queriedUris)
        assertEquals("Provider title.mkv", engine.mediaTitle.value)
    }

    @Test
    fun testBlankExplicitAndPlaylistTitlesFallBackToQuery() = runPlayerTest {
        val uri = TestUri("content://videos/blank")
        val blankItem = VideoMediaItem(1L, uri.toString(), " ", 1000L, 100L, 0, 0, 0L, "F")
        viewModel.setPlaylistAndPlay(listOf(blankItem), blankItem)
        runCurrent()
        mediaRepo.queriedUris.clear()
        mediaRepo.displayNameLookup = { "Provider title.mp4" }

        viewModel.openUri(uri, displayTitle = " ")
        runCurrent()

        assertEquals(listOf(uri), mediaRepo.queriedUris)
        assertEquals("Provider title.mp4", engine.mediaTitle.value)
    }

    @Test
    fun testUnavailableProviderTitleLeavesUriFallbackToEngine() = runPlayerTest {
        val uri = TestUri("content://videos/no-name")
        mediaRepo.displayNameLookup = { null }

        viewModel.openUri(uri)
        runCurrent()

        assertEquals(listOf(uri), mediaRepo.queriedUris)
        assertEquals(uri, engine.currentUri.value)
        assertEquals(uri.lastPathSegment, engine.mediaTitle.value)
    }

    @Test
    fun testNewOpenCancelsSuspendedTitleLookup() = runPlayerTest {
        val oldUri = TestUri("content://videos/old")
        val newUri = TestUri("content://videos/new")
        var lookupCancelled = false
        mediaRepo.displayNameLookup = {
            try {
                awaitCancellation()
            } finally {
                lookupCancelled = true
            }
        }

        viewModel.openUri(oldUri)
        runCurrent()
        assertEquals(listOf(oldUri), mediaRepo.queriedUris)
        assertNull(engine.currentUri.value)

        viewModel.openUri(newUri, displayTitle = "New title")
        runCurrent()

        assertTrue(lookupCancelled)
        assertEquals(newUri, engine.currentUri.value)
        assertEquals(newUri, session.currentUri.value)
        assertEquals("New title", engine.mediaTitle.value)
    }

    @Test
    fun testLateTitleCannotOverwriteForcedReloadOfSameUri() = runPlayerTest {
        val uri = TestUri("content://videos/same")
        val oldTitle = CompletableDeferred<String?>()
        var lookupReturned = false
        var historyReads = 0
        mediaRepo.displayNameLookup = {
            // Model a provider that returns a result even after its caller is cancelled.
            val title = withContext(NonCancellable) { oldTitle.await() }
            lookupReturned = true
            title
        }
        historyLookup = {
            historyReads++
            null
        }

        try {
            viewModel.openUri(uri)
            runCurrent()
            assertEquals(listOf(uri), mediaRepo.queriedUris)
            assertNull(engine.currentUri.value)

            viewModel.openUri(uri, displayTitle = "Latest title")
            runCurrent()
            assertEquals("Latest title", engine.mediaTitle.value)

            oldTitle.complete("Stale title")
            runCurrent()

            assertTrue(lookupReturned)
            assertEquals(1, historyReads)
            assertEquals(uri, engine.currentUri.value)
            assertEquals("Latest title", engine.mediaTitle.value)
        } finally {
            oldTitle.complete(null)
            runCurrent()
        }
    }

    @Test
    fun testLateHistoryCannotLoadAnOlderUri() = runPlayerTest {
        val oldUri = TestUri("content://videos/old-history")
        val newUri = TestUri("content://videos/new-history")
        val oldProgress = CompletableDeferred<PlaybackProgress?>()
        var oldLookupStarted = false
        var oldLookupReturned = false
        historyLookup = { uri ->
            if (uri == oldUri) {
                oldLookupStarted = true
                val progress = withContext(NonCancellable) { oldProgress.await() }
                oldLookupReturned = true
                progress
            } else null
        }

        try {
            viewModel.openUri(oldUri, displayTitle = "Old title")
            runCurrent()
            assertTrue(oldLookupStarted)
            assertNull(engine.currentUri.value)

            viewModel.openUri(newUri, displayTitle = "New title")
            runCurrent()
            assertEquals(newUri, engine.currentUri.value)

            oldProgress.complete(null)
            runCurrent()

            assertTrue(oldLookupReturned)
            assertEquals(newUri, engine.currentUri.value)
            assertEquals(newUri, session.currentUri.value)
            assertEquals("New title", engine.mediaTitle.value)
            assertTrue(mediaRepo.queriedUris.isEmpty())
        } finally {
            oldProgress.complete(null)
            runCurrent()
        }
    }

    @Test
    fun testClearingViewModelCancelsPendingTitleLookup() = runPlayerTest {
        var lookupCancelled = false
        mediaRepo.displayNameLookup = {
            try {
                awaitCancellation()
            } finally {
                lookupCancelled = true
            }
        }
        viewModel.openUri(TestUri("content://videos/pending"))
        runCurrent()

        viewModel.onUserExit()
        runCurrent()

        assertTrue(lookupCancelled)
        assertNull(engine.currentUri.value)
    }

    @Test
    fun testAutoAdvanceOnPlaybackEnded() = runPlayerTest {
        val item1 = VideoMediaItem(1L, "file:///video1.mp4", "Video 1", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///video2.mp4", "Video 2", 2000L, 200L, 0, 0, 0L, "F")
        viewModel.setPlaylistAndPlay(listOf(item1, item2), item1)
        testScheduler.runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)

        // End of first video
        fakeBridge.emitEndFile()
        // Wait for auto-advance delay (500ms)
        testScheduler.advanceTimeBy(600L)
        testScheduler.runCurrent()

        assertEquals(1, session.playlist.currentIndex.value)
        assertEquals("Video 2", session.playlist.currentItem?.displayName)
    }

    @Test
    fun testPeriodicSaveProgress() = runPlayerTest {
        val uri = TestUri("file:///video1.mp4")
        viewModel.openUri(uri)
        testScheduler.runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0) // 120s
        fakeBridge.emitPropertyDouble("time-pos", 30.0) // 30s
        fakeBridge.emitPropertyFlag("pause", false) // isPlaying = true
        testScheduler.runCurrent()

        // Advance 10500ms for periodic throttled save loop (10s interval)
        testScheduler.advanceTimeBy(10500L)
        testScheduler.runCurrent()

        val progress = historyRepo.getProgress(uri)
        assertNotNull(progress)
        assertEquals(30_000L, progress?.positionMs)
        assertEquals(120_000L, progress?.durationMs)

        // Pause to stop the periodic loop, then cancel the scope: an unbounded delay loop keeps
        // runTest's final advanceUntilIdle spinning in virtual time forever.
        fakeBridge.emitPropertyFlag("pause", true)
        testScheduler.runCurrent()
    }

    @Test
    fun testPauseSavesProgressImmediately() = runPlayerTest {
        val uri = TestUri("file:///video_pause.mp4")
        viewModel.openUri(uri)
        testScheduler.runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyDouble("time-pos", 45.0)
        fakeBridge.emitPropertyFlag("pause", false)
        testScheduler.runCurrent()

        // Before any periodic timer, pause immediately triggers save
        fakeBridge.emitPropertyFlag("pause", true)
        testScheduler.runCurrent()

        val progress = awaitProgress(uri)
        assertNotNull(progress)
        assertEquals(45_000L, progress?.positionMs)
    }

    @Test
    fun testSaveCurrentProgressOnExit() = runPlayerTest {
        val uri = TestUri("file:///video_exit.mp4")
        viewModel.openUri(uri)
        testScheduler.runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 200.0)
        fakeBridge.emitPropertyDouble("time-pos", 45.0)
        testScheduler.runCurrent()

        viewModel.onUserExit()

        // Writes go to Room on the repository scope and come back through the DAO flow, so the
        // value is observable one scheduler pass later, not synchronously.
        val progress = awaitProgress(uri)
        assertNotNull(progress)
        assertEquals(45_000L, progress?.positionMs)
        assertEquals(200_000L, progress?.durationMs)
    }

    @Test
    fun testResetTransientControlsOnExitClearsAbLoopAndResetsSpeed() = runPlayerTest {
        viewModel.setAbLoopA(10.0)
        viewModel.setAbLoopB(20.0)
        fakeBridge.emitPropertyDouble("speed", 1.5)
        runCurrent()
        assertEquals(10.0, session.state.value.abLoopASeconds, 0.0)
        assertEquals(20.0, session.state.value.abLoopBSeconds, 0.0)
        assertEquals(1.5f, session.state.value.speed)

        viewModel.resetTransientControlsOnExit()
        runCurrent()

        assertEquals(-1.0, session.state.value.abLoopASeconds, 0.0)
        assertEquals(-1.0, session.state.value.abLoopBSeconds, 0.0)
        assertEquals(1.0, fakeBridge.properties["speed"] as Double, 0.0)
    }

    @Test
    fun testCurrentTimePosReadsSessionTimelineDirectly() = runPlayerTest {
        viewModel.openUri(TestUri("file:///clock.mp4"))
        runCurrent()
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 42.0)
        runCurrent()

        assertEquals(42_000L, viewModel.currentTimePosMs())
    }

    @Test
    fun testOnPipDismissedPausesWithoutEndingSession() = runPlayerTest {
        val uri = TestUri("file:///video_pip_dismiss.mp4")
        engine.attachSurface()
        viewModel.openUri(uri)
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 35.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        assertTrue(engine.isSurfaceAttached)
        assertTrue(session.sessionInfo.value.isActive)

        viewModel.onPipDismissed()
        runCurrent()

        assertTrue(fakeBridge.properties["pause"] == true)
        assertTrue(session.sessionInfo.value.isActive)
        assertEquals(uri, engine.currentUri.value)
        assertFalse(engine.isSurfaceAttached)
        assertEquals(35_000L, awaitProgress(uri)?.positionMs)
    }

    @Test
    fun testOpenUriSavesPreviousVideoProgress() = runPlayerTest {
        val uri1 = TestUri("file:///ep1.mp4")
        val uri2 = TestUri("file:///ep2.mp4")

        viewModel.openUri(uri1)
        testScheduler.runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 100.0)
        fakeBridge.emitPropertyDouble("time-pos", 50.0)
        testScheduler.runCurrent()

        // Opening video 2 should save progress of video 1
        viewModel.openUri(uri2)
        testScheduler.runCurrent()

        val progress1 = awaitProgress(uri1)
        assertNotNull(progress1)
        assertEquals(50_000L, progress1?.positionMs)
        assertEquals(100_000L, progress1?.durationMs)
    }

    @Test
    fun testPlaylistNavigationMethods() = runPlayerTest {
        val item1 = VideoMediaItem(1L, "file:///a.mp4", "A", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///b.mp4", "B", 2000L, 200L, 0, 0, 0L, "F")
        viewModel.setPlaylistAndPlay(listOf(item1, item2), item1)
        testScheduler.runCurrent()

        assertTrue(viewModel.playNext())
        testScheduler.runCurrent()
        assertEquals(1, session.playlist.currentIndex.value)

        assertTrue(viewModel.playPrevious())
        testScheduler.runCurrent()
        assertEquals(0, session.playlist.currentIndex.value)
    }

    @Test
    fun testAutoResumeLoadsSavedProgressSilently() = runPlayerTest {
        val uri = TestUri("file:///resumed_video.mp4")
        // Save progress at 35 seconds; wait for it to surface through the DAO flow before the
        // resume path reads it.
        historyRepo.saveProgress(uri, 35_000L, 100_000L)
        awaitProgress(uri)

        val surface = android.view.Surface(android.graphics.SurfaceTexture(0))
        engine.attachSurface(surface)

        viewModel.openUri(uri)
        testScheduler.runCurrent()

        // Wait for IO path resolution and pump testScheduler for withContext(Dispatchers.Main)
        var loadCmd: List<String>? = null
        repeat(200) {
            runCurrent()
            loadCmd = fakeBridge.commands.find { it.firstOrNull() == "loadfile" }
            if (loadCmd != null) return@repeat
            delay(5)
        }

        assertNotNull("Expected loadfile command to be dispatched", loadCmd)
        assertTrue(loadCmd!!.any { it.contains("start=+35") })
    }

    @Test
    fun testReopenSameUriReloadsAndResumesPlayback() = runPlayerTest {
        val uri = TestUri("file:///same_video.mp4")
        viewModel.openUri(uri)
        testScheduler.runCurrent()
        fakeBridge.emitFileLoaded()
        testScheduler.runCurrent()

        // Simulate pausing on exit to list
        engine.pause()
        testScheduler.runCurrent()

        // Re-open same URI
        viewModel.openUri(uri)
        testScheduler.runCurrent()

        // Should have called load on engine and started loading
        assertEquals(uri.toString(), engine.currentUri.value?.toString())
    }

    @Test
    fun testInitialize_preservesPausedActiveSessionWithoutReloading() = runPlayerTest {
        val uri = TestUri("file:///paused_active.mp4")
        viewModel.openUri(uri, displayTitle = "Original Title")
        testScheduler.runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyFlag("pause", true)
        testScheduler.runCurrent()

        val loadCommandCountBefore = fakeBridge.commands.count { it.firstOrNull() == "loadfile" }

        // Simulate ViewModel / screen re-entry while session is active and PAUSED
        viewModel.initialize(uri)
        testScheduler.runCurrent()

        val loadCommandCountAfter = fakeBridge.commands.count { it.firstOrNull() == "loadfile" }
        assertEquals(loadCommandCountBefore, loadCommandCountAfter)
        assertEquals("Original Title", engine.mediaTitle.value)
    }

    private fun seedNonZeroZoomAndPan() {
        fakeBridge.setPropertyDouble("video-zoom", 1.25)
        fakeBridge.setPropertyDouble("video-pan-x", 0.15)
        fakeBridge.setPropertyDouble("video-pan-y", -0.25)
    }

    private fun assertZoomAndPanReset() {
        assertEquals(0.0, fakeBridge.properties["video-zoom"] as Double, 0.0001)
        assertEquals(0.0, fakeBridge.properties["video-pan-x"] as Double, 0.0001)
        assertEquals(0.0, fakeBridge.properties["video-pan-y"] as Double, 0.0001)
    }

    @Test
    fun testMediaSwitchingMethodsResetZoomAndPan() = runPlayerTest {
        val item1 = VideoMediaItem(1L, "file:///z1.mp4", "Z1", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///z2.mp4", "Z2", 2000L, 200L, 0, 0, 0L, "F")
        val item3 = VideoMediaItem(3L, "file:///z3.mp4", "Z3", 3000L, 300L, 0, 0, 0L, "F")

        seedNonZeroZoomAndPan()
        viewModel.setPlaylistAndPlay(listOf(item1, item2, item3), item1)
        runCurrent()
        assertZoomAndPanReset()

        seedNonZeroZoomAndPan()
        assertTrue(viewModel.playNext())
        runCurrent()
        assertZoomAndPanReset()

        seedNonZeroZoomAndPan()
        assertTrue(viewModel.playPrevious())
        runCurrent()
        assertZoomAndPanReset()

        seedNonZeroZoomAndPan()
        assertTrue(viewModel.playAtIndex(2))
        runCurrent()
        assertZoomAndPanReset()

        // Out-of-bounds navigation returns false and preserves existing zoom/pan.
        seedNonZeroZoomAndPan()
        assertFalse(viewModel.playNext())
        assertFalse(viewModel.playAtIndex(99))
        assertEquals(1.25, fakeBridge.properties["video-zoom"] as Double, 0.0001)

        seedNonZeroZoomAndPan()
        viewModel.openUri(TestUri("file:///z_open.mp4"))
        runCurrent()
        assertZoomAndPanReset()

        seedNonZeroZoomAndPan()
        viewModel.setSingleAndPlay(TestUri("file:///z_single.mp4"))
        runCurrent()
        assertZoomAndPanReset()
    }

    @Test
    fun testInitializeReentryDoesNotResetZoomAndPan() = runPlayerTest {
        val uri = TestUri("file:///zoom_reentry.mp4")
        viewModel.openUri(uri, displayTitle = "Zoomed")
        runCurrent()

        fakeBridge.emitFileLoaded()
        runCurrent()

        seedNonZeroZoomAndPan()
        viewModel.initialize(uri)
        runCurrent()

        assertEquals(1.25, fakeBridge.properties["video-zoom"] as Double, 0.0001)
        assertEquals(0.15, fakeBridge.properties["video-pan-x"] as Double, 0.0001)
        assertEquals(-0.25, fakeBridge.properties["video-pan-y"] as Double, 0.0001)
    }

    @Test
    fun testExplicitGpuNextFailureOffersSwitchToGpu() = runPlayerTest {
        backgroundScope.launch { viewModel.playbackUiState.collect {} }
        runCurrent()

        fakeBridge.attemptedRenderBackendResult = RenderBackendMode.GPU_NEXT.nativeCode
        fakeBridge.renderBackendFailureResult = -13
        fakeBridge.emitEvent(MpvNativeBridge.Event.RENDER_BACKEND)
        advanceUntilIdle()

        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = true),
            viewModel.playbackUiState.value.renderBackendNotice,
        )
    }

    @Test
    fun testSleepTimerTicksDoNotEmitPlaybackUiState() = runPlayerTest {
        val playbackEmissions = mutableListOf<PlayerPlaybackUiState>()
        backgroundScope.launch { viewModel.playbackUiState.collect { playbackEmissions += it } }
        backgroundScope.launch { viewModel.sleepTimerUiState.collect {} }
        runCurrent()
        val emissionsBeforeTimer = playbackEmissions.size

        viewModel.setSleepTimer(1)
        runCurrent()
        assertEquals(60L, viewModel.sleepTimerUiState.value.secondsRemaining)

        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(59L, viewModel.sleepTimerUiState.value.secondsRemaining)
        assertEquals(emissionsBeforeTimer, playbackEmissions.size)
    }

    @Test
    fun testAutoBackendFailureIsSurfacedWithoutSwitchAction() = runPlayerTest {
        // 自动档两条路都失败：必须透出失败，但不能给"切换到 gpu"这种无效动作。
        backgroundScope.launch { viewModel.playbackUiState.collect {} }
        runCurrent()

        fakeBridge.attemptedRenderBackendResult = RenderBackendMode.AUTO.nativeCode
        fakeBridge.renderBackendFailureResult = -20
        fakeBridge.emitEvent(MpvNativeBridge.Event.RENDER_BACKEND)
        advanceUntilIdle()

        assertEquals(
            RenderBackendNotice.Failed(errorCode = -20, canSwitchToGpu = false),
            viewModel.playbackUiState.value.renderBackendNotice,
        )
    }

    @Test
    fun testPlaylistPanelStateHydratesAndIgnoresSleepTimerTicks() = runPlayerTest {
        var playlistEmissions = 0
        backgroundScope.launch { viewModel.sheetStates.playlist.collect { playlistEmissions++ } }
        runCurrent()
        assertNotNull(viewModel.sheetStates.playlist.value)
        val emissionsBeforeTimer = playlistEmissions

        viewModel.setSleepTimer(1)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(emissionsBeforeTimer, playlistEmissions)
    }

    @Test
    fun testGpuBackendFailureIsSurfacedWithoutSwitchAction() = runPlayerTest {
        backgroundScope.launch { viewModel.playbackUiState.collect {} }
        runCurrent()

        fakeBridge.attemptedRenderBackendResult = RenderBackendMode.GPU.nativeCode
        fakeBridge.renderBackendFailureResult = -13
        fakeBridge.emitEvent(MpvNativeBridge.Event.RENDER_BACKEND)
        advanceUntilIdle()

        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = false),
            viewModel.playbackUiState.value.renderBackendNotice,
        )
    }

    @Test
    fun testRenderBackendNoticeMappingCoversEveryOutcome() {
        // 3 档 × 4 结果全部走同一条纯映射，不需要构造 ViewModel 或引擎。
        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = true),
            renderBackendNoticeOf(
                RenderBackendState(
                    failure = RenderBackendFailure(-13, RenderBackendMode.GPU_NEXT),
                )
            ),
        )
        assertEquals(
            RenderBackendNotice.Failed(errorCode = -20, canSwitchToGpu = false),
            renderBackendNoticeOf(
                RenderBackendState(
                    failure = RenderBackendFailure(-20, RenderBackendMode.AUTO),
                )
            ),
        )
        assertEquals(
            RenderBackendNotice.Failed(errorCode = -13, canSwitchToGpu = false),
            renderBackendNoticeOf(
                RenderBackendState(
                    failure = RenderBackendFailure(-13, RenderBackendMode.GPU),
                )
            ),
        )
        assertEquals(
            RenderBackendNotice.FellBack,
            renderBackendNoticeOf(RenderBackendState(fellBack = true)),
        )
        assertEquals(
            RenderBackendNotice.None,
            renderBackendNoticeOf(RenderBackendState()),
        )
    }

    private class FakeMediaRepository : MediaRepository {
        val queriedUris = mutableListOf<Uri>()
        var displayNameLookup: suspend (Uri) -> String? = { null }

        override suspend fun getVideos(): List<VideoMediaItem> = emptyList()

        override suspend fun getDisplayName(uri: Uri): String? {
            queriedUris += uri
            return displayNameLookup(uri)
        }
    }
}
