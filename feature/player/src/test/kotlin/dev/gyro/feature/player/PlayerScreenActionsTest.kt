package dev.gyro.feature.player

import dev.gyro.feature.player.gesture.GestureHudStateHolder
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.View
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
import dev.gyro.core.playback.service.PlaybackServiceLauncher
import dev.gyro.core.playback.session.DefaultPlaybackSession
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.core.playback.session.QueueController
import dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.testing.fakes.FakeMediaResourceResolver
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.core.testing.fakes.FakePlaybackHistoryDao
import dev.gyro.core.testing.rules.MockUriRule
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.api.controller.AudioController
import dev.gyro.engine.api.controller.TuningController
import dev.gyro.engine.api.controller.VideoController
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.gesture.PlayerZoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerScreenActionsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val mockUriRule = MockUriRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var thumbnailRepo: DefaultThumbnailRepository
    private lateinit var fakeSubtitleRepo: SubtitleRepository
    private lateinit var fakeScreenshotRepo: ScreenshotRepository
    private lateinit var baseSession: PlaybackSession
    private lateinit var viewModel: PlayerViewModel
    private lateinit var playerState: PlayerState
    private lateinit var screenshotController: PlayerScreenshotController

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        testScope = CoroutineScope(SupervisorJob() + testDispatcher)

        val filesDir = tempFolder.newFolder("actions_test")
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
        )

        val settingsFile = File(filesDir, "user_settings.json")
        val dataStore = UserSettingsDataStoreFactory.createForFile(settingsFile, testScope)
        settingsRepo = DefaultSettingsRepository(dataStore)
        val fakeHistoryDao = FakePlaybackHistoryDao()
        historyRepo = DefaultPlaybackHistoryRepository(fakeHistoryDao, testScope)
        fakeSubtitleRepo = object : SubtitleRepository {
            override suspend fun findCompanionSubtitles(
                videoUri: Uri,
                videoDisplayName: String?,
            ): List<Uri> = emptyList()
        }
        fakeScreenshotRepo = object : ScreenshotRepository {
            override suspend fun saveScreenshot(bitmap: android.graphics.Bitmap, mediaTitle: String, positionMs: Long): Boolean = true
        }
        val fakeMediaRepo = object : MediaRepository {
            override suspend fun getVideos(): List<VideoMediaItem> = emptyList()
            override suspend fun getDisplayName(uri: Uri): String? = null
        }

        val saveProgressUseCase = SavePlaybackProgressUseCase(engine, historyRepo)
        val serviceLauncher = PlaybackServiceLauncher.NoOp
        thumbnailRepo = DefaultThumbnailRepository(testContext, testScope, testDispatcher)
        baseSession = DefaultPlaybackSession(
            engine = engine,
            mediaRepository = fakeMediaRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            mpvConfigRepository = MpvConfigRepository.Empty,
            subtitleRepository = fakeSubtitleRepo,
            thumbnailRepository = thumbnailRepo,
            serviceLauncher = serviceLauncher,
            saveProgressUseCase = saveProgressUseCase,
            scope = testScope,
        )

        viewModel = buildViewModel(baseSession)

        playerState = PlayerState(
            scrubState = PlayerScrubState(),
            zoomState = PlayerZoomState(),
            gestureHud = GestureHudStateHolder(CoroutineScope(Dispatchers.Unconfined)),
            activity = null,
        )

        val view = View(testContext)
        screenshotController = PlayerScreenshotController(
            context = testContext,
            scope = testScope,
            view = view,
            onSaveScreenshot = fakeScreenshotRepo::saveScreenshot,
        )
    }

    private fun buildViewModel(targetSession: PlaybackSession = baseSession): PlayerViewModel = PlayerViewModel(
        session = targetSession,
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

    @After
    fun tearDown() {
        viewModel.onUserExit()
        engine.release()
        testScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun allOverlayActionsCallResetControlsTimeoutInvariant() {
        var timeoutResetCount = 0
        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 100_000L },
            timePosMsProvider = { 42_000L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test Video" },
            subtitleEnabled = true,
            lastSubTrackId = 2,
            onEnterPiP = {},
            onResetControlsTimeout = { timeoutResetCount++ },
        )

        actions.onTogglePlayPause()
        assertEquals(1, timeoutResetCount)

        actions.onToggleLock()
        assertEquals(2, timeoutResetCount)

        actions.onSeekToFraction(0.5f)
        assertEquals(3, timeoutResetCount)

        actions.onEnterPiP()
        assertEquals(3, timeoutResetCount)

        actions.onOpenSheetTab(PlayerSheetRoute.AUDIO)
        assertEquals(4, timeoutResetCount)

        actions.onToggleOrientation()
        assertEquals(5, timeoutResetCount)

        actions.onBack()
        assertEquals(6, timeoutResetCount)

        actions.onToggleSubtitle()
        assertEquals(7, timeoutResetCount)

        actions.onSetAbLoopA(10_000L)
        assertEquals(8, timeoutResetCount)

        actions.onSetAbLoopB(20_000L)
        assertEquals(9, timeoutResetCount)

        actions.onClearAbLoop()
        assertEquals(10, timeoutResetCount)

        actions.onScreenshot()
        assertEquals(11, timeoutResetCount)

        actions.onPausePlayback()
        assertEquals(12, timeoutResetCount)

        actions.onResumePlayback()
        assertEquals(13, timeoutResetCount)

        actions.onPreciseSeek(15_000L, false)
        assertEquals(14, timeoutResetCount)
    }

    @Test
    fun defaultOnResetControlsTimeoutInvokesPlayerState() {
        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 100_000L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        actions.onTogglePlayPause()
        assertTrue(playerState.lastInteractionTrigger >= 0L)
    }

    @Test
    fun seekToFractionComputesExactTargetPosition() {
        var seekTarget = -1L
        val fakeSeekingSession = object : PlaybackSession by baseSession {
            override fun seekTo(positionMs: Long) {
                seekTarget = positionMs
            }
        }

        val actions = createPlayerOverlayActions(
            viewModel = buildViewModel(fakeSeekingSession),
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 200_000L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        actions.onSeekToFraction(0.75f)
        assertEquals(150_000L, seekTarget)
    }

    @Test
    fun toggleSubtitleSelectsTrackZeroWhenEnabled() {
        var selectedType: TrackType? = null
        var selectedId: Int? = null

        val fakeSession = object : PlaybackSession by baseSession {
            override fun selectTrack(type: TrackType, id: Int) {
                selectedType = type
                selectedId = id
            }
        }

        val actions = createPlayerOverlayActions(
            viewModel = buildViewModel(fakeSession),
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = true,
            lastSubTrackId = 3,
        )

        actions.onToggleSubtitle()
        assertEquals(TrackType.SUBTITLE, selectedType)
        assertEquals(0, selectedId)
    }

    @Test
    fun toggleSubtitleRestoresLastSubTrackIdWhenDisabled() {
        var selectedType: TrackType? = null
        var selectedId: Int? = null

        val fakeSession = object : PlaybackSession by baseSession {
            override fun selectTrack(type: TrackType, id: Int) {
                selectedType = type
                selectedId = id
            }
        }

        val actions = createPlayerOverlayActions(
            viewModel = buildViewModel(fakeSession),
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 3,
        )

        actions.onToggleSubtitle()
        assertEquals(TrackType.SUBTITLE, selectedType)
        assertEquals(3, selectedId)
    }

    @Test
    fun toggleLockUpdatesLockAndControlVisibility() {
        playerState.isLocked = false
        playerState.showControls = true

        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        actions.onToggleLock()
        assertTrue(playerState.isLocked)
        assertTrue(playerState.showControls)

        actions.onToggleLock()
        assertFalse(playerState.isLocked)
        assertTrue(playerState.showControls)
    }

    @Test
    fun openSheetTabHidesControlsAndSetsActiveSheetTab() {
        playerState.showControls = true
        playerState.activeSheetTab = null

        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        actions.onOpenSheetTab(PlayerSheetRoute.SUBTITLES)
        assertFalse(playerState.showControls)
        assertEquals(PlayerSheetRoute.SUBTITLES, playerState.activeSheetTab)
    }

    @Test
    fun onBackTriggersViewModelExitAndCallback() {
        var onBackCalled = false
        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = { onBackCalled = true },
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        actions.onBack()
        assertTrue(onBackCalled)
    }

    @Test
    fun toggleOrientationSwitchesScreenOrientation() {
        var requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val fakeActivity = object : Activity() {
            override fun setRequestedOrientation(requested: Int) {
                requestedOrientation = requested
            }
        }

        val landscapeConfig = Configuration().apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }

        val landscapeActions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = fakeActivity,
            configuration = landscapeConfig,
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        landscapeActions.onToggleOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, requestedOrientation)

        val portraitConfig = Configuration().apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
        }

        val portraitActions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = fakeActivity,
            configuration = portraitConfig,
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
        )

        portraitActions.onToggleOrientation()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, requestedOrientation)
    }

    @Test
    fun enterPiPInvokesOnEnterPiPCallback() {
        var enteredPiP = false
        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = 1,
            onEnterPiP = { enteredPiP = true },
        )

        actions.onEnterPiP()
        assertTrue(enteredPiP)
    }

    @Test
    fun toggleSubtitleWithoutTracksOpensSubtitleSheet() {
        val actions = createPlayerOverlayActions(
            viewModel = viewModel,
            playerState = playerState,
            screenshotController = screenshotController,
            activity = null,
            configuration = Configuration(),
            onBack = {},
            durationMsProvider = { 0L },
            timePosMsProvider = { 0L },
            surfaceViewProvider = { null },
            mediaTitleProvider = { "Test" },
            subtitleEnabled = false,
            lastSubTrackId = -1,
            hasSubtitleTracks = false,
        )

        actions.onToggleSubtitle()
        assertEquals(PlayerSheetRoute.SUBTITLES, playerState.activeSheetTab)
    }

    @Test
    fun createPlayerSheetCallbacksRoutesMutationsThroughViewModel() {
        var chapterIndex = -1
        var selectedSpeed = 0f
        var hwdecTarget: HwdecMode? = null
        var debandStrengthTarget: DebandStrength? = null
        var softwareVolume = 0.0
        var subDelay = 0.0
        var resizeMode: ResizeMode? = null
        var clearedShaders = false
        var selectedTrack: Pair<TrackType, Int>? = null
        var hFlipTarget = false
        var movedArgs: Pair<Int, Int>? = null
        var removedIndex = -1

        val fakeSession = object : PlaybackSession by baseSession {
            override val queue: QueueController = object : QueueController by baseSession.queue {
                override fun moveItem(fromIndex: Int, toIndex: Int): Boolean {
                    movedArgs = fromIndex to toIndex
                    return true
                }

                override fun removeAt(index: Int): Boolean {
                    removedIndex = index
                    return true
                }
            }
            override fun setVideoHFlip(enabled: Boolean) {
                hFlipTarget = enabled
            }
            override val video: VideoController = object : VideoController by baseSession.video {
                override fun setDebandStrength(strength: DebandStrength) {
                    debandStrengthTarget = strength
                }
            }

            override val audio: AudioController = object : AudioController by baseSession.audio {
                override fun setSoftwareVolume(gain: Double) {
                    softwareVolume = gain
                }
            }

            override val tuning: TuningController = object : TuningController by baseSession.tuning {
                override fun setSubtitleDelay(delaySec: Double) {
                    subDelay = delaySec
                }
            }

            override fun setResizeMode(mode: ResizeMode) {
                resizeMode = mode
            }

            override fun clearShaders() {
                clearedShaders = true
            }

            override fun selectTrack(type: TrackType, id: Int) {
                selectedTrack = type to id
            }

            override fun seekToChapter(index: Int) {
                chapterIndex = index
            }

            override fun setSpeed(speed: Float) {
                selectedSpeed = speed
            }

            override fun setHwdec(mode: HwdecMode) {
                hwdecTarget = mode
            }
        }

        playerState.activeSheetTab = PlayerSheetRoute.AUDIO
        val callbacks = createPlayerSheetCallbacks(
            viewModel = buildViewModel(fakeSession),
            playerState = playerState,
        )

        callbacks.onSelectChapter(3)
        assertEquals(3, chapterIndex)
        assertEquals(null, playerState.activeSheetTab)

        callbacks.onSelectSpeed(1.5f)
        assertEquals(1.5f, selectedSpeed, 0.001f)

        callbacks.onSetHwdec(HwdecMode.SOFTWARE)
        assertEquals(HwdecMode.SOFTWARE, hwdecTarget)

        callbacks.onSetDebandStrength(DebandStrength.HIGH)
        assertEquals(DebandStrength.HIGH, debandStrengthTarget)

        callbacks.onSetSoftwareVolume(145.0)
        assertEquals(145.0, softwareVolume, 0.001)

        callbacks.onSetSubDelay(0.25)
        assertEquals(0.25, subDelay, 0.001)

        callbacks.onSelectResizeMode(ResizeMode.CROP)
        assertEquals(ResizeMode.CROP, resizeMode)

        callbacks.onClearShaders()
        assertTrue(clearedShaders)

        callbacks.onSelectTrack(TrackType.AUDIO, 2)
        assertEquals(TrackType.AUDIO to 2, selectedTrack)

        callbacks.onToggleVideoHFlip()
        assertTrue(hFlipTarget)

        callbacks.onMovePlaylistItem(2, 1)
        assertEquals(2 to 1, movedArgs)

        callbacks.onRemovePlaylistItem(4)
        assertEquals(4, removedIndex)
    }

    @Test
    fun createPlayerSheetCallbacksPersistsPreferencesToSettingsRepository() = runTest(testDispatcher) {
        val callbacks = createPlayerSheetCallbacks(
            viewModel = viewModel,
            playerState = playerState,
        )

        // Preview callbacks update the live engine without triggering DataStore writes.
        callbacks.onPreviewSubScale(2.25)
        callbacks.onPreviewSubPos(65L)
        callbacks.onPreviewSubBorderSize(4.5)
        callbacks.onPreviewEqualizerGains(listOf(4.0, 2.0))
        advanceUntilIdle()
        val afterPreview = settingsRepo.settings.first()
        assertEquals(1.0, afterPreview.subtitleScale, 0.001)
        assertEquals(100L, afterPreview.subtitlePositionPercent)
        assertEquals(2.5, afterPreview.subtitleBorderSize, 0.001)
        assertTrue(afterPreview.equalizerGains.isEmpty())

        callbacks.onSetDebandStrength(DebandStrength.HIGH)
        callbacks.onSetNightMode(true)
        callbacks.onToggleAudioPassthrough(true)
        callbacks.onSetStereoDownmix(true)
        callbacks.onSetEqualizerGains(listOf(3.5, -1.5))
        callbacks.onSetSubScale(1.35)
        callbacks.onSetSubPos(88L)
        callbacks.onSetSubAssOverride(SubAssOverrideMode.SCALE_ONLY)
        callbacks.onSetSubCodepage("gbk")
        callbacks.onSetSubColor("#FFFFE066")
        callbacks.onSetSubBorderSize(3.5)
        callbacks.onSetSubBackColor("#80000000")
        advanceUntilIdle()

        val saved = settingsRepo.settings.first()
        assertEquals(DebandStrength.HIGH, saved.debandStrengthLevel)
        assertTrue(saved.deband)
        assertTrue(saved.nightMode)
        assertTrue(saved.audioPassthrough)
        assertTrue(saved.stereoDownmix)
        assertEquals(10, saved.equalizerGains.size)
        assertEquals(3.5, saved.equalizerGains[0], 0.001)
        assertEquals(-1.5, saved.equalizerGains[1], 0.001)
        assertEquals(1.35, saved.subtitleScale, 0.001)
        assertEquals(88L, saved.subtitlePositionPercent)
        assertEquals(SubAssOverrideMode.SCALE_ONLY, saved.subAssOverrideLevel)
        assertEquals("gbk", saved.subtitleCodepage)
        assertEquals("#FFFFE066", saved.subtitleColor)
        assertEquals(3.5, saved.subtitleBorderSize, 0.001)
        assertEquals("#80000000", saved.subtitleBackColor)

        callbacks.onApplySubtitleStylePreset(
            SubtitleStylePreset(
                id = "preset_1",
                name = "Cinema",
                scale = 1.6,
                positionPercent = 92L,
                colorHex = "#FF8CE0FF",
                borderSize = 2.0,
                backColorHex = "#CC000000",
            ),
        )
        advanceUntilIdle()

        val afterPreset = settingsRepo.settings.first()
        assertEquals(1.6, afterPreset.subtitleScale, 0.001)
        assertEquals(92L, afterPreset.subtitlePositionPercent)
        assertEquals("#FF8CE0FF", afterPreset.subtitleColor)
        assertEquals(2.0, afterPreset.subtitleBorderSize, 0.001)
        assertEquals("#CC000000", afterPreset.subtitleBackColor)
    }
}
