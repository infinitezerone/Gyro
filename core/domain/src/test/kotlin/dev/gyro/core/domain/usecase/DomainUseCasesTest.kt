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
import dev.gyro.core.domain.session.SessionExternalSubtitleHolder
import dev.gyro.core.model.CustomFolderDetail
import dev.gyro.core.model.FolderId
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
import dev.gyro.engine.model.TrackType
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

        override fun observeFolderIds(): Flow<List<FolderId>> = cached.map { rows ->
            rows.orEmpty().map { it.typedFolderId }.distinctBy { it.value }.sortedBy { it.value }
        }

        // Mirrors the GROUP BY in MediaItemDao.
        override fun observeFolderSummaries(): Flow<List<MediaFolderSummary>> = cached.map { rows ->
            rows.orEmpty()
                .groupBy { it.typedFolderId }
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
            folder: FolderId?,
            search: String,
            sort: MediaSort,
            limit: Int,
            offset: Int,
            excludedFolders: Set<FolderId>,
        ): Flow<List<VideoMediaItem>> = cached.map { rows ->
            val matching = rows.orEmpty()
                .filter { video ->
                    // 生产 SQL 按 COALESCE(folderKey,'legacy:'||folderName) 过滤，这里必须一致。
                    (folder == null || video.typedFolderId == folder) &&
                        (folder != null || video.typedFolderId !in excludedFolders) &&
                        (search.isEmpty() || video.displayName.contains(search, ignoreCase = true))
                }
                .sortedWith(comparatorFor(sort))
            val window = if (offset > 0) matching.drop(offset) else matching
            if (limit >= 0) window.take(limit) else window
        }

        override suspend fun getFiltered(
            folder: FolderId?,
            search: String,
            sort: MediaSort,
            limit: Int,
            excludedFolders: Set<FolderId>,
        ): List<VideoMediaItem> = observeFiltered(
            folder = folder,
            search = search,
            sort = sort,
            limit = limit,
            offset = 0,
            excludedFolders = excludedFolders,
        ).first()

        override fun observeFilteredCount(
            folder: FolderId?,
            search: String,
            excludedFolders: Set<FolderId>,
        ): Flow<Int> = cached.map { rows ->
            rows.orEmpty().count { video ->
                (folder == null || video.typedFolderId == folder) &&
                    (folder != null || video.typedFolderId !in excludedFolders) &&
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

        // 重启会话或以未知尺寸入口（Single / 0x0 item）重新打开时，DefaultPlaybackSession 应从历史回填宽高（HDR 色彩空间需等解码探测后协商，不做预热）
        engine.stop()
        runCurrent()
        val session = buildSession()
        session.load(PlaybackSource.Single(uri = uri))
        runCurrent()

        assertEquals(1920, engine.state.value.videoDimensions.width)
        assertEquals(1080, engine.state.value.videoDimensions.height)
        assertTrue(engine.state.value.geometryReady)
    }

    private fun buildSession(
        subRepo: SubtitleRepository = subtitleRepo,
        settingsRepository: SettingsRepository = settingsRepo,
        scope: CoroutineScope = testScope,
        playerEngine: GyroPlayerEngine = engine,
        externalSubtitleStore: dev.gyro.core.data.repository.ExternalSubtitleStore = dev.gyro.core.data.repository.NoOpExternalSubtitleStore,
        externalSubtitleHolder: SessionExternalSubtitleHolder = SessionExternalSubtitleHolder(),
    ) = DefaultPlaybackSession(
        engine = playerEngine,
        mediaRepository = mediaRepo,
        historyRepository = historyRepo,
        settingsRepository = settingsRepository,
        mpvConfigRepository = MpvConfigRepository.Empty,
        subtitleRepository = subRepo,
        thumbnailRepository = fakeThumbnailRepo,
        serviceLauncher = fakeServiceLauncher,
        saveProgressUseCase = SavePlaybackProgressUseCase(playerEngine, historyRepo, externalSubtitleHolder),
        sessionStateHolder = sessionStateHolder,
        playlistStateHolder = playlistStateHolder,
        scope = scope,
        externalSubtitleStore = externalSubtitleStore,
        externalSubtitleHolder = externalSubtitleHolder,
    )

    @Test
    fun testEndPlaybackSessionUseCase_distinguishesEndReason() = runCaseTest {
        val session = buildSession()

        sessionStateHolder.setSessionActive(true)
        val uri = TestUri("file:///test/end.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "End Test")
        runCurrent()

        fakeBridge.emitPropertyDouble("time-pos", 25.0)
        fakeBridge.emitPropertyDouble("duration", 100.0)
        runCurrent()

        session.endSession(SessionEndReason.USER_EXIT)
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
        session.endSession(SessionEndReason.SERVICE_STOPPED)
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

        val session = buildSession()

        val item1 = VideoMediaItem(1L, "content://videos/1", "", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "content://videos/2", "", 2000L, 200L, 0, 0, 0L, "F")
        playlistStateHolder.setPlaylist(listOf(item1, item2), 0)

        assertTrue(session.navigate(PlaylistStep.Next))
        runCurrent()
        assertNull(engine.currentUri.value)

        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        assertTrue(lookupCancelled)
        assertNull(engine.currentUri.value)
        assertEquals(1, thumbnailReleaseCalls)
    }

    @Test
    fun testNavigatePlaylistUseCase_stepsAndBounds() = runCaseTest {
        val session = buildSession()

        val item1 = VideoMediaItem(1L, "file:///1.mp4", "One", 1000L, 100L, 0, 0, 0L, "F")
        val item2 = VideoMediaItem(2L, "file:///2.mp4", "Two", 2000L, 200L, 0, 0, 0L, "F")

        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()
        assertEquals(0, playlistStateHolder.currentIndex.value)
        assertFalse(session.navigate(PlaylistStep.Previous))

        assertTrue(session.navigate(PlaylistStep.Next))
        runCurrent()
        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertFalse(session.navigate(PlaylistStep.Next))

        assertTrue(session.navigate(PlaylistStep.Previous))
        runCurrent()
        assertEquals(0, playlistStateHolder.currentIndex.value)

        assertTrue(session.navigate(PlaylistStep.AtIndex(1)))
        runCurrent()
        assertEquals(1, playlistStateHolder.currentIndex.value)
        assertFalse(session.navigate(PlaylistStep.AtIndex(99)))
    }

    @Test
    fun testLoadMediaUseCase_resumesFromHistory() = runCaseTest {
        val uri = TestUri("file:///test/resume.mp4")
        historyRepo.saveProgress(uri, positionMs = 15000L, durationMs = 60000L)
        runCurrent()

        val session = buildSession()

        session.load(PlaybackSource.UriItem(uri = uri, displayTitle = "Resume Video"))
        runCurrent()

        assertEquals(1, serviceStartCalls)
        assertEquals(uri, engine.currentUri.value)
        assertEquals(15000L, engine.timePosMs.value)
    }

    @Test
    fun testHandleAppBackgroundUseCase_checkpointsAndRespectsBackgroundAudioSetting() = runCaseTest {
        val session = buildSession()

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
        session.handleAppBackground(isPip = false)
        runCurrent()

        assertEquals(33_000L, historyRepo.getProgress(uri)?.positionMs)
        assertTrue(fakeBridge.properties["pause"] == true)
    }

    @Test
    fun testHandleAppBackgroundUseCase_pausesBufferingAndSavesPausedPosition() = runCaseTest {
        val session = buildSession()

        sessionStateHolder.setSessionActive(true)
        engine.setBackgroundPlaybackAllowed(true)
        val uri = TestUri("file:///test/buffering_bg.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "Buffering BG")
        runCurrent()

        // Even while BUFFERING (isPlaying == false), backgrounding must disarm headless and pause
        session.handleAppBackground(isPip = false)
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

        session.handleAppBackground(isPip = false)
        runCurrent()

        assertEquals(42_000L, historyRepo.getProgress(uri)?.positionMs)
        assertEquals("Buffering BG", fakeHistoryDao.getByUri(uri.toString())?.title)
    }

    @Test
    fun testHandleAppBackgroundUseCase_onPipDismissedPausesAndSavesWithoutEndingSession() = runCaseTest {
        settingsRepo.setBackgroundAudio(true)
        runCurrent()

        val session = buildSession()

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

        session.handlePipDismissed()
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
        val session = buildSession()

        engine.attachSurface()
        val uri = TestUri("file:///test/pip_inactive.mp4")
        engine.load(uri, startPositionMs = 0L, displayTitle = "Inactive")
        runCurrent()

        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        session.handlePipDismissed()
        runCurrent()

        assertEquals(false, fakeBridge.properties["pause"])
        assertNull(historyRepo.getProgress(uri))
    }

    @Test
    fun testSessionMonitor_restartsServiceWhenPlaybackResumesFromPause() = runCaseTest {
        engine.attachSurface()
        val session = buildSession()
        val uri = TestUri("file:///test/resume_service.mp4")

        session.load(PlaybackSource.UriItem(uri = uri, displayTitle = "Resume Service"))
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
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.none { it is PlaybackSessionEvent.EngineUnrecoverable })
        assertTrue(holder.failureReason.value is PlaybackFailureReason.DemuxError)

        // Core failed liveness probe before any file loaded: abort process without poisoning
        // device hardware-decode capability.
        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(
                NoProgressCause.CORE_UNRESPONSIVE,
                10_000L,
                "mediacodec",
                wedgedUnderHardware = false,
            ),
            snapshot = snapshot(
                PlaybackError.NoProgress(
                    NoProgressCause.CORE_UNRESPONSIVE,
                    10_000L,
                    "mediacodec",
                    wedgedUnderHardware = false,
                )
            ),
            currentTimePosMs = 0L,
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.contains(PlaybackSessionEvent.EngineUnrecoverable(markHardwareWedged = false)))
        assertTrue(holder.failureReason.value is PlaybackFailureReason.PlayerUnresponsive)

        // Core failed liveness probe while hardware decoding an opened file: mark hardware wedged.
        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(
                NoProgressCause.CORE_UNRESPONSIVE,
                10_000L,
                "mediacodec",
                wedgedUnderHardware = true,
            ),
            snapshot = snapshot(
                PlaybackError.NoProgress(
                    NoProgressCause.CORE_UNRESPONSIVE,
                    10_000L,
                    "mediacodec",
                    wedgedUnderHardware = true,
                )
            ),
            currentTimePosMs = 0L,
            reloadUri = { _, _, _, _, _ -> },
            reloadRawTarget = { },
        )
        runCurrent()
        assertTrue(events.contains(PlaybackSessionEvent.EngineUnrecoverable(markHardwareWedged = true)))

        collector.cancel()
    }

    @Test
    fun testNoPictureUnderHardwareReportsCodecCrashWithoutAutoFallback() = runCaseTest {
        val holder = PlaybackSessionStateHolder()
        holder.setSessionActive(true)

        val events = mutableListOf<PlaybackSessionEvent>()
        val collector = backgroundScope.launch { holder.events.collect { events.add(it) } }
        runCurrent()

        val uri = TestUri("content://media/external/video/media/hw_fail")
        var reloads = 0

        val blindSnapshot = PlaybackSnapshot(
            playbackState = PlaybackState.ERROR,
            currentUri = uri,
            hwdecCurrent = "mediacodec",
            error = PlaybackError.NoProgress(NoProgressCause.NO_PICTURE, 6_000L, "mediacodec"),
        )

        holder.onEngineFact(
            fact = PlaybackFact.NoProgress(NoProgressCause.NO_PICTURE, 6_000L, "mediacodec"),
            snapshot = blindSnapshot,
            currentTimePosMs = 0L,
            reloadUri = { _, _, _, _, _ -> reloads++ },
            reloadRawTarget = { },
        )
        runCurrent()

        assertEquals(0, reloads)
        assertTrue(events.any { it is PlaybackSessionEvent.ErrorOccurred && it.reason is PlaybackFailureReason.CodecCrash })
        assertTrue(holder.failureReason.value is PlaybackFailureReason.CodecCrash)

        collector.cancel()
    }

    @Test
    fun testReloadWithoutExplicitHeadersReusesTheSessionHeaders() = runCaseTest {
        val session = buildSession()
        val uri = TestUri("https://cdn.example.com/protected.mp4")

        session.load(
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
        session.load(PlaybackSource.UriItem(uri = uri))
        runCurrent()
        assertTrue((fakeBridge.properties["http-header-fields"] as? String).orEmpty().contains("Bearer token"))
    }

    @Test
    fun testFailureBeforeAnyDecodeDoesNotTriggerHwdecFallback() = runCaseTest {
        val holder = PlaybackSessionStateHolder()
        holder.setSessionActive(true)

        val uri = TestUri("file:///test/never_decoded.mkv")
        var reloads = 0

        holder.onEngineFact(
            fact = PlaybackFact.EndFileError(""),
            snapshot = PlaybackSnapshot(
                playbackState = PlaybackState.ERROR,
                currentUri = uri,
                // No decoder ran for this file: hardware was only requested.
                hwdecCurrent = "",
                hwdecRequested = "mediacodec",
                error = PlaybackError.PlaybackFailed("failed to decode", RuntimeException("boom")),
            ),
            currentTimePosMs = 0L,
            reloadUri = { _, _, _, _, _ -> reloads++ },
            reloadRawTarget = { },
        )
        runCurrent()

        assertEquals(0, reloads)
        assertTrue(holder.failureReason.value is PlaybackFailureReason.DemuxError)
    }

    @Test
    fun testWebDavEndFileErrorRetriesWithoutDowngradingHwdec() = runCaseTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            engine.warmUp()
            val session = buildSession(scope = sessionScope)
            runCurrent()

            engine.setBackgroundPlaybackAllowed(true)
            session.load(
                PlaybackSource.Single(
                    uri = TestUri("https://webdav.example.com/movie.mkv"),
                    displayTitle = "WebDAV Movie",
                )
            )
            runCurrent()
            val initialHwdec = fakeBridge.properties["hwdec"]

            // Pre-open WebDAV EndFile(ERROR) (e.g. 401/403/404/connect timeout) must fail at once
            // without blind retries or downgrading hwdec.
            fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR, error = MpvNativeBridge.MpvError.LOADING_FAILED)
            runCurrent()
            advanceTimeBy(2_000L)
            runCurrent()
            assertEquals(1, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
            assertEquals(PlaybackState.ERROR, engine.playbackState.value)
            assertEquals(initialHwdec, fakeBridge.properties["hwdec"])

            // Mid-stream WebDAV drop (after FILE_LOADED) retries with original hwdec.
            session.load(
                PlaybackSource.Single(
                    uri = TestUri("https://webdav.example.com/movie.mkv"),
                    displayTitle = "WebDAV Movie",
                    skipIfAlreadyActive = false,
                )
            )
            runCurrent()
            fakeBridge.emitFileLoaded(hwdec = "mediacodec")
            runCurrent()
            fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR, error = MpvNativeBridge.MpvError.LOADING_FAILED)
            runCurrent()
            advanceTimeBy(2_000L)
            runCurrent()

            assertEquals(3, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
            assertEquals(initialHwdec, fakeBridge.properties["hwdec"])
            assertTrue(fakeBridge.properties["hwdec"] != "no")

            session.endSession(SessionEndReason.USER_EXIT)
            runCurrent()
        } finally {
            sessionScope.cancel()
        }
    }

    @Test
    fun testObservePlaybackSessionUseCase_seedsSynchronously() = runCaseTest {
        val session = buildSession()
        val uri = TestUri("file:///test/active.mp4")
        sessionStateHolder.setSessionActive(true)
        engine.load(uri, displayTitle = "Active")
        runCurrent()

        val stateFlow = session.sessionInfo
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
        assertEquals(listOf(FolderId("legacy:Anime"), FolderId("legacy:Movies")), initial.folders)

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
            listOf(FolderId("ms:Movies/Show1/S1"), FolderId("ms:Movies/Show2/S1")),
            initial.folderSummaries.map { it.folderId }.sortedBy { it.value },
        )

        // 按名字隐藏会把另一个 S1 一起隐藏——这正是要防的。
        queryFlow.value = queryFlow.value.copy(hiddenFolders = setOf(FolderId("ms:Movies/Show1/S1")))
        runCurrent()

        val hidden = feedState.value.ready()
        assertEquals(listOf("b.mp4"), hidden.filteredVideos.map { it.displayName })
        assertEquals(listOf(FolderId("ms:Movies/Show2/S1")), hidden.folderSummaries.map { it.folderId })
        assertEquals(1, hidden.totalCount)
        assertEquals(listOf(FolderId("ms:Movies/Show2/S1")), hidden.folders)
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

        val session = buildSession(subRepo = trackingSubRepo)

        val uri = TestUri("file:///test/movie.mkv")
        session.load(PlaybackSource.Single(uri = uri, displayTitle = "Movie"))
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
        session.load(PlaybackSource.Single(uri = uri2, displayTitle = "Movie 2"))
        runCurrent()
        fakeBridge.emitFileLoaded()
        runCurrent()
        assertEquals(2, openCalls)

        // Supersede uri2 with uri3 before openGate completes -> stale descriptor must be rejected
        openGate = null
        session.load(PlaybackSource.Single(uri = uri3, displayTitle = "Movie 3"))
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

        val session = buildSession(subRepo = trackingSubRepo)

        settingsRepo.setDefaultHwdec(HwdecMode.SOFTWARE)
        runCurrent()

        engine.attachSurface()
        val uri = TestUri("file:///test/broken.mkv")
        session.load(PlaybackSource.Single(uri = uri, displayTitle = "Broken"))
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

        val session = buildSession()

        val item1 = VideoMediaItem(1L, "file:///test/a.mp4", "Ep 1", 1000L, 100L, 0, 0, 0L, "Anime")
        val item2 = VideoMediaItem(2L, "file:///test/b.mp4", "Ep 2", 2000L, 200L, 0, 0, 0L, "Anime")
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(listOf(item1, item2), item1))
        runCurrent()

        session.handleAppBackground(isPip = false)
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
    fun testExplicitSoftwareRetryAfterNoPictureReloadsAndAttachesCompanionSubtitles() = runCaseTest {
        val subUri = TestUri("content://subs/ep1.srt")
        val trackingSubRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(videoUri: Uri, videoDisplayName: String?): List<Uri> =
                listOf(subUri)

            override suspend fun openSubtitle(subtitleUri: Uri, consume: suspend (String) -> Boolean): Boolean =
                consume("fdclose://77")
        }
        val testEngine = GyroPlayerEngine(
            context = testContext,
            bridge = fakeBridge,
            resolver = FakeMediaResourceResolver(),
            ioDispatcher = testDispatcher,
            defaultDispatcher = testDispatcher,
        )
        val session = buildSession(subRepo = trackingSubRepo, playerEngine = testEngine)

        try {
            testEngine.attachSurface(Any())
            val uri = TestUri("file:///test/ep1.mkv")
            session.load(PlaybackSource.Single(uri = uri, displayTitle = "Ep 1"))
            runCurrent()

            fakeBridge.emitPropertyFlag("pause", false)
            fakeBridge.emitFileLoaded()
            runCurrent()

            advanceTimeBy(7_000L)
            runCurrent()

            // NO_PICTURE never auto-downgrades: surfaces CodecCrash and waits for explicit user action.
            assertTrue(sessionStateHolder.failureReason.value is PlaybackFailureReason.CodecCrash)
            assertEquals(1, fakeBridge.findCommands("loadfile").size)

            session.setHwdec(HwdecMode.SOFTWARE)
            session.load(PlaybackSource.Single(uri = uri, displayTitle = "Ep 1", skipIfAlreadyActive = false))
            runCurrent()
            assertEquals("no", fakeBridge.properties["hwdec"])

            fakeBridge.emitFileLoaded(hwdec = "no")
            runCurrent()

            assertTrue(fakeBridge.findCommands("sub-add").any { it.contains("fdclose://77") })
        } finally {
            testEngine.release()
        }
    }

    @Test
    fun testSleepTimer_countsDownInApplicationScopeAndCancelsOnSessionEnd() = runCaseTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            val session = buildSession(scope = sessionScope)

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
    fun testSettingsUpdateDuringExplicitSoftwareOverride_preservesOverrideUntilDefaultHwdecChanges() = runCaseTest {
        val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            engine.warmUp()
            val session = buildSession(scope = sessionScope)
            runCurrent()

            engine.setBackgroundPlaybackAllowed(true)
            session.load(PlaybackSource.Single(TestUri("file:///test/hw_fallback_settings.mkv"), displayTitle = "HW Test"))
            runCurrent()

            session.setHwdec(HwdecMode.SOFTWARE)
            runCurrent()
            assertEquals("no", fakeBridge.properties["hwdec"])

            // Unrelated setting change must NOT clobber explicit software decode override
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
        val session = DefaultPlaybackSession(
            engine = fakeEngine,
            mediaRepository = mediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = MpvConfigRepository.Empty,
            subtitleRepository = subtitleRepo,
            thumbnailRepository = fakeThumbnailRepo,
            serviceLauncher = fakeServiceLauncher,
            saveProgressUseCase = SavePlaybackProgressUseCase(fakeEngine, historyRepo),
            scope = testScope,
        )
        session.warmUp()
        runCurrent()

        assertEquals(1, fakeEngine.preloadCalls)
        assertEquals(0, fakeEngine.warmUpCalls)
    }

    @Test
    fun testLoadMediaUseCase_forwardsExternalHeadersPositionAndSubtitles() = runCaseTest {
        val session = buildSession()
        engine.setBackgroundPlaybackAllowed(true)

        val videoUri = TestUri("https://cdn.example.com/movie.mkv")
        val sub1 = TestUri("https://cdn.example.com/en.srt")
        val sub2 = TestUri("https://cdn.example.com/zh.ass")
        session.load(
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
        val session = buildSession()
        engine.setBackgroundPlaybackAllowed(true)

        val videoUri = TestUri("https://cdn.example.com/broken.mkv")
        session.load(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = false))
        runCurrent()
        val initialLoadCount = fakeBridge.commands.count { it.firstOrNull() == "loadfile" }
        assertEquals(1, initialLoadCount)

        // Pre-open EndFile(ERROR) enters ERROR immediately without blind auto-retry.
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)
        assertEquals(1, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })

        // PlayerScreen initialization passes skipIfAlreadyActive = true; it must not re-fire
        // loadfile for an already-failed active URI.
        val skippedJob = session.load(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = true))
        runCurrent()
        assertNull(skippedJob)
        assertEquals(1, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })

        // Explicit retry / new external intent passes skipIfAlreadyActive = false and does reload.
        val retryJob = session.load(PlaybackSource.Single(uri = videoUri, skipIfAlreadyActive = false))
        runCurrent()
        assertNotNull(retryJob)
        assertEquals(2, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
    }

    @Test
    fun testEndPlaybackSessionUseCase_restoresDefaultHwdecAfterExplicitUserOverride() = runCaseTest {
        val session = buildSession()
        engine.setBackgroundPlaybackAllowed(true)

        session.load(PlaybackSource.Single(TestUri("file:///first.mp4")))
        runCurrent()

        session.setHwdec(HwdecMode.SOFTWARE)
        assertEquals("no", fakeBridge.properties["hwdec"])

        session.endSession(SessionEndReason.USER_EXIT)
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
        val session = buildSession(settingsRepository = delayedSettings)
        sessionStateHolder.setSessionActive(true)
        fakeBridge.emitPropertyFlag("pause", false)
        runCurrent()

        session.handleAppBackground(isPip = false)
        runCurrent()
        // User returns to foreground before DataStore emits.
        session.handleAppForeground()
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
        val session = buildSession()
        engine.setBackgroundPlaybackAllowed(true)

        session.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        assertEquals("%34%Authorization: Bearer from-history", fakeBridge.properties["http-header-fields"])

        // Trigger mid-stream network retry reload (onReloadUri passes startPositionOverrideMs != null)
        // without downgrading hwdec.
        val initialHwdec = fakeBridge.properties["hwdec"]
        fakeBridge.emitFileLoaded()
        runCurrent()
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        runCurrent()
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(2, fakeBridge.commands.count { it.firstOrNull() == "loadfile" })
        assertEquals(initialHwdec, fakeBridge.properties["hwdec"])
        assertEquals("%34%Authorization: Bearer from-history", fakeBridge.properties["http-header-fields"])
    }

    @Test
    fun testSaveAndRestorePerFileAudioAndSubtitleTrackSelection() = runCaseTest {
        val videoUri = TestUri("file:///movies/dual_track.mkv")
        fun seedContainerDefaultTracks() {
            fakeBridge.properties["track-list/count"] = 4L
            fakeBridge.properties["track-list/0/id"] = 1L
            fakeBridge.properties["track-list/0/type"] = "audio"
            fakeBridge.properties["track-list/0/lang"] = "eng"
            fakeBridge.properties["track-list/0/selected"] = true
            fakeBridge.properties["track-list/1/id"] = 2L
            fakeBridge.properties["track-list/1/type"] = "audio"
            fakeBridge.properties["track-list/1/lang"] = "jpn"
            fakeBridge.properties["track-list/1/selected"] = false
            fakeBridge.properties["track-list/2/id"] = 1L
            fakeBridge.properties["track-list/2/type"] = "sub"
            fakeBridge.properties["track-list/2/lang"] = "eng"
            fakeBridge.properties["track-list/2/selected"] = true
            fakeBridge.properties["track-list/3/id"] = 2L
            fakeBridge.properties["track-list/3/type"] = "sub"
            fakeBridge.properties["track-list/3/lang"] = "chi"
            fakeBridge.properties["track-list/3/selected"] = false
        }

        val session = buildSession()
        engine.attachSurface()
        session.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()

        seedContainerDefaultTracks()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitTracksChanged()
        fakeBridge.emitFileLoaded()
        runCurrent()

        // User switches audio to track 2 and disables subtitles (track 0), then ends session (which persists progress).
        session.selectTrack(TrackType.AUDIO, 2)
        session.selectTrack(TrackType.SUBTITLE, 0)
        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        val savedState = historyRepo.getProgress(videoUri)?.perFileState
        assertEquals(2, savedState?.audioTrackId)
        assertEquals(0, savedState?.subtitleTrackId)

        // Fresh session reopens the same file with container default tracks (audio=1, sub=1):
        // persisted per-file selection (audio=2, sub=0) must be restored automatically.
        val freshSession = buildSession()
        freshSession.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()

        seedContainerDefaultTracks()
        fakeBridge.emitTracksChanged()
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals("2", fakeBridge.properties["aid"])
        assertEquals("no", fakeBridge.properties["sid"])
    }

    @Test
    fun testSaveAndRestorePerFileSecondarySubtitleTrackSelection() = runCaseTest {
        val videoUri = TestUri("file:///movies/bilingual_sub.mkv")
        fun seedContainerTracks() {
            fakeBridge.properties["track-list/count"] = 3L
            fakeBridge.properties["track-list/0/id"] = 1L
            fakeBridge.properties["track-list/0/type"] = "audio"
            fakeBridge.properties["track-list/0/lang"] = "eng"
            fakeBridge.properties["track-list/0/selected"] = true
            fakeBridge.properties["track-list/1/id"] = 1L
            fakeBridge.properties["track-list/1/type"] = "sub"
            fakeBridge.properties["track-list/1/lang"] = "eng"
            fakeBridge.properties["track-list/1/codec"] = "subrip"
            fakeBridge.properties["track-list/1/selected"] = true
            fakeBridge.properties["track-list/2/id"] = 2L
            fakeBridge.properties["track-list/2/type"] = "sub"
            fakeBridge.properties["track-list/2/lang"] = "chi"
            fakeBridge.properties["track-list/2/codec"] = "subrip"
            fakeBridge.properties["track-list/2/selected"] = false
        }

        val session = buildSession()
        engine.attachSurface()
        session.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()

        seedContainerTracks()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitTracksChanged()
        fakeBridge.emitFileLoaded()
        runCurrent()

        session.selectTrack(TrackType.SECONDARY_SUBTITLE, 2)
        assertEquals(2, engine.state.value.secondarySubId)
        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        val savedState = historyRepo.getProgress(videoUri)?.perFileState
        assertEquals(1, savedState?.subtitleTrackId)
        assertEquals(2, savedState?.secondarySubtitleTrackId)

        // Reopen: secondary subtitle track 2 must be restored automatically.
        val secondSession = buildSession()
        secondSession.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        seedContainerTracks()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitTracksChanged()
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals("2", fakeBridge.properties["secondary-sid"])
        assertEquals(2, engine.state.value.secondarySubId)

        // Disable secondary subtitle and exit: persisted secondarySubtitleTrackId must clear to null.
        secondSession.selectTrack(TrackType.SECONDARY_SUBTITLE, 0)
        assertEquals(0, engine.state.value.secondarySubId)
        secondSession.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        assertEquals(null, historyRepo.getProgress(videoUri)?.perFileState?.secondarySubtitleTrackId)

        val thirdSession = buildSession()
        thirdSession.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        seedContainerTracks()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals("no", fakeBridge.properties["secondary-sid"])
        assertEquals(0, engine.state.value.secondarySubId)

        // Stale secondarySubtitleTrackId must NOT be restored when primary subtitle is disabled.
        historyRepo.saveProgress(
            uri = videoUri,
            positionMs = 40_000L,
            durationMs = 300_000L,
            title = "Bilingual",
            perFileState = dev.gyro.core.model.PerFilePlaybackState(
                audioTrackId = 1,
                subtitleTrackId = 0,
                secondarySubtitleTrackId = 2,
            ),
        )
        runCurrent()

        val fourthSession = buildSession()
        fourthSession.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        seedContainerTracks()
        fakeBridge.emitPropertyDouble("duration", 300.0)
        fakeBridge.emitTracksChanged()
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals("no", fakeBridge.properties["sid"])
        assertEquals("no", fakeBridge.properties["secondary-sid"])
        assertEquals(0, engine.state.value.secondarySubId)
    }

    @Test
    fun testManuallyAddedExternalSubtitle_persistsInternallyAndRemountsOnReopen() = runCaseTest {
        val storeDir = java.nio.file.Files.createTempDirectory("gyro_ext_sub_domain_test").toFile()
        val pickedSubFile = java.nio.file.Files.createTempFile("picked_sub_", ".srt").toFile().apply {
            writeText("1\n00:00:01,000 --> 00:00:03,000\nPersisted Line\n")
        }
        try {
            val store = dev.gyro.core.data.repository.DefaultExternalSubtitleStore(storeDir, testDispatcher)
            val videoUri = TestUri("file:///movies/foreign.mkv")
            val session = buildSession(
                externalSubtitleStore = store,
                externalSubtitleHolder = SessionExternalSubtitleHolder(),
            )
            engine.attachSurface()
            session.load(PlaybackSource.Single(uri = videoUri))
            runCurrent()

            fakeBridge.emitPropertyDouble("duration", 300.0)
            fakeBridge.emitPropertyDouble("time-pos", 20.0)
            fakeBridge.emitFileLoaded()
            runCurrent()

            assertTrue(session.addExternalSubtitle(TestUri("file://${pickedSubFile.absolutePath}")))
            runCurrent()

            // Simulate user deleting the original external subtitle file; app-private copy must still work.
            pickedSubFile.delete()
            session.endSession(SessionEndReason.USER_EXIT)
            runCurrent()

            val savedSubs = historyRepo.getProgress(videoUri)?.perFileState?.externalSubtitles.orEmpty()
            assertEquals(1, savedSubs.size)
            val storedFile = store.resolveFile(savedSubs.first())
            assertTrue(storedFile != null && storedFile.isFile)

            fakeBridge.commands.clear()
            val reopenSession = buildSession(
                externalSubtitleStore = store,
                externalSubtitleHolder = SessionExternalSubtitleHolder(),
            )
            reopenSession.load(PlaybackSource.Single(uri = videoUri))
            runCurrent()
            fakeBridge.emitPropertyDouble("duration", 300.0)
            fakeBridge.emitFileLoaded()
            runCurrent()

            val subAdds = fakeBridge.commands.filter { it.firstOrNull() == "sub-add" }
            assertEquals(1, subAdds.size)
            assertEquals(storedFile!!.absolutePath, subAdds.first()[1])
        } finally {
            pickedSubFile.delete()
            storeDir.deleteRecursively()
        }
    }

    @Test
    fun testAbLoop_isClearedOnExitAndNotRestoredOnReopen() = runCaseTest {
        val videoUri = TestUri("file:///movies/loop_clip.mkv")
        val session = buildSession()
        engine.attachSurface()
        session.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()

        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 20.0)
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertTrue(session.setAbLoopA(10.0))
        assertTrue(session.setAbLoopB(30.0))
        assertEquals(10.0, engine.state.value.abLoopASeconds, 0.001)
        assertEquals(30.0, engine.state.value.abLoopBSeconds, 0.001)

        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()

        assertEquals(-1.0, engine.state.value.abLoopASeconds, 0.001)
        assertEquals(-1.0, engine.state.value.abLoopBSeconds, 0.001)
        assertEquals("no", fakeBridge.properties["ab-loop-a"])
        assertEquals("no", fakeBridge.properties["ab-loop-b"])

        val savedState = historyRepo.getProgress(videoUri)?.perFileState
        assertTrue(savedState == null || savedState.isDefault)

        val freshSession = buildSession()
        freshSession.load(PlaybackSource.Single(uri = videoUri))
        runCurrent()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitFileLoaded()
        runCurrent()

        assertEquals(-1.0, engine.state.value.abLoopASeconds, 0.001)
        assertEquals(-1.0, engine.state.value.abLoopBSeconds, 0.001)
    }

    @Test
    fun testSpeed_isSessionScopedPreservedAcrossEpisodesAndResetsOnExit() = runCaseTest {
        val ep1 = VideoMediaItem(1L, "file:///movies/ep1.mkv", "Episode 1", 120_000L, 100L, 1920, 1080, 1L, "Movies")
        val ep2 = VideoMediaItem(2L, "file:///movies/ep2.mkv", "Episode 2", 120_000L, 100L, 1920, 1080, 2L, "Movies")
        val ep1Uri = TestUri(ep1.uriString)
        val session = buildSession()
        engine.attachSurface()
        session.load(PlaybackSource.FromPlaylist(playlist = listOf(ep1, ep2), targetItem = ep1))
        runCurrent()

        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitPropertyDouble("time-pos", 30.0)
        fakeBridge.emitFileLoaded()
        runCurrent()

        session.setSpeed(1.5f)
        assertEquals(1.5, fakeBridge.getPropertyDouble("speed") ?: Double.NaN, 0.001)
        fakeBridge.emitPropertyDouble("speed", 1.5)
        runCurrent()
        assertEquals(1.5f, engine.state.value.speed, 0.001f)
        assertEquals(
            "sub-delay,audio-delay,ab-loop-a,ab-loop-b,secondary-sid",
            fakeBridge.options["reset-on-next-file"],
        )

        // Switching to the next episode within the same session must preserve speed (not in reset-on-next-file).
        assertTrue(session.navigate(PlaylistStep.Next))
        runCurrent()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitFileLoaded()
        runCurrent()
        assertEquals(1.5f, engine.state.value.speed, 0.001f)

        // Exiting the session resets speed back to 1.0f and does not persist it per file.
        session.endSession(SessionEndReason.USER_EXIT)
        runCurrent()
        assertEquals(1.0f, engine.state.value.speed, 0.001f)
        assertEquals(1.0, fakeBridge.getPropertyDouble("speed") ?: Double.NaN, 0.001)
        val savedState = historyRepo.getProgress(ep1Uri)?.perFileState
        assertTrue(savedState == null || savedState.isDefault)

        // Reopening Episode 1 starts at 1.0f, not 1.5f.
        val freshSession = buildSession()
        freshSession.load(PlaybackSource.Single(uri = ep1Uri))
        runCurrent()
        fakeBridge.emitPropertyDouble("duration", 120.0)
        fakeBridge.emitFileLoaded()
        runCurrent()
        assertEquals(1.0f, engine.state.value.speed, 0.001f)
    }

    @Test
    fun testLoadMediaUseCase_startPositionZeroStartsAtZeroWhilePreservingHeadersAndPerFileState() = runCaseTest {
        val streamUri = TestUri("https://cdn.example.com/episode1.mkv")
        historyRepo.saveProgress(
            uri = streamUri,
            positionMs = 45_000L,
            durationMs = 120_000L,
            title = "Episode 1",
            perFileState = dev.gyro.core.model.PerFilePlaybackState(
                subtitleDelaySec = 0.8,
                audioDelaySec = -0.3,
            ),
            httpHeaders = mapOf("Authorization" to "Bearer saved-token"),
        )
        val session = buildSession()
        engine.setBackgroundPlaybackAllowed(true)

        session.load(
            PlaybackSource.Single(
                uri = streamUri,
                displayTitle = "Episode 1",
                startPositionOverrideMs = 0L,
            ),
        )
        runCurrent()

        val loadfile = fakeBridge.commands.last { it.firstOrNull() == "loadfile" }
        assertFalse(loadfile.last().contains("start=+"))
        assertEquals("%33%Authorization: Bearer saved-token", fakeBridge.properties["http-header-fields"])

        fakeBridge.emitFileLoaded()
        runCurrent()
        assertEquals(0.8, fakeBridge.getPropertyDouble("sub-delay") ?: Double.NaN, 0.001)
        assertEquals(-0.3, fakeBridge.getPropertyDouble("audio-delay") ?: Double.NaN, 0.001)
    }

    @Test
    fun testGetPlaybackQueueUseCase_excludesHiddenFoldersOnAllLibraryAndPreservesExplicitFolder() = runCaseTest {
        val visibleItem = VideoMediaItem(
            id = 1L,
            uriString = "content://media/1",
            displayName = "visible.mp4",
            durationMs = 10_000L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            dateModified = 200L,
            folderName = "Public",
            folderKey = "ms:Movies/Public",
            mimeType = "video/mp4",
        )
        val hiddenItem = VideoMediaItem(
            id = 2L,
            uriString = "content://media/2",
            displayName = "secret.mp4",
            durationMs = 10_000L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            dateModified = 100L,
            folderName = "Secret",
            folderKey = "ms:Movies/Secret",
            mimeType = "video/mp4",
        )
        val repo = FakeMediaRepo().apply {
            videos = listOf(visibleItem, hiddenItem)
            ensureLoaded()
        }
        settingsRepo.updateSettings { it.copy(hiddenFolders = setOf(FolderId("ms:Movies/Secret"))) }
        val getQueue = GetPlaybackQueueUseCase(repo, settingsRepo)
        val ready = MediaFeedState.Ready(
            folders = listOf(FolderId("ms:Movies/Public")),
            totalCount = 1,
            hasMore = true,
        )

        val allQueue = getQueue(
            selectedFolder = null,
            searchQuery = "",
            sortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
            readyFeed = ready,
        )
        assertEquals(listOf("visible.mp4"), allQueue.map { it.displayName })

        // Even if the user explicitly opens a hidden folder, its items remain playable.
        val explicitReady = MediaFeedState.Ready(
            folders = listOf(FolderId("ms:Movies/Public"), FolderId("ms:Movies/Secret")),
            totalCount = 1,
            hasMore = true,
        )
        val folderQueue = getQueue(
            selectedFolder = FolderId("ms:Movies/Secret"),
            searchQuery = "",
            sortOrder = VideoSortOrder.DATE_MODIFIED_DESC,
            readyFeed = explicitReady,
        )
        assertEquals(listOf("secret.mp4"), folderQueue.map { it.displayName })
    }

    @Test
    fun testManageMediaItemActionsUseCase_deletesAndAddsToFavoriteReturningStructuredOutcomes() = runCaseTest {
        val item = VideoMediaItem(
            id = 1L,
            uriString = "content://media/42",
            displayName = "ep42.mkv",
            durationMs = 1_000L,
            sizeBytes = 100L,
            width = 1920,
            height = 1080,
            dateModified = 1L,
            folderName = "Anime",
        )
        val deleteRepo = object : MediaRepository by mediaRepo {
            override suspend fun deleteVideo(uri: Uri) =
                dev.gyro.core.data.model.MediaDeleteResult.Deleted
        }
        val favFolder = dev.gyro.core.model.FavoriteNode(
            id = "col-1",
            parentId = null,
            isFolder = true,
            title = "Top Picks",
            createdAtEpochMs = 1L,
        )
        val createdFolders = mutableListOf<String>()
        val addedItems = mutableListOf<Triple<String?, String, String>>()
        val favRepo = object : dev.gyro.core.data.repository.FavoritesRepository {
            override fun observeChildren(parentId: String?) =
                kotlinx.coroutines.flow.flowOf(emptyList<dev.gyro.core.model.FavoriteNode>())
            override fun observeNode(id: String) =
                kotlinx.coroutines.flow.flowOf(favFolder.takeIf { it.id == id })
            override fun observeAll() = kotlinx.coroutines.flow.flowOf(listOf(favFolder))
            override suspend fun getNode(id: String) = favFolder.takeIf { it.id == id }
            override suspend fun createFolder(parentId: String?, title: String) =
                dev.gyro.core.model.FavoriteNode(
                    id = "col-new",
                    parentId = parentId,
                    isFolder = true,
                    title = title,
                    createdAtEpochMs = 2L,
                ).also { createdFolders += title }
            override suspend fun addItem(parentId: String?, targetUri: String, title: String) =
                dev.gyro.core.model.FavoriteNode(
                    id = "item-1",
                    parentId = parentId,
                    isFolder = false,
                    title = title,
                    targetUri = targetUri,
                    createdAtEpochMs = 3L,
                ).also { addedItems += Triple(parentId, targetUri, title) }
            override suspend fun rename(id: String, title: String) = Unit
            override suspend fun move(id: String, newParentId: String?) = Unit
            override suspend fun delete(id: String) = Unit
            override fun observeOverview() =
                kotlinx.coroutines.flow.flowOf(dev.gyro.core.model.FavoritesOverview(1, 0))
        }
        val actions = ManageMediaItemActionsUseCase(deleteRepo, favRepo)

        assertEquals(MediaItemActionOutcome.Deleted("ep42.mkv"), actions.deleteVideo(item))
        assertEquals(
            MediaItemActionOutcome.AddedToFavorite("Top Picks"),
            actions.addFavorite("content://media/42", "Ep42", "col-1", listOf(favFolder)),
        )
        assertEquals(
            MediaItemActionOutcome.AddedToFavorite("Watchlist"),
            actions.addFavoriteToNewFolder("content://media/42", "Ep42", "Watchlist"),
        )
        assertEquals(listOf("Watchlist"), createdFolders)
        assertEquals(2, addedItems.size)
    }
}

/** The feed never reports data it has not scanned, so any value here is a real snapshot. */
private fun MediaFeedState.ready(): MediaFeedState.Ready = this as MediaFeedState.Ready
