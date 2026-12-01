package dev.gyro.core.domain.usecase

import android.content.Context
import android.content.ContextWrapper
import android.net.TestUri
import android.net.Uri
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DefaultPlaybackHistoryRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.datastore.UserSettingsDataStoreFactory
import dev.gyro.core.domain.model.MEDIA_PAGE_SIZE
import dev.gyro.core.domain.model.MediaFeedQuery
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackSource
import dev.gyro.core.domain.model.PlaylistStep
import dev.gyro.core.domain.model.SessionEndReason
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.domain.session.DefaultPlaybackSession
import dev.gyro.core.domain.session.PlaybackSessionStateHolder
import dev.gyro.core.domain.session.PlaylistStateHolder
import dev.gyro.core.model.CustomFolderDetail
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.fakes.FakeMediaResourceResolver
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.NoProgressCause
import dev.gyro.engine.model.PlaybackError
import dev.gyro.engine.model.PlaybackFact
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
class DomainUseCasesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mockUriRule = MockUriRule()

    private var testDispatcher = StandardTestDispatcher()

    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var fakeHistoryDao: FakePlaybackHistoryDao
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var subtitleRepo: SubtitleRepository
    private lateinit var mediaRepo: FakeMediaRepo
    private lateinit var sessionStateHolder: PlaybackSessionStateHolder
    private lateinit var playlistStateHolder: PlaylistStateHolder
    private lateinit var testScope: CoroutineScope

    private var serviceStartCalls = 0
    private var serviceStopCalls = 0
    private var thumbnailReleaseCalls = 0

    private val fakeServiceLauncher = object : PlaybackServiceLauncher {
        override fun start() { serviceStartCalls++ }
        override fun stop() { serviceStopCalls++ }
    }

    private val fakeThumbnailRepo = object : ThumbnailRepository {
        override suspend fun getThumbnail(uri: Uri?, timeMs: Long) = null
        override fun release() { thumbnailReleaseCalls++ }
    }

    private class FakeMediaRepo : MediaRepository {
        var videos: List<VideoMediaItem> = emptyList()
        var getVideosCalls = 0
        val names = mutableMapOf<String, String>()
        var onGetDisplayName: (suspend (Uri) -> String?)? = null

        // The repository owns the cache now: it lives here, not in each collector's flow.
        private val cached = MutableStateFlow<List<VideoMediaItem>?>(null)
        override fun observeVideos(): StateFlow<List<VideoMediaItem>?> = cached

        override fun ensureLoaded() {
            if (cached.value == null) {
                getVideosCalls++
                cached.value = videos
            }
        }

        override fun requestRefresh() {
            getVideosCalls++
            cached.value = videos
        }

        override fun observeFolderIds(): Flow<List<String>> = cached.map { rows ->
            rows.orEmpty().map { it.folderId }.distinct().sorted()
        }

        // Mirrors the GROUP BY in MediaItemDao.
        override fun observeFolderSummaries(): Flow<List<MediaFolderSummary>> = cached.map { rows ->
            rows.orEmpty()
                .groupBy { it.folderId }
                .map { (folderId, items) ->
                    MediaFolderSummary(
                        folderId = folderId,
                        folderName = items.first().folderName,
                        videoCount = items.size,
                        totalSizeBytes = items.sumOf { it.sizeBytes },
                        latestModified = items.maxOf { it.dateModified },
                        previewUriString = items.first().uriString,
                    )
                }
                .sortedBy { it.folderName.lowercase() }
        }

        // Mirrors the SQL in MediaItemDao: same filter, same CASE-based ordering, same uri tie-break.
        override fun observeFiltered(
            folder: String?,
            search: String,
            sort: MediaSort,
            limit: Int,
            offset: Int,
        ): Flow<List<VideoMediaItem>> = cached.map { rows ->
            val matching = rows.orEmpty()
                .filter { video ->
                    // 生产 SQL 按 COALESCE(folderKey,'legacy:'||folderName) 过滤，这里必须一致。
                    (folder == null || video.folderId == folder) &&
                        (search.isEmpty() || video.displayName.contains(search, ignoreCase = true))
                }
                .sortedWith(comparatorFor(sort))
            val window = if (offset > 0) matching.drop(offset) else matching
            if (limit >= 0) window.take(limit) else window
        }

        override fun observeFilteredCount(folder: String?, search: String): Flow<Int> = cached.map { rows ->
            rows.orEmpty().count { video ->
                (folder == null || video.folderId == folder) &&
                    (search.isEmpty() || video.displayName.contains(search, ignoreCase = true))
            }
        }

        private fun comparatorFor(sort: MediaSort): Comparator<VideoMediaItem> =
            when (sort) {
                MediaSort.DATE_MODIFIED_DESC ->
                    compareByDescending<VideoMediaItem> { it.dateModified }.thenBy { it.uriString }
                MediaSort.DATE_MODIFIED_ASC ->
                    compareBy<VideoMediaItem> { it.dateModified }.thenBy { it.uriString }
                MediaSort.NAME_ASC ->
                    compareBy<VideoMediaItem> { it.displayName.lowercase() }.thenBy { it.uriString }
                MediaSort.NAME_DESC ->
                    compareByDescending<VideoMediaItem> { it.displayName.lowercase() }.thenBy { it.uriString }
                MediaSort.SIZE_DESC ->
                    compareByDescending<VideoMediaItem> { it.sizeBytes }.thenBy { it.uriString }
                MediaSort.SIZE_ASC ->
                    compareBy<VideoMediaItem> { it.sizeBytes }.thenBy { it.uriString }
                MediaSort.DURATION_DESC ->
                    compareByDescending<VideoMediaItem> { it.durationMs }.thenBy { it.uriString }
                MediaSort.DURATION_ASC ->
                    compareBy<VideoMediaItem> { it.durationMs }.thenBy { it.uriString }
            }

        override suspend fun getVideos(): List<VideoMediaItem> {
            getVideosCalls++
            return videos
        }
        override suspend fun getDisplayName(uri: Uri): String? =
            onGetDisplayName?.invoke(uri) ?: names[uri.toString()] ?: "Fake Video"
    }

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        serviceStartCalls = 0
        serviceStopCalls = 0
        thumbnailReleaseCalls = 0

        val filesDir = tempFolder.newFolder("usecase_test")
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

        fakeHistoryDao = FakePlaybackHistoryDao()
        historyRepo = DefaultPlaybackHistoryRepository(fakeHistoryDao, testScope)
        subtitleRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> = emptyList()
            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean =
                consume(subtitleUri.toString())
        }
        mediaRepo = FakeMediaRepo()
        sessionStateHolder = PlaybackSessionStateHolder()
        playlistStateHolder = PlaylistStateHolder()
    }

    @After
    fun tearDown() {
        engine.release()
        testScope.cancel()
        Dispatchers.resetMain()
    }

    private fun runCaseTest(body: suspend TestScope.() -> Unit) = runTest(testDispatcher) {
        try {
            body()
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun testSavePlaybackProgressUseCase_guardsMismatchedExpectedUri() = runCaseTest {
        val useCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val uri1 = TestUri("file:///test/save1.mp4")
        val uri2 = TestUri("file:///test/save2.mp4")

        engine.load(uri1, startPositionMs = 0L, displayTitle = "Save Test")
        runCurrent()

        fakeBridge.emitPropertyDouble("time-pos", 12.0)
        fakeBridge.emitPropertyDouble("duration", 60.0)
        runCurrent()

        // Mismatched expectedUri must not write uri1's position under uri2
        useCase(expectedUri = uri2)
        runCurrent()
        assertNull(historyRepo.getProgress(uri2))

        useCase(expectedUri = uri1)
        runCurrent()

        val progress = historyRepo.getProgress(uri1)
        assertNotNull(progress)
        assertEquals(12000L, progress?.positionMs)
        assertEquals(60000L, progress?.durationMs)
        assertEquals("Save Test", fakeHistoryDao.getByUri(uri1.toString())?.title)
    }

    @Test
    fun testSavePlaybackProgressUseCase_persistsDurationOnNaturalEnd() = runCaseTest {
        val useCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val uri = TestUri("file:///test/finish.mp4")

        engine.load(uri, startPositionMs = 0L, displayTitle = "Finish Test")
        runCurrent()
        fakeBridge.emitPropertyDouble("time-pos", 58.0)
        fakeBridge.emitPropertyDouble("duration", 60.0)
        runCurrent()

        // mpv EOF：END_FILE(EOF) 后引擎进入 ENDED，time-pos 归零。
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.EOF)
        runCurrent()
        fakeBridge.emitPropertyDouble("time-pos", 0.0)
        runCurrent()

        useCase()
        runCurrent()

        // 播完的存档必须按片长落盘（保留为「已看完」记录），
        // 而不是落 0 触发仓库的「本地媒体进度 <2s 视为误触」清理，导致整条历史凭空消失。
        val progress = historyRepo.getProgress(uri)
        assertNotNull(progress)
        assertEquals(60000L, progress?.positionMs)
        assertTrue(progress?.isCompleted == true)
    }

    @Test
    fun testSaveAndLoadMediaUseCase_persistsAndBackfillsVideoDimensionsAndHdr() = runCaseTest {
        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val uri = TestUri("gyrosmb://nas/movies/dune.mkv")

        engine.geometry.setDisplayCapabilities(
            dev.gyro.engine.model.HdrDisplayCapabilities(
                supportedHdrTypes = setOf(
                    dev.gyro.engine.model.HdrDisplayCapabilities.HdrType.HDR10,
                    dev.gyro.engine.model.HdrDisplayCapabilities.HdrType.HLG,
                ),
                peakLuminanceNits = 1000f,
            )
        )
        engine.load(uri, startPositionMs = 0L, displayTitle = "Dune")
        runCurrent()
        fakeBridge.properties["track-list/count"] = 1L
        fakeBridge.properties["track-list/0/type"] = "video"
        fakeBridge.properties["track-list/0/demux-w"] = 1920L
        fakeBridge.properties["track-list/0/demux-h"] = 1080L
        fakeBridge.properties["video-params/gamma"] = "pq"
        fakeBridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        fakeBridge.emitFileLoaded(mediaTitle = "Dune")
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        runCurrent()

        saveUseCase()
        runCurrent()

        val saved = historyRepo.getProgress(uri)
        assertEquals(1920, saved?.videoWidth)
        assertEquals(1080, saved?.videoHeight)
        assertEquals(true, saved?.isHdr)

        // 重启会话或以未知尺寸入口（Single / 0x0 item）重新打开时，LoadMediaUseCase 应从历史回填宽高（HDR 色彩空间需等解码探测后协商，不做预热）
        engine.stop()
        runCurrent()
        val loadUseCase = buildLoadUseCase()
        loadUseCase(PlaybackSource.Single(uri = uri))
        runCurrent()

        assertEquals(1920, engine.state.value.videoDimensions.width)
        assertEquals(1080, engine.state.value.videoDimensions.height)
        assertTrue(engine.state.value.geometryReady)
    }

    private fun buildLoadUseCase(
        subRepo: SubtitleRepository = subtitleRepo,
    ) = LoadMediaUseCase(
        engine = engine,
        mediaRepository = mediaRepo,
        historyRepository = historyRepo,
        settingsRepository = settingsRepo,
        subtitleRepository = subRepo,
        serviceLauncher = fakeServiceLauncher,
        sessionStateHolder = sessionStateHolder,
        playlistStateHolder = playlistStateHolder,
        saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
        scope = testScope,
    )

    @Test
    fun testEndPlaybackSessionUseCase_distinguishesEndReason() = runCaseTest {
        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val endUseCase = EndPlaybackSessionUseCase(
            engine = engine,
            saveProgressUseCase = saveUseCase,
            thumbnailRepository = fakeThumbnailRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
        )

        sessionStateHolder.setSessionActive(true)
        val uri = TestUri("file:///test/end.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "End Test")
        runCurrent()

        fakeBridge.emitPropertyDouble("time-pos", 25.0)
        fakeBridge.emitPropertyDouble("duration", 100.0)
        runCurrent()

        endUseCase(SessionEndReason.USER_EXIT)
        runCurrent()

        assertEquals(1, serviceStopCalls)
        assertEquals(1, thumbnailReleaseCalls)
        assertTrue(fakeBridge.properties["pause"] == true)
        assertNull(engine.currentUri.value)
        assertTrue(playlistStateHolder.items.value.isEmpty())

        val progress = historyRepo.getProgress(uri)
        assertNotNull(progress)
        assertEquals(25000L, progress?.positionMs)

        // SERVICE_STOPPED must not request redundant service stop
        sessionStateHolder.setSessionActive(true)
        endUseCase(SessionEndReason.SERVICE_STOPPED)
        runCurrent()
        assertEquals(1, serviceStopCalls)
        assertEquals(2, thumbnailReleaseCalls)
    }

    @Test
    fun testEndPlaybackSession_cancelsInFlightPlaylistLoadAndPreventsZombiePlayback() = runCaseTest {
        var lookupCancelled = false
        mediaRepo.onGetDisplayName = {
            try {
                awaitCancellation()
            } finally {
                lookupCancelled = true
            }
        }

        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val loadUseCase = buildLoadUseCase()
        val navigatePlaylistUseCase = NavigatePlaylistUseCase(playlistStateHolder, sessionStateHolder, loadUseCase)
        val endUseCase = EndPlaybackSessionUseCase(
            engine = engine,
            saveProgressUseCase = saveUseCase,
            thumbnailRepository = fakeThumbnailRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
        )

        val item1 = VideoMediaItem(1L, "content://videos/1", "", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "content://videos/2", "", 2000L, 200L, 0, 0, 0L, "F")
        playlistStateHolder.setPlaylist(listOf(item1, item2), 0)

        assertTrue(navigatePlaylistUseCase(PlaylistStep.Next))
        runCurrent()
        assertNull(engine.currentUri.value)

        endUseCase(SessionEndReason.USER_EXIT)
        runCurrent()

        assertTrue(lookupCancelled)
        assertNull(engine.currentUri.value)
        assertEquals(1, thumbnailReleaseCalls)
    }

    @Test
    fun testNavigatePlaylistUseCase_stepsAndBounds() = runCaseTest {
        val loadUseCase = buildLoadUseCase()
        val navigatePlaylistUseCase = NavigatePlaylistUseCase(playlistStateHolder, sessionStateHolder, loadUseCase)

        val item1 = VideoMediaItem(1L, "file:///1.mp4", "One", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///2.mp4", "Two", 2000L, 200L, 0, 0, 0L, "F")

        loadUseCase(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()
        assertEquals(0, playlistStateHolder.currentIndex.value)
        assertFalse(navigatePlaylistUseCase(PlaylistStep.Previous))

        assertTrue(navigatePlaylistUseCase(PlaylistStep.Next))
        runCurrent()
        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertFalse(navigatePlaylistUseCase(PlaylistStep.Next))

        assertTrue(navigatePlaylistUseCase(PlaylistStep.Previous))
        runCurrent()
        assertEquals(0, playlistStateHolder.currentIndex.value)

        assertTrue(navigatePlaylistUseCase(PlaylistStep.AtIndex(1)))
        runCurrent()
        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertFalse(navigatePlaylistUseCase(PlaylistStep.AtIndex(99)))
    }

    @Test
    fun testLoadMediaUseCase_resumesFromHistory() = runCaseTest {
        val uri = TestUri("file:///test/resume.mp4")
        historyRepo.saveProgress(uri, positionMs = 15000L, durationMs = 60000L)
        runCurrent()

        val loadUseCase = buildLoadUseCase()

        loadUseCase(PlaybackSource.UriItem(uri = uri, displayTitle = "Resume Video"))
        runCurrent()

        assertEquals(1, serviceStartCalls)
        assertEquals(uri, engine.currentUri.value)
        assertEquals(15000L, engine.timePosMs.value)
    }

    @Test
    fun testHandleAppBackgroundUseCase_checkpointsAndRespectsBackgroundAudioSetting() = runCaseTest {
        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = settingsRepo,
            saveProgressUseCase = saveUseCase,
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )

        sessionStateHolder.setSessionActive(true)
        val uri = TestUri("file:///test/bg.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "BG Test")
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 33.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        // Default backgroundAudio is false -> checkpoints progress and pauses playback
        bgUseCase(isPip = false)
        runCurrent()

        assertEquals(33_000L, historyRepo.getProgress(uri)?.positionMs)
        assertTrue(fakeBridge.properties["pause"] == true)
    }

    @Test
    fun testHandleAppBackgroundUseCase_pausesBufferingAndSavesPausedPosition() = runCaseTest {
        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = settingsRepo,
            saveProgressUseCase = saveUseCase,
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )

        sessionStateHolder.setSessionActive(true)
        engine.setBackgroundPlaybackAllowed(true)
        val uri = TestUri("file:///test/buffering_bg.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "Buffering BG")
        runCurrent()

        // Even while BUFFERING (isPlaying == false), backgrounding must disarm headless and pause
        bgUseCase(isPip = false)
        runCurrent()

        assertFalse(engine.isBackgroundPlaybackAllowed)
        assertTrue(fakeBridge.properties["pause"] == true)

        // When paused with a scrub position, backgrounding must still checkpoint the paused position
        engine.attachSurface()
        fakeBridge.emitFileLoaded(mediaTitle = "Buffering BG")
        fakeBridge.emitPropertyDouble("duration", 100.0)
        fakeBridge.emitPropertyDouble("time-pos", 42.0)
        fakeBridge.emitPropertyFlag("pause", true)
        runCurrent()

        bgUseCase(isPip = false)
        runCurrent()

        assertEquals(42_000L, historyRepo.getProgress(uri)?.positionMs)
        assertEquals("Buffering BG", fakeHistoryDao.getByUri(uri.toString())?.title)
    }

    @Test
    fun testHandleAppBackgroundUseCase_onPipDismissedPausesAndSavesWithoutEndingSession() = runCaseTest {
        settingsRepo.setBackgroundAudio(true)
        runCurrent()

        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = settingsRepo,
            saveProgressUseCase = saveUseCase,
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )

        sessionStateHolder.setSessionActive(true)
        engine.attachSurface()
        val uri = TestUri("file:///test/pip_dismiss.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "PiP Dismiss")
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 45.0)
        fakeBridge.emitPropertyFlag("pause", false)
        engine.setBackgroundPlaybackAllowed(true)
        runCurrent()

        bgUseCase.onPipDismissed()
        runCurrent()

        assertEquals(45_000L, historyRepo.getProgress(uri)?.positionMs)
        assertFalse(engine.isSurfaceAttached)
        assertFalse(engine.isBackgroundPlaybackAllowed)
        assertTrue(fakeBridge.properties["pause"] == true)
        assertTrue(sessionStateHolder.sessionActive.value)
        assertEquals(uri, engine.currentUri.value)
    }

    @Test
    fun testHandleAppBackgroundUseCase_onPipDismissedWhenSessionInactiveIsNoOp() = runCaseTest {
        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = settingsRepo,
            saveProgressUseCase = saveUseCase,
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )

        engine.attachSurface()
        val uri = TestUri("file:///test/pip_inactive.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "Inactive")
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        bgUseCase.onPipDismissed()
        runCurrent()

        assertEquals(false, fakeBridge.properties["pause"])
        assertNull(historyRepo.getProgress(uri))
    }

    @Test
    fun testSessionMonitor_restartsServiceWhenPlaybackResumesFromPause() = runCaseTest {
        engine.attachSurface()
        val loadUseCase = buildLoadUseCase()
        val uri = TestUri("file:///test/resume_service.mp4")

        loadUseCase(PlaybackSource.UriItem(uri = uri, displayTitle = "Resume Service"))
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        fakeBridge.emitPropertyFlag("pause", true)
        runCurrent()
        val beforeResume = serviceStartCalls

        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        assertEquals(beforeResume + 1, serviceStartCalls)
    }

    @Test
    fun testAWedgedCoreIsReportedAsUnrecoverableButAMissingPictureIsNot() = runCaseTest {
        val holder = PlaybackSessionStateHolder()
        holder.setSessionActive(true)
        val events = mutableListOf<PlaybackSessionEvent>()
        val collector = launch { holder.events.collect { events += it } }
        runCurrent()

        val uri = TestUri("file:///test/wedged.mkv")
        fun snapshot(error: PlaybackError) = PlaybackSnapshot(
            playbackState = PlaybackState.ERROR,
            currentUri = uri,
            hwdecCurrent = "mediacodec",
            error = error,
        )

        // No picture: the core still answers, so the answer is a decoder change, not a process exit.
        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(NoProgressCause.NO_PICTURE, 6_000L, "mediacodec"),
            snapshot = snapshot(
                PlaybackError.NoProgress(NoProgressCause.NO_PICTURE, 6_000L, "mediacodec")
            ),
            currentTimePosMs = 0L,
            setEngineHwdec = { },
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.none { it is PlaybackSessionEvent.EngineUnrecoverable })

        // No data while core is still alive: timeout/demux error, never kills the process.
        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(NoProgressCause.NO_DATA, 10_000L, "mediacodec"),
            snapshot = snapshot(
                PlaybackError.NoProgress(NoProgressCause.NO_DATA, 10_000L, "mediacodec")
            ),
            currentTimePosMs = 0L,
            setEngineHwdec = { },
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.none { it is PlaybackSessionEvent.EngineUnrecoverable })
        assertTrue(holder.failureReason.value is PlaybackFailureReason.DemuxError)

        // Core failed liveness probe: every later load would queue behind the same blocked call.
        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(NoProgressCause.CORE_UNRESPONSIVE, 10_000L, "mediacodec"),
            snapshot = snapshot(
                PlaybackError.NoProgress(NoProgressCause.CORE_UNRESPONSIVE, 10_000L, "mediacodec")
            ),
            currentTimePosMs = 0L,
            setEngineHwdec = { },
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.any { it is PlaybackSessionEvent.EngineUnrecoverable })
        assertTrue(holder.failureReason.value is PlaybackFailureReason.PlayerUnresponsive)

        collector.cancel()
    }

    @Test
    fun testHwdecFallbackIsDrivenByTypedPlaybackErrorThenReportsCodecCrashOnExplicitRetry() = runCaseTest {
        val holder = PlaybackSessionStateHolder()
        holder.setSessionActive(true)

        val events = mutableListOf<PlaybackSessionEvent>()
        val collector = backgroundScope.launch { holder.events.collect { events.add(it) } }
        runCurrent()

        val uri = TestUri("content://media/external/video/media/hw_fail")
        var appliedHwdec: HwdecMode? = null
        var reloads = 0

        fun failureSnapshot() = PlaybackSnapshot(
            playbackState = PlaybackState.ERROR,
            currentUri = uri,
            hwdecCurrent = "mediacodec",
            error = PlaybackError.PlaybackFailed("failed to decode", RuntimeException("boom")),
        )

        holder.onEngineFact(
            fact = PlaybackFact.DecoderFailed("mediacodec"),
            snapshot = failureSnapshot(),
            currentTimePosMs = 0L,
            setEngineHwdec = { appliedHwdec = it },
            reloadUri = { _, _, _, _, _ -> reloads++ },
            reloadRawTarget = { },
        )
        runCurrent()

        assertEquals(HwdecMode.SOFTWARE, appliedHwdec)
        assertEquals(1, reloads)
        assertTrue(events.any { it is PlaybackSessionEvent.HwdecAutoFallback })
        assertNull(holder.failureReason.value)

        // Switching back to hardware by hand and failing again must not loop: the one-shot retry is
        // already spent, so the failure surfaces as a decoder crash instead of falling back twice.
        holder.onExplicitHwdecSelected(HwdecMode.HARDWARE_DIRECT)
        holder.onEngineFact(
            fact = PlaybackFact.DecoderFailed("mediacodec"),
            snapshot = failureSnapshot(),
            currentTimePosMs = 0L,
            setEngineHwdec = { appliedHwdec = it },
            reloadUri = { _, _, _, _, _ -> reloads++ },
            reloadRawTarget = { },
        )

        assertEquals(1, reloads)
        assertTrue(holder.failureReason.value is PlaybackFailureReason.CodecCrash)

        collector.cancel()
    }

    @Test
    fun testReloadWithoutExplicitHeadersReusesTheSessionHeaders() = runCaseTest {
        val loadUseCase = buildLoadUseCase()
        val uri = TestUri("https://cdn.example.com/protected.mp4")

        loadUseCase(
            PlaybackSource.Single(
                uri = uri,
                displayTitle = "Protected",
                httpHeaders = mapOf("Authorization" to "Bearer token"),
            )
        )
        runCurrent()
        assertTrue((fakeBridge.properties["http-header-fields"] as? String).orEmpty().contains("Bearer token"))

        // A hwdec fallback or a retry reloads the same URI without headers. Losing them would turn
        // the second request into a 401 that the user only sees as "decode failed".
        fakeBridge.properties["http-header-fields"] = ""
        loadUseCase(PlaybackSource.UriItem(uri = uri))
        runCurrent()
        assertTrue((fakeBridge.properties["http-header-fields"] as? String).orEmpty().contains("Bearer token"))
    }

    @Test
    fun testFailureBeforeAnyDecodeDoesNotTriggerHwdecFallback() = runCaseTest {
        val holder = PlaybackSessionStateHolder()
        holder.setSessionActive(true)

        val uri = TestUri("file:///test/never_decoded.mkv")
        var appliedHwdec: HwdecMode? = null
        var reloads = 0

        holder.onEngineFact(
            fact = PlaybackFact.DecoderFailed(""),
            snapshot = PlaybackSnapshot(
                playbackState = PlaybackState.ERROR,
                currentUri = uri,
                // No decoder ran for this file: hardware was only requested.
                hwdecCurrent = "",
                hwdecRequested = "mediacodec",
                error = PlaybackError.PlaybackFailed("failed to decode", RuntimeException("boom")),
            ),
            currentTimePosMs = 0L,
            setEngineHwdec = { appliedHwdec = it },
            reloadUri = { _, _, _, _, _ -> reloads++ },
            reloadRawTarget = { },
        )
        runCurrent()

        assertNull(appliedHwdec)
        assertEquals(0, reloads)
        assertTrue(holder.failureReason.value is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun testObservePlaybackSessionUseCase_seedsSynchronously() = runCaseTest {
        val observeSession = ObservePlaybackSessionUseCase(sessionStateHolder, engine, testScope)
        val uri = TestUri("file:///test/active.mp4")
        sessionStateHolder.setSessionActive(true)
        engine.load(uri, displayTitle = "Active")
        runCurrent()

        val stateFlow = observeSession()
        assertTrue(stateFlow.value.isActive)
        assertEquals(uri, stateFlow.value.activeUri)
    }

    @Test
    fun testObserveMediaFeedUseCase_reactsToCustomFoldersWithoutRedundantScanOnSearch() = runCaseTest {
        val customFoldersFlow = MutableStateFlow<Set<Uri>>(emptySet())
        val fakeCustomFolderRepo = object : CustomFolderRepository {
            override val savedFolderUris = customFoldersFlow
            override suspend fun addFolder(treeUri: Uri) = true
            override suspend fun removeFolder(treeUri: Uri) {}
            override suspend fun getFolderDetails(): List<CustomFolderDetail> = emptyList()
            override suspend fun scanCustomFolders(): List<VideoMediaItem> = emptyList()
        }

        val v1 = VideoMediaItem(1L, "file:///a.mp4", "Alpha.mp4", 1000L, 10L, 0, 0, 0L, "Movies")
        val v2 = VideoMediaItem(2L, "file:///b.mp4", "Beta.mkv", 2000L, 20L, 0, 0, 0L, "Anime")
        mediaRepo.videos = listOf(v1, v2)

        val observeFeed = ObserveMediaFeedUseCase(mediaRepo, fakeCustomFolderRepo, historyRepo)
        val queryFlow = MutableStateFlow(MediaFeedQuery())

        val feedState = observeFeed(queryFlow).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()

        val initial = feedState.first { it is MediaFeedState.Ready }.ready()
        assertEquals(1, mediaRepo.getVideosCalls)
        assertEquals(2, initial.filteredVideos.size)
        // 文件夹以身份标识暴露：这些条目没有 folderKey，落到 legacy 前缀。
        assertEquals(listOf("legacy:Anime", "legacy:Movies"), initial.folders)

        // Search query filters in-memory without re-scanning MediaRepository
        queryFlow.value = queryFlow.value.copy(searchQuery = "beta")
        runCurrent()
        val searched = feedState.value.ready()
        assertEquals("Beta.mkv", searched.filteredVideos.single().displayName)
        assertEquals(1, mediaRepo.getVideosCalls)

        // Adding a custom folder in Settings triggers a fresh scan
        customFoldersFlow.value = setOf(TestUri("content://tree/custom"))
        runCurrent()
        assertEquals(2, mediaRepo.getVideosCalls)
    }

    @Test
    fun `hiding a folder keys off identity so a same-named sibling stays visible`() = runTest {
        val customFoldersFlow = MutableStateFlow<Set<Uri>>(emptySet())
        val fakeCustomFolderRepo = object : CustomFolderRepository {
            override val savedFolderUris = customFoldersFlow
            override suspend fun addFolder(treeUri: Uri) = true
            override suspend fun removeFolder(treeUri: Uri) {}
            override suspend fun getFolderDetails(): List<CustomFolderDetail> = emptyList()
            override suspend fun scanCustomFolders(): List<VideoMediaItem> = emptyList()
        }

        val showOne = VideoMediaItem(
            1L, "content://m/1", "a.mp4", 1_000L, 10L, 0, 0, 0L, "S1",
            folderKey = "ms:Movies/Show1/S1",
        )
        val showTwo = VideoMediaItem(
            2L, "content://m/2", "b.mp4", 2_000L, 20L, 0, 0, 0L, "S1",
            folderKey = "ms:Movies/Show2/S1",
        )
        mediaRepo.videos = listOf(showOne, showTwo)

        val observeFeed = ObserveMediaFeedUseCase(mediaRepo, fakeCustomFolderRepo, historyRepo)
        val queryFlow = MutableStateFlow(MediaFeedQuery())

        val feedState = observeFeed(queryFlow).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()

        val initial = feedState.first { it is MediaFeedState.Ready }.ready()
        assertEquals(2, initial.filteredVideos.size)
        assertEquals(
            listOf("ms:Movies/Show1/S1", "ms:Movies/Show2/S1"),
            initial.folderSummaries.map { it.folderId }.sorted(),
        )

        // 按名字隐藏会把另一个 S1 一起隐藏——这正是要防的。
        queryFlow.value = queryFlow.value.copy(hiddenFolders = setOf("ms:Movies/Show1/S1"))
        runCurrent()

        val hidden = feedState.value.ready()
        assertEquals(listOf("b.mp4"), hidden.filteredVideos.map { it.displayName })
        assertEquals(listOf("ms:Movies/Show2/S1"), hidden.folderSummaries.map { it.folderId })
        assertEquals(1, hidden.totalCount)
        assertEquals(listOf("ms:Movies/Show2/S1"), hidden.folders)
    }

    @Test
    fun testLoadMediaUseCase_attachesCompanionSubtitlesAndRejectsStaleDescriptor() = runCaseTest {
        val subUri = TestUri("content://subs/1.srt")
        var findCalls = 0
        var openCalls = 0
        var lastAccepted: Boolean? = null
        var staleAccepted: Boolean? = null
        var openGate: CompletableDeferred<Unit>? = null
        val trackingSubRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> {
                findCalls++
                return listOf(subUri)
            }

            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean {
                openCalls++
                val gate = openGate
                if (gate != null) {
                    try {
                        gate.await()
                    } catch (e: CancellationException) {
                        staleAccepted = consume("fdclose://stale")
                        throw e
                    }
                }
                val accepted = consume("fdclose://42")
                lastAccepted = accepted
                return accepted
            }
        }

        val loadUseCase = buildLoadUseCase(subRepo = trackingSubRepo)

        val uri = TestUri("file:///test/movie.mkv")
        loadUseCase(PlaybackSource.Single(uri = uri, displayTitle = "Movie"))
        runCurrent()

        // While AwaitingSurface, companion subtitles must NOT be queried or opened
        assertEquals(0, findCalls)
        assertEquals(0, openCalls)
        assertTrue(fakeBridge.findCommands("sub-add").isEmpty())

        // Attaching surface moves phase to Submitting, still before FILE_LOADED
        engine.attachSurface()
        runCurrent()
        assertEquals(0, findCalls)
        assertEquals(0, openCalls)
        assertTrue(fakeBridge.findCommands("sub-add").isEmpty())

        // Once FILE_LOADED arrives (SessionPhase.Loaded), subtitles are opened & attached
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals(1, findCalls)
        assertEquals(1, openCalls)
        assertEquals(true, lastAccepted)
        assertTrue(fakeBridge.findCommands("sub-add").any { it.contains("fdclose://42") })

        // Verify a stale descriptor is rejected if another load supersedes it mid-open
        val gate = CompletableDeferred<Unit>()
        openGate = gate
        val uri2 = TestUri("file:///test/movie2.mkv")
        val uri3 = TestUri("file:///test/movie3.mkv")
        loadUseCase(PlaybackSource.Single(uri = uri2, displayTitle = "Movie 2"))
        runCurrent()
        fakeBridge.emitFileLoaded()
        runCurrent()
        assertEquals(2, openCalls)

        // Supersede uri2 with uri3 before openGate completes -> stale descriptor must be rejected
        openGate = null
        loadUseCase(PlaybackSource.Single(uri = uri3, displayTitle = "Movie 3"))
        runCurrent()
        assertEquals(false, staleAccepted)
        assertEquals(1, fakeBridge.findCommands("sub-add").size)
    }

    @Test
    fun testLoadMediaUseCase_skipsSubtitlesOnFailedLoad() = runCaseTest {
        val subUri = TestUri("content://subs/1.srt")
        var findCalls = 0
        var openCalls = 0
        val trackingSubRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> {
                findCalls++
                return listOf(subUri)
            }

            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean {
                openCalls++
                return consume("fdclose://99")
            }
        }

        val loadUseCase = buildLoadUseCase(subRepo = trackingSubRepo)

        settingsRepo.setDefaultHwdec(HwdecMode.SOFTWARE)
        runCurrent()

        engine.attachSurface()
        val uri = TestUri("file:///test/broken.mkv")
        loadUseCase(PlaybackSource.Single(uri = uri, displayTitle = "Broken"))
        runCurrent()

        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()

        assertEquals(0, findCalls)
        assertEquals(0, openCalls)
        assertTrue(fakeBridge.findCommands("sub-add").isEmpty())
    }

    @Test
    fun testObserveMediaFeedUseCase_sharesOneCachedSnapshotAndSkipsRescanOnProgress() = runCaseTest {
        val customFoldersFlow = MutableStateFlow<Set<Uri>>(emptySet())
        val fakeCustomFolderRepo = object : CustomFolderRepository {
            override val savedFolderUris = customFoldersFlow
            override suspend fun addFolder(treeUri: Uri) = true
            override suspend fun removeFolder(treeUri: Uri) {}
            override suspend fun getFolderDetails(): List<CustomFolderDetail> = emptyList()
            override suspend fun scanCustomFolders(): List<VideoMediaItem> = emptyList()
        }

        val v1 = VideoMediaItem(1L, "file:///a.mp4", "Alpha.mp4", 1000L, 10L, 0, 0, 0L, "Movies")
        mediaRepo.videos = listOf(v1)

        val observeFeed = ObserveMediaFeedUseCase(mediaRepo, fakeCustomFolderRepo, historyRepo)
        val query1 = MutableStateFlow(MediaFeedQuery())
        val query2 = MutableStateFlow(MediaFeedQuery())

        val feed1 = observeFeed(query1).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()
        assertEquals(1, feed1.value.ready().rawVideos.size)
        val scansAfterFirstLoad = mediaRepo.getVideosCalls

        // A second collector reads the same repository snapshot. Revisiting the screen must not
        // trigger another scan — that was the whole point of moving the cache out of the flow.
        val feed2 = observeFeed(query2).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()
        assertEquals(1, feed2.value.ready().rawVideos.size)
        assertEquals(1, feed1.value.ready().rawVideos.size)
        assertEquals(scansAfterFirstLoad, mediaRepo.getVideosCalls)

        // Saving progress (10s checkpoint) updates playbackMap without re-scanning mediaRepository
        historyRepo.saveProgress(TestUri("file:///a.mp4"), 5_000L, 10_000L, "Alpha")
        runCurrent()
        assertEquals(scansAfterFirstLoad, mediaRepo.getVideosCalls)
        assertEquals(5_000L, feed1.value.ready().playbackMap["file:///a.mp4"]?.positionMs)
    }

    @Test
    fun testObserveMediaFeedUseCase_pagesTheWindowAndReportsMore() = runCaseTest {
        val customFoldersFlow = MutableStateFlow<Set<Uri>>(emptySet())
        val fakeCustomFolderRepo = object : CustomFolderRepository {
            override val savedFolderUris = customFoldersFlow
            override suspend fun addFolder(treeUri: Uri) = true
            override suspend fun removeFolder(treeUri: Uri) {}
            override suspend fun getFolderDetails(): List<CustomFolderDetail> = emptyList()
            override suspend fun scanCustomFolders(): List<VideoMediaItem> = emptyList()
        }

        // One and a bit pages, so the boundary is visible.
        mediaRepo.videos = (1..(MEDIA_PAGE_SIZE + 20)).map { index ->
            VideoMediaItem(
                id = index.toLong(),
                uriString = "file:///video$index.mp4",
                displayName = "video$index.mp4",
                durationMs = 1_000L,
                sizeBytes = 1_000L,
                width = 0,
                height = 0,
                dateModified = index.toLong(),
                folderName = "Movies",
            )
        }

        val observeFeed = ObserveMediaFeedUseCase(mediaRepo, fakeCustomFolderRepo, historyRepo)
        val query = MutableStateFlow(MediaFeedQuery())

        val feed = observeFeed(query).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()

        val firstPage = feed.value.ready()
        assertEquals(MEDIA_PAGE_SIZE, firstPage.filteredVideos.size)
        assertEquals(MEDIA_PAGE_SIZE, firstPage.rawVideos.size)
        assertEquals(MEDIA_PAGE_SIZE + 20, firstPage.totalCount)
        assertTrue(firstPage.hasMore)

        // A second window comes back whole, and stops asking for more.
        query.value = query.value.copy(loadedPages = 2)
        runCurrent()

        val secondPage = feed.value.ready()
        assertEquals(MEDIA_PAGE_SIZE + 20, secondPage.filteredVideos.size)
        assertFalse(secondPage.hasMore)
    }

    @Test
    fun testObserveMediaFeedUseCase_sortsVideosAccordingToQueryOrder() = runCaseTest {
        val customFoldersFlow = MutableStateFlow<Set<Uri>>(emptySet())
        val fakeCustomFolderRepo = object : CustomFolderRepository {
            override val savedFolderUris = customFoldersFlow
            override suspend fun addFolder(treeUri: Uri) = true
            override suspend fun removeFolder(treeUri: Uri) {}
            override suspend fun getFolderDetails(): List<CustomFolderDetail> = emptyList()
            override suspend fun scanCustomFolders(): List<VideoMediaItem> = emptyList()
        }

        val v1 = VideoMediaItem(1L, "file:///a.mp4", "Charlie.mp4", 10_000L, 500L, 0, 0, 100L, "Movies")
        val v2 = VideoMediaItem(2L, "file:///b.mp4", "Alice.mp4", 50_000L, 100L, 0, 0, 300L, "Movies")
        val v3 = VideoMediaItem(3L, "file:///c.mp4", "Bob.mp4", 20_000L, 900L, 0, 0, 200L, "Movies")
        mediaRepo.videos = listOf(v1, v2, v3)

        val observeFeed = ObserveMediaFeedUseCase(mediaRepo, fakeCustomFolderRepo, historyRepo)
        val query = MutableStateFlow(MediaFeedQuery(sortOrder = VideoSortOrder.NAME_ASC))

        val feed = observeFeed(query).stateIn(
            scope = backgroundScope,
            started = SharingStarted.Eagerly,
            initialValue = MediaFeedState.Loading,
        )
        runCurrent()

        // 1. 按名称升序 (Alice, Bob, Charlie)
        val sortedByName = feed.value.ready().filteredVideos.map { it.displayName }
        assertEquals(listOf("Alice.mp4", "Bob.mp4", "Charlie.mp4"), sortedByName)

        // 2. 按文件大小降序 (Bob 900, Charlie 500, Alice 100)
        query.value = query.value.copy(sortOrder = VideoSortOrder.SIZE_DESC)
        runCurrent()
        val sortedBySize = feed.value.ready().filteredVideos.map { it.displayName }
        assertEquals(listOf("Bob.mp4", "Charlie.mp4", "Alice.mp4"), sortedBySize)

        // 3. 按时长降序 (Alice 50s, Bob 20s, Charlie 10s)
        query.value = query.value.copy(sortOrder = VideoSortOrder.DURATION_DESC)
        runCurrent()
        val sortedByDuration = feed.value.ready().filteredVideos.map { it.displayName }
        assertEquals(listOf("Alice.mp4", "Bob.mp4", "Charlie.mp4"), sortedByDuration)
    }

    @Test
    fun testHandleAppBackgroundWithAudioEnabled_permitsHeadlessAutoAdvanceWithoutSurface() = runCaseTest {
        settingsRepo.setBackgroundAudio(true)
        runCurrent()

        val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val loadUseCase = buildLoadUseCase()
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = settingsRepo,
            saveProgressUseCase = saveUseCase,
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )

        val item1 = VideoMediaItem(1L, "file:///test/a.mp4", "Ep 1", 1000L, 100L, 0, 0, 0L, "Anime")
        val item2 = VideoMediaItem(2L, "file:///test/b.mp4", "Ep 2", 2000L, 200L, 0, 0, 0L, "Anime")
        engine.attachSurface()
        loadUseCase(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        bgUseCase(isPip = false)
        runCurrent()
        assertTrue(engine.isBackgroundPlaybackAllowed)

        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.EOF)
        runCurrent()
        advanceTimeBy(600L)
        runCurrent()

        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertEquals("file:///test/b.mp4", engine.currentUri.value?.toString())
    }

    @Test
    fun testHeadlessHwdecFallback_reloadsViaUseCaseAndAttachesCompanionSubtitles() = runCaseTest {
        val subUri = TestUri("content://subs/ep1.srt")
        val trackingSubRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> =
                listOf(subUri)

            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean =
                consume("fdclose://77")
        }
        val loadUseCase = buildLoadUseCase(subRepo = trackingSubRepo)

        val emittedEvents = mutableListOf<PlaybackSessionEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            sessionStateHolder.events.collect { emittedEvents.add(it) }
        }
        try {
            engine.setBackgroundPlaybackAllowed(true)
            val uri = TestUri("file:///test/ep1.mkv")
            loadUseCase(PlaybackSource.Single(uri = uri, displayTitle = "Ep 1"))
            runCurrent()

            // Fallback is gated on the decoder mpv actually used, so the file must reach FILE_LOADED
            // (hwdec-current) before the failure: that is the real hardware decode-crash shape.
            fakeBridge.emitFileLoaded()
            runCurrent()

            fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
            runCurrent()

            assertTrue(emittedEvents.any { it is PlaybackSessionEvent.HwdecAutoFallback })
            assertEquals(HwdecMode.SOFTWARE, engine.state.value.hwdecMode)

            fakeBridge.emitFileLoaded()
            runCurrent()

            assertTrue(fakeBridge.findCommands("sub-add").any { it.contains("fdclose://77") })
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun testSleepTimer_countsDownInApplicationScopeAndCancelsOnSessionEnd() = runCaseTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
            val loadUseCase = buildLoadUseCase()
            val navUseCase = NavigatePlaylistUseCase(playlistStateHolder, sessionStateHolder, loadUseCase)
            val bgUseCase = HandleAppBackgroundUseCase(engine, settingsRepo, saveUseCase, sessionStateHolder, testScope)
            val endUseCase = EndPlaybackSessionUseCase(
                engine = engine,
                saveProgressUseCase = saveUseCase,
                thumbnailRepository = fakeThumbnailRepo,
                serviceLauncher = fakeServiceLauncher,
                sessionStateHolder = sessionStateHolder,
                playlistStateHolder = playlistStateHolder,
            )
            val observeUseCase = ObservePlaybackSessionUseCase(sessionStateHolder, engine, testScope)
            val session = DefaultPlaybackSession(
                engine = engine,
                settingsRepository = settingsRepo,
                mpvConfigRepository = MpvConfigRepository.Empty,
                subtitleRepository = subtitleRepo,
                sessionStateHolder = sessionStateHolder,
                playlistStateHolder = playlistStateHolder,
                loadMediaUseCase = loadUseCase,
                navigatePlaylistUseCase = navUseCase,
                handleAppBackgroundUseCase = bgUseCase,
                endPlaybackSessionUseCase = endUseCase,
                observePlaybackSessionUseCase = observeUseCase,
                scope = sessionScope,
            )

            engine.attachSurface()
            session.load(PlaybackSource.Single(TestUri("file:///test/sleep.mp4"), displayTitle = "Sleep"))
            runCurrent()
            fakeBridge.emitFileLoaded()
            session.play()
            runCurrent()

            session.setSleepTimer(1)
            assertEquals(60L, session.sleepTimerSecondsRemaining.value)

            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(0L, session.sleepTimerSecondsRemaining.value)
            assertTrue(fakeBridge.properties["pause"] == true)

            session.setSleepTimer(5)
            assertEquals(300L, session.sleepTimerSecondsRemaining.value)
            session.endSession(SessionEndReason.USER_EXIT)
            runCurrent()
            assertEquals(0L, session.sleepTimerSecondsRemaining.value)
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun testSettingsUpdateDuringActiveHwdecFallback_preservesSoftwareOverrideUntilDefaultHwdecChanges() = runCaseTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            engine.warmUp()
            val saveUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
            val loadUseCase = buildLoadUseCase()
            val navUseCase = NavigatePlaylistUseCase(playlistStateHolder, sessionStateHolder, loadUseCase)
            val bgUseCase = HandleAppBackgroundUseCase(engine, settingsRepo, saveUseCase, sessionStateHolder, testScope)
            val endUseCase = EndPlaybackSessionUseCase(
                engine = engine,
                saveProgressUseCase = saveUseCase,
                thumbnailRepository = fakeThumbnailRepo,
                serviceLauncher = fakeServiceLauncher,
                sessionStateHolder = sessionStateHolder,
                playlistStateHolder = playlistStateHolder,
            )
            val observeUseCase = ObservePlaybackSessionUseCase(sessionStateHolder, engine, testScope)
            val session = DefaultPlaybackSession(
                engine = engine,
                settingsRepository = settingsRepo,
                mpvConfigRepository = MpvConfigRepository.Empty,
                subtitleRepository = subtitleRepo,
                sessionStateHolder = sessionStateHolder,
                playlistStateHolder = playlistStateHolder,
                loadMediaUseCase = loadUseCase,
                navigatePlaylistUseCase = navUseCase,
                handleAppBackgroundUseCase = bgUseCase,
                endPlaybackSessionUseCase = endUseCase,
                observePlaybackSessionUseCase = observeUseCase,
                scope = sessionScope,
            )
            runCurrent()

            engine.setBackgroundPlaybackAllowed(true)
            session.load(PlaybackSource.Single(TestUri("file:///test/hw_fallback_settings.mkv"), displayTitle = "HW Test"))
            runCurrent()
            fakeBridge.emitFileLoaded(hwdec = "mediacodec")
            runCurrent()

            fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
            runCurrent()
            assertEquals("no", fakeBridge.properties["hwdec"])

            // Unrelated setting change must NOT clobber active auto-fallback software decode override
            settingsRepo.setSeekStepSeconds(20)
            runCurrent()
            assertEquals("no", fakeBridge.properties["hwdec"])

            // Explicit default decoder preference change takes effect cleanly
            settingsRepo.setDefaultHwdec(HwdecMode.HARDWARE_COPY)
            runCurrent()
            assertEquals("mediacodec-copy", fakeBridge.properties["hwdec"])

            session.endSession(SessionEndReason.USER_EXIT)
            runCurrent()
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun testWarmUpUseCase_preloadsLibrariesWithoutInitializingEngine() = runCaseTest {
        val fakeEngine = object : dev.gyro.engine.api.PlayerEngine by engine {
            var preloadCalls = 0
            var warmUpCalls = 0
            override fun preloadLibraries() {
                preloadCalls++
            }
            override fun warmUp() {
                warmUpCalls++
            }
        }
        val warmUpUseCase = WarmUpPlayerEngineUseCase(fakeEngine, testScope)
        warmUpUseCase()
        runCurrent()

        assertEquals(1, fakeEngine.preloadCalls)
        assertEquals(0, fakeEngine.warmUpCalls)
    }

    @Test
    fun testLoadMediaUseCase_forwardsExternalHeadersPositionAndSubtitles() = runCaseTest {
        val useCase = LoadMediaUseCase(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            subtitleRepository = subtitleRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            scope = testScope,
        )
        engine.setBackgroundPlaybackAllowed(true)

        val videoUri = TestUri("https://cdn.example.com/movie.mkv")
        val sub1 = TestUri("https://cdn.example.com/en.srt")
        val sub2 = TestUri("https://cdn.example.com/zh.ass")
        useCase(
            PlaybackSource.Single(
                uri = videoUri,
                displayTitle = "External Movie",
                startPositionOverrideMs = 42_000L,
                httpHeaders = mapOf(
                    "User-Agent" to "EmbyClient/1.0",
                    "Referer" to "https://emby.example.com",
                    "Authorization" to "Bearer secret",
                ),
                externalSubtitles = listOf(
                    dev.gyro.core.domain.model.ExternalSubtitle(sub2, title = "Chinese", select = true),
                    dev.gyro.core.domain.model.ExternalSubtitle(sub1, title = "English", select = false),
                ),
            )
        )
        runCurrent()

        assertEquals("EmbyClient/1.0", fakeBridge.properties["user-agent"])
        assertEquals("https://emby.example.com", fakeBridge.properties["referrer"])
        assertEquals("%28%Authorization: Bearer secret", fakeBridge.properties["http-header-fields"])
        val loadfile = fakeBridge.commands.last { it.firstOrNull() == "loadfile" }
        assertTrue(loadfile.last().contains("start=+42.000"))

        fakeBridge.emitFileLoaded()
        runCurrent()

        val subAdds = fakeBridge.commands.filter { it.firstOrNull() == "sub-add" }
        assertEquals(2, subAdds.size)
        // Non-selected subtitle mounted first with "auto", selected subtitle last with "select".
        assertEquals(listOf("sub-add", sub1.toString(), "auto", "English"), subAdds[0])
        assertEquals(listOf("sub-add", sub2.toString(), "select", "Chinese"), subAdds[1])
    }

    @Test
    fun testLoadMediaUseCase_skipIfAlreadyActiveSkipsReloadAfterError() = runCaseTest {
        val useCase = LoadMediaUseCase(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            subtitleRepository = subtitleRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            scope = testScope,
        )
        engine.setBackgroundPlaybackAllowed(true)

        val videoUri = TestUri("https://cdn.example.com/broken.mkv")
        useCase(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = false))
        runCurrent()
        val initialLoadCount = fakeBridge.commands.count { it.firstOrNull() == "loadfile" }
        assertEquals(1, initialLoadCount)

        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()
        // First failure under hardware decoding auto-falls back to software decoding.
        assertEquals(2, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })

        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)

        // PlayerScreen initialization passes skipIfAlreadyActive = true; it must not re-fire
        // loadfile for an already-failed active URI.
        val skippedJob = useCase(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = true))
        runCurrent()
        assertNull(skippedJob)
        assertEquals(2, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })

        // Explicit retry / new external intent passes skipIfAlreadyActive = false and does reload.
        val retryJob = useCase(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = false))
        runCurrent()
        assertNotNull(retryJob)
        assertEquals(3, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
    }

    @Test
    fun testEndPlaybackSessionUseCase_restoresDefaultHwdecAfterExplicitUserOverride() = runCaseTest {
        val loadUseCase = LoadMediaUseCase(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            subtitleRepository = subtitleRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            scope = testScope,
        )
        val endUseCase = EndPlaybackSessionUseCase(
            engine = engine,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            thumbnailRepository = dev.gyro.core.data.repository.DefaultThumbnailRepository(testContext, testScope, testDispatcher),
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
        )
        engine.setBackgroundPlaybackAllowed(true)

        loadUseCase(PlaybackSource.Single(TestUri("file:///first.mp4")))
        runCurrent()

        sessionStateHolder.onExplicitHwdecSelected(HwdecMode.SOFTWARE)
        engine.setHwdec(HwdecMode.SOFTWARE)
        assertEquals("no", fakeBridge.properties["hwdec"])

        endUseCase(SessionEndReason.USER_EXIT)
        runCurrent()

        // Exiting the session must restore the engine's hwdec back to the configured default.
        assertEquals("mediacodec,mediacodec-copy", fakeBridge.properties["hwdec"])
    }

    @Test
    fun testHandleAppBackgroundUseCase_onAppForegroundCancelsPendingPause() = runCaseTest {
        val gate = kotlinx.coroutines.CompletableDeferred<dev.gyro.core.model.UserSettings>()
        val delayedSettings = object : dev.gyro.core.data.repository.SettingsRepository by settingsRepo {
            override val settings: Flow<dev.gyro.core.model.UserSettings> = kotlinx.coroutines.flow.flow {
                emit(gate.await())
            }
        }
        val bgUseCase = HandleAppBackgroundUseCase(
            engine = engine,
            settingsRepository = delayedSettings,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            sessionStateHolder = sessionStateHolder,
            scope = testScope,
        )
        sessionStateHolder.setSessionActive(true)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        bgUseCase(isPip = false)
        runCurrent()
        // User returns to foreground before DataStore emits.
        bgUseCase.onAppForeground()
        gate.complete(dev.gyro.core.model.UserSettings(backgroundAudio = false))
        runCurrent()

        assertEquals(false, fakeBridge.properties["pause"])
    }

    @Test
    fun testLoadMediaUseCase_preservesHistoryHeadersAcrossHwdecFallbackReload() = runCaseTest {
        val videoUri = TestUri("https://cdn.example.com/auth.mkv")
        historyRepo.saveProgress(
            uri = videoUri,
            positionMs = 15_000L,
            durationMs = 100_000L,
            httpHeaders = mapOf("Authorization" to "Bearer from-history"),
        )
        val useCase = LoadMediaUseCase(
            engine = engine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            subtitleRepository = subtitleRepo,
            serviceLauncher = fakeServiceLauncher,
            sessionStateHolder = sessionStateHolder,
            playlistStateHolder = playlistStateHolder,
            saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo),
            scope = testScope,
        )
        engine.setBackgroundPlaybackAllowed(true)

        useCase(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        assertEquals("%34%Authorization: Bearer from-history", fakeBridge.properties["http-header-fields"])

        // Trigger hwdec auto-fallback reload (onReloadUri passes startPositionOverrideMs != null).
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()

        assertEquals(2, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
        assertEquals("%34%Authorization: Bearer from-history", fakeBridge.properties["http-header-fields"])
    }
}

/** The feed never reports data it has not scanned, so any value here is a real snapshot. */
private fun MediaFeedState.ready(): MediaFeedState.Ready = this as MediaFeedState.Ready
