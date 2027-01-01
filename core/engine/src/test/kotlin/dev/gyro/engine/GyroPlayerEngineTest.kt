package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import android.net.TestUri
import android.net.Uri
import android.view.Surface
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.audio.AudioFocusController
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.media.NativeFileDescriptor
import dev.gyro.engine.media.ResolvedMediaSource
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.SessionPhase
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.engine.model.normalizeContentFps
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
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

class GyroPlayerEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var testContext: Context
    private lateinit var fakeBridge: FakeMpvNativeBridge
    private lateinit var engine: GyroPlayerEngine

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("engine_core_test")
        testContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        fakeBridge = FakeMpvNativeBridge()
        engine = GyroPlayerEngine(context = testContext, bridge = fakeBridge)
        engine.warmUp()
    }

    @Test
    fun testWarmUp_callsCreateAndInit() {
        assertEquals(1, fakeBridge.createCount)
        assertEquals(1, fakeBridge.initCount)
        assertEquals(1, fakeBridge.eventSubscriberCount)
    }

    /** Audio focus whose released state sticks exactly like [dev.gyro.engine.audio.GyroAudioFocusManager]. */
    private class StickyReleaseAudioFocus : AudioFocusController {
        var released = false
        override fun requestPlay(): Boolean = !released
        override fun notifyUserPaused() {}
        override fun abandon() {}
        override fun release() {
            released = true
        }
        override fun reset() {
            released = false
        }
    }

    @Test
    fun testReinitialization_clearsStickyAudioFocusRelease() {
        val focus = StickyReleaseAudioFocus()
        val stickyBridge = FakeMpvNativeBridge()
        val stickyEngine = GyroPlayerEngine(context = testContext, bridge = stickyBridge, audioFocus = focus)

        stickyEngine.attachSurface(Any())
        stickyEngine.load("file:///tmp/one.mp4")
        assertEquals(false, stickyBridge.properties["pause"])

        // Activity destroyed while the process (and the singleton engine) survives:
        // release() sticks the audio focus manager shut.
        stickyEngine.release()
        assertTrue(focus.released)
        // mpv is still paused from the previous session.
        stickyBridge.properties["pause"] = true

        stickyEngine.attachSurface(Any())
        stickyEngine.load("file:///tmp/two.mp4")
        // Re-initialization must reset the audio focus manager, so play() unpauses mpv
        // instead of being suppressed forever.
        assertEquals(false, stickyBridge.properties["pause"])
        assertFalse(focus.released)
    }

    @Test
    fun testPlayPauseToggle() {
        engine.play()
        assertEquals(false, fakeBridge.properties["pause"])

        engine.pause()
        assertEquals(true, fakeBridge.properties["pause"])

        // Simulate property emission from native
        fakeBridge.emitPropertyFlag("pause", false)
        assertTrue(engine.isPlaying.value)

        engine.togglePlayPause()
        assertEquals(true, fakeBridge.properties["pause"])
    }

    @Test
    fun testSeekToAndSeekRelative() {
        fakeBridge.emitFileLoaded()

        engine.seekTo(15000L)
        val lastCmd = fakeBridge.lastCommand()
        assertEquals(listOf("seek", "15.0", "absolute"), lastCmd)

        engine.seekRelative(-5000L)
        val relativeCmd = fakeBridge.lastCommand()
        assertEquals(listOf("seek", "-5.0", "relative"), relativeCmd)
    }

    @Test
    fun testSetSpeed() {
        engine.setSpeed(1.75f)
        assertEquals(1.75, fakeBridge.properties["speed"] as Double, 0.001)

        // Clamping check
        engine.setSpeed(10.0f)
        assertEquals(4.0, fakeBridge.properties["speed"] as Double, 0.001)

        engine.setSpeed(0.1f)
        assertEquals(0.25, fakeBridge.properties["speed"] as Double, 0.001)
    }

    @Test
    fun testTracksRefreshAndSelect() {
        fakeBridge.properties["track-list/count"] = 2L
        fakeBridge.properties["track-list/0/id"] = 1L
        fakeBridge.properties["track-list/0/type"] = "audio"
        fakeBridge.properties["track-list/0/title"] = "English"
        fakeBridge.properties["track-list/0/selected"] = true

        fakeBridge.properties["track-list/1/id"] = 2L
        fakeBridge.properties["track-list/1/type"] = "sub"
        fakeBridge.properties["track-list/1/title"] = "English SDH"
        fakeBridge.properties["track-list/1/selected"] = false

        fakeBridge.emitProperty("track-list")

        val tracks = engine.trackManager.tracks.value
        assertEquals(2, tracks.size)
        assertEquals(1, tracks[0].id)
        assertEquals(TrackType.AUDIO, tracks[0].type)
        assertEquals("English", tracks[0].title)
        assertTrue(tracks[0].isSelected)

        assertEquals(2, tracks[1].id)
        assertEquals(TrackType.SUBTITLE, tracks[1].type)
        assertFalse(tracks[1].isSelected)

        engine.trackManager.selectTrack(TrackType.AUDIO, 1)
        assertEquals("1", fakeBridge.properties["aid"])

        engine.trackManager.selectTrack(TrackType.SUBTITLE, 0)
        assertEquals("no", fakeBridge.properties["sid"])
    }

    @Test
    fun testResizeMode() {
        // Resize modes are projected atomically in the GLES viewport; mpv stays at native FIT defaults.
        listOf(
            ResizeMode.CROP,
            ResizeMode.ASPECT_16_9,
            ResizeMode.ASPECT_4_3,
            ResizeMode.STRETCH,
            ResizeMode.FIT,
        ).forEach { mode ->
            engine.geometry.setResizeMode(mode)
            assertEquals(mode, engine.geometry.resizeMode.value)
        }
        assertEquals(null, fakeBridge.properties["video-aspect-override"])
        assertEquals(null, fakeBridge.properties["keepaspect"])
        assertEquals(null, fakeBridge.properties["panscan"])
    }

    @Test
    fun testSubtitleAndAudioDelay() {
        engine.tuning.setSubtitleDelay(1.25)
        assertEquals(1.3, engine.tuning.subtitleDelaySec.value, 0.001)
        assertEquals(1.3, fakeBridge.properties["sub-delay"] as Double, 0.001)

        engine.tuning.setAudioDelay(-0.8)
        assertEquals(-0.8, engine.tuning.audioDelaySec.value, 0.001)
        assertEquals(-0.8, fakeBridge.properties["audio-delay"] as Double, 0.001)
    }

    @Test
    fun testSeekTo_publishesTheTargetPositionImmediately() {
        fakeBridge.emitFileLoaded()

        engine.seekTo(5000L)

        assertEquals(5000L, engine.timePosMs.value)
        assertTrue(fakeBridge.hasCommand("seek", "5.0", "absolute"))
    }

    @Test
    fun testSeekTo_ignoresStaleTimePosReportsUntilTheSeekLands() {
        fakeBridge.emitFileLoaded()

        engine.seekTo(5000L)
        // mpv keeps reporting the old spot until the seek completes; publishing those makes every
        // position consumer jump back for a beat.
        fakeBridge.emitPropertyDouble("time-pos", 2.0)
        assertEquals(5000L, engine.timePosMs.value)

        // A report at the target: the seek landed.
        fakeBridge.emitPropertyDouble("time-pos", 5.1)
        assertEquals(5100L, engine.timePosMs.value)
    }

    @Test
    fun testSeekRelative_targetsTheDisplayedPosition() {
        fakeBridge.emitFileLoaded()
        engine.seekTo(5000L)

        engine.seekRelative(-3000L)

        assertEquals(2000L, engine.timePosMs.value)
    }

    @Test
    fun testLoad_clearsAnyPendingSeek() {
        fakeBridge.emitFileLoaded()
        engine.seekTo(5000L)
        assertEquals(5000L, engine.timePosMs.value)

        engine.load("file:///tmp/next.mp4")
        fakeBridge.emitPropertyDouble("time-pos", 2.0)

        assertEquals(2000L, engine.timePosMs.value)
    }

    @Test
    fun testTimelineProperties_updatePublicFlowsAndMediaInfo() = runTest {
        fakeBridge.emitPropertyDouble("time-pos", 12.5)
        fakeBridge.emitPropertyDouble("duration", 180.25)
        fakeBridge.emitPropertyDouble("demuxer-cache-time", 30.0)

        assertEquals(12500L, engine.timePosMs.value)
        assertEquals(180250L, engine.durationMs.value)
        assertEquals(30000L, engine.bufferedPosMs.value)
        assertEquals(180250L, engine.queryMediaInfo().durationMs)

        fakeBridge.emitPropertyDouble("demuxer-cache-time", 2.0)
        assertEquals(12500L, engine.bufferedPosMs.value)

        engine.load("file:///tmp/next.mp4", startPositionMs = 4000L)
        assertEquals(4000L, engine.timePosMs.value)
        assertEquals(0L, engine.durationMs.value)
    }

    @Test
    fun testSeekWhileLoading_executesOnceAfterFileLoaded() {
        engine.attachSurface(Surface(android.graphics.SurfaceTexture(0)))
        engine.load("file:///tmp/video.mp4")
        assertFalse(engine.isFileLoaded)

        engine.seekTo(15000L)
        engine.seekTo(25000L)
        assertFalse(fakeBridge.commands.any { it.first() == "seek" })

        fakeBridge.emitFileLoaded()
        assertTrue(engine.isFileLoaded)
        assertEquals(25000L, engine.timePosMs.value)
        assertEquals(listOf(listOf("seek", "25.0", "absolute")),
            fakeBridge.commands.filter { it.first() == "seek" })

        fakeBridge.emitFileLoaded()
        assertEquals(1, fakeBridge.commands.count { it.first() == "seek" })
    }

    @Test
    fun testNewLoad_discardsPreviousDeferredSeekAndUsesResumeOption() {
        engine.seekTo(90000L)
        engine.attachSurface(Surface(android.graphics.SurfaceTexture(0)))
        engine.load("file:///tmp/next.mp4", startPositionMs = 12000L)
        fakeBridge.emitFileLoaded()

        assertEquals(12000L, engine.timePosMs.value)
        assertFalse(fakeBridge.commands.any { it.first() == "seek" })
        val loadCommand = fakeBridge.commands.single { it.first() == "loadfile" }
        assertEquals(listOf("loadfile", "file:///tmp/next.mp4", "replace", "0"), loadCommand.take(4))
        // Production formats with Locale.US; assert the literal so this test is locale-independent.
        assertTrue(loadCommand[4].startsWith("start=+12.000"))
        // Demuxer cache sizing travels with this loadfile instead of global option/property writes.
        assertTrue(loadCommand[4].contains("demuxer-max-bytes="))
    }

    @Test
    fun testChapterSeek_updatesDisplayedPositionAndFiltersStaleReports() {
        fakeBridge.properties["chapter-list/count"] = 2L
        fakeBridge.properties["chapter-list/0/time"] = 0.0
        fakeBridge.properties["chapter-list/1/time"] = 60.0
        fakeBridge.emitFileLoaded()

        engine.seekToChapter(1)
        assertEquals(60000L, engine.timePosMs.value)
        assertEquals(1, engine.trackManager.currentChapter.value)
        assertEquals(1L, fakeBridge.properties["chapter"])

        fakeBridge.emitPropertyDouble("time-pos", 10.0)
        assertEquals(60000L, engine.timePosMs.value)
        fakeBridge.emitPropertyDouble("time-pos", 60.1)
        assertEquals(60100L, engine.timePosMs.value)
    }

    @Test
    fun testRedraw_onlyDispatchesWhenSurfaceAttached() {
        assertEquals(0, fakeBridge.redrawCount)
        // redraw() is a no-op before a surface is attached
        engine.redraw()
        assertEquals(0, fakeBridge.redrawCount)

        val surface = Surface(android.graphics.SurfaceTexture(0))
        engine.attachSurface(surface)
        engine.redraw()
        assertEquals(1, fakeBridge.redrawCount)

        engine.detachSurface()
        engine.redraw()
        assertEquals(1, fakeBridge.redrawCount)
    }

    @Test
    fun testRelease() {
        val uri = TestUri("content://media/external/video/media/99")
        engine.load(uri)
        assertEquals(uri, engine.currentUri.value)

        engine.release()
        assertEquals(1, fakeBridge.destroyCount)
        assertEquals(0, fakeBridge.eventSubscriberCount)
        assertEquals(PlaybackState.IDLE, engine.playbackState.value)
        assertFalse(engine.isPlaying.value)
        assertNull(engine.currentUri.value)
        assertEquals(VideoDimensions(), engine.geometry.videoDimensions.value)
        assertEquals(0f, engine.geometry.videoAspect.value, 0.0001f)
        assertFalse(engine.geometry.firstFrameRendered.value)
        assertFalse(engine.geometry.geometryReady.value)
    }

    @Test
    fun testEventSubscriptions_areCancelledAndRecreatedOnce() {
        val subscribers = fakeBridge.eventSubscriberCount
        assertEquals(1, subscribers)
        engine.warmUp()
        assertEquals(subscribers, fakeBridge.eventSubscriberCount)
        fakeBridge.emitPropertyDouble("speed", 1.5)
        assertEquals(1.5f, engine.speed.value, 0.001f)

        engine.release()
        assertEquals(0, fakeBridge.eventSubscriberCount)
        fakeBridge.emitPropertyDouble("speed", 3.0)
        assertEquals(1.5f, engine.speed.value, 0.001f)

        engine.warmUp()
        assertEquals(subscribers, fakeBridge.eventSubscriberCount)
        fakeBridge.emitPropertyDouble("speed", 2.0)
        assertEquals(2.0f, engine.speed.value, 0.001f)
        engine.release()
        assertEquals(0, fakeBridge.eventSubscriberCount)
    }

    @Test
    fun testFailedInitialization_cancelsEventSubscriptionsBeforeRetry() {
        val failingBridge = FakeMpvNativeBridge()
        var attempts = 0
        val bridge = object : MpvNativeBridge by failingBridge {
            override fun init() {
                attempts += 1
                if (attempts == 1) error("init failed")
                failingBridge.init()
            }
        }
        val retryEngine = GyroPlayerEngine(testContext, bridge)
        retryEngine.warmUp()
        assertEquals(0, failingBridge.eventSubscriberCount)

        retryEngine.warmUp()
        assertEquals(fakeBridge.eventSubscriberCount, failingBridge.eventSubscriberCount)
        failingBridge.emitFileLoaded()
        assertEquals(PlaybackState.READY, retryEngine.playbackState.value)
        retryEngine.release()
        assertEquals(0, failingBridge.eventSubscriberCount)
    }

    @Test
    fun testLoadUri_usesCallerSuppliedDisplayTitle() {
        engine.load(TestUri("content://media/external/video/media/123"), displayTitle = "Named Movie.mkv")
        assertEquals("Named Movie.mkv", engine.mediaTitle.value)
        engine.release()
    }

    @Test
    fun testEnsureInitialized_observesVideoOutParams() {
        assertFalse(fakeBridge.isPropertyObserved("video-out-params", MpvNativeBridge.Format.NONE))
        assertFalse(fakeBridge.isPropertyObserved("video-params", MpvNativeBridge.Format.NONE))
        assertTrue(fakeBridge.isPropertyObserved("video-out-params/dw", MpvNativeBridge.Format.INT64))
        assertTrue(fakeBridge.isPropertyObserved("video-out-params/dh", MpvNativeBridge.Format.INT64))
        assertTrue(fakeBridge.isPropertyObserved("video-out-params/rotate", MpvNativeBridge.Format.INT64))
        assertTrue(fakeBridge.isPropertyObserved("video-params/gamma", MpvNativeBridge.Format.STRING))
        assertTrue(fakeBridge.isPropertyObserved("video-params/colormatrix", MpvNativeBridge.Format.STRING))
        assertTrue(fakeBridge.isPropertyObserved("video-params/rotate", MpvNativeBridge.Format.INT64))
    }

    @Test
    fun testPublishVideoDimensions_fromVideoOutParamsWithRotation() {
        fakeBridge.properties["video-out-params/dw"] = 1920L
        fakeBridge.properties["video-out-params/dh"] = 1080L
        fakeBridge.properties["video-out-params/rotate"] = 90L

        fakeBridge.emitProperty("video-out-params")

        assertEquals(VideoDimensions(1080, 1920), engine.geometry.videoDimensions.value)
        assertEquals(1080f / 1920f, engine.geometry.videoAspect.value, 0.0001f)
        assertTrue(engine.geometry.geometryReady.value)
    }

    @Test
    fun testPublishVideoDimensions_gatesOnVideoOutParamsToPreventDualAspectFlash() {
        // Before VO is up, only dwidth/dheight are present; must NOT publish premature shape
        fakeBridge.properties["dwidth"] = 1280L
        fakeBridge.properties["dheight"] = 720L
        fakeBridge.properties["video-params/rotate"] = 270L

        fakeBridge.emitProperty("video-params")

        assertEquals(VideoDimensions(), engine.geometry.videoDimensions.value)
        assertFalse(engine.geometry.geometryReady.value)

        // Once video-out-params becomes available, it publishes once in final display orientation
        fakeBridge.properties["video-out-params/dw"] = 1920L
        fakeBridge.properties["video-out-params/dh"] = 1080L
        fakeBridge.properties["video-out-params/rotate"] = 0L

        fakeBridge.emitProperty("video-out-params")

        assertEquals(VideoDimensions(1920, 1080), engine.geometry.videoDimensions.value)
        assertEquals(1920f / 1080f, engine.geometry.videoAspect.value, 0.0001f)
        assertTrue(engine.geometry.geometryReady.value)
    }

    @Test
    fun testLoad_resetsPreviousDimensionsBehindShutterUntilNewGeometryArrives() {
        fakeBridge.properties["video-out-params/dw"] = 1920L
        fakeBridge.properties["video-out-params/dh"] = 1080L
        fakeBridge.emitProperty("video-out-params")
        fakeBridge.emitEvent(MpvNativeBridge.Event.FIRST_FRAME)

        assertEquals(VideoDimensions(1920, 1080), engine.geometry.videoDimensions.value)
        assertEquals(1920f / 1080f, engine.geometry.videoAspect.value, 0.0001f)
        assertTrue(engine.geometry.firstFrameRendered.value)
        assertTrue(engine.geometry.geometryReady.value)

        engine.load("file:///tmp/another.mp4")

        // Stale geometry must not size the Compose container or lock the surface buffer to the
        // previous file's aspect while the new file's params are still pending - that is the
        // "video appears at the wrong size and position" regression. The shutter hides the
        // zeroed state; geometryReady only returns once the new file's dims publish.
        assertEquals(VideoDimensions(0, 0), engine.geometry.videoDimensions.value)
        assertEquals(0f, engine.geometry.videoAspect.value, 0.0001f)
        assertFalse(engine.geometry.firstFrameRendered.value)
        assertFalse(engine.geometry.geometryReady.value)
    }

    @Test
    fun testDetachSurface_ownershipGuardIgnoresWrongSurface() {
        val surface1 = Surface(android.graphics.SurfaceTexture(0))
        val surface2 = Surface(android.graphics.SurfaceTexture(1))

        engine.attachSurface(surface1)
        assertTrue(engine.isSurfaceAttached)
        assertEquals(1, fakeBridge.attachSurfaceCount)

        // Detaching a different surface must be ignored
        engine.detachSurface(surface2)
        assertTrue(engine.isSurfaceAttached)
        assertEquals(0, fakeBridge.detachSurfaceCount)

        // Detaching the actual attached surface succeeds
        engine.detachSurface(surface1)
        assertFalse(engine.isSurfaceAttached)
        assertEquals(1, fakeBridge.detachSurfaceCount)
    }

    @Test
    fun testLoadUri_updatesCurrentUriImmediately() {
        assertNull(engine.currentUri.value)
        val uri1 = TestUri("content://media/external/video/media/101")
        val uri2 = TestUri("content://media/external/video/media/102")

        engine.load(uri1)
        assertEquals(uri1, engine.currentUri.value)

        engine.load(uri2)
        assertEquals(uri2, engine.currentUri.value)
    }

    @Test
    fun testNormalizeContentFps_snapsTransientJitterToNominalRates() {
        assertEquals(90.0f, normalizeContentFps(87.3584f), 0.001f)
        assertEquals(23.976f, normalizeContentFps(23.976f), 0.001f)
        assertEquals(59.94f, normalizeContentFps(59.94f), 0.001f)
        assertEquals(75.0f, normalizeContentFps(75.0699f), 0.001f)
        assertEquals(0f, normalizeContentFps(0.5f), 0.001f)
        assertEquals(80.0f, normalizeContentFps(80.0f), 0.001f)
    }

    @Test
    fun testUpdateDisplayRefreshRate_setsPropertiesOnBridge() {
        engine.geometry.updateDisplayRefreshRate(120.0f)
        assertEquals(120.0f, engine.geometry.displayRefreshRate.value, 0.001f)
        assertEquals(120.0, fakeBridge.properties["display-fps-override"] as Double, 0.001)
        assertEquals(120.0, fakeBridge.properties["display-fps"] as Double, 0.001)
    }

    @Test
    fun testVideoFrameRate_publishedWhenContainerFpsArrivesAfterFileLoaded() {
        assertTrue(fakeBridge.isPropertyObserved("container-fps", MpvNativeBridge.Format.DOUBLE))
        assertEquals(0f, engine.geometry.videoFrameRate.value, 0.001f)

        fakeBridge.emitPropertyDouble("container-fps", 90.0)
        assertEquals(90.0f, engine.geometry.videoFrameRate.value, 0.01f)
    }

    @Test
    fun testEndFileErrorReason_transitionsSessionToFailedAndPlaybackStateToError() {
        engine.attachSurface()
        engine.load("file:///tmp/corrupt.mkv")
        assertTrue(engine.state.value.session is SessionPhase.Submitting)
        assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)

        // Simulate STOP from previous file teardown: must NOT clobber Submitting
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.STOP)
        assertTrue(engine.state.value.session is SessionPhase.Submitting)
        assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)

        // Simulate ERROR from mpv failing to demux/decode corrupt.mkv
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        val failed = engine.state.value.session as SessionPhase.Failed
        assertEquals("file:///tmp/corrupt.mkv", failed.target)
        assertNotNull(engine.state.value.error)
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)
        assertFalse(engine.isPlaying.value)
    }

    @Test
    fun testEnsureInitialized_preservesUserConfigAcrossBeginLoadAndReinit() {
        val pureBridge = FakeMpvNativeBridge()
        val pureEngine = GyroPlayerEngine(bridge = pureBridge)

        // 1. If load() runs before explicit configure(userOptions, settings) + warmUp(),
        // subsequent configure(userOptions, settings) still applies options.
        pureEngine.load("file:///tmp/early.mp4")
        pureEngine.configure(
            userOptions = mapOf("demuxer-max-bytes" to "104857600"),
            settings = UserSettings(defaultHwdec = "mediacodec-copy", subAutoLoad = false)
        )
        pureEngine.warmUp()
        assertEquals("104857600", pureBridge.options["demuxer-max-bytes"])
        assertEquals("mediacodec-copy", pureBridge.options["hwdec"])
        assertEquals("no", pureBridge.options["sub-auto"])

        // 2. After release(), a subsequent load() re-initializes with the cached config
        pureEngine.release()
        pureBridge.options.clear()
        pureEngine.load("file:///tmp/after_release.mp4")
        assertEquals("104857600", pureBridge.options["demuxer-max-bytes"])
        assertEquals("mediacodec-copy", pureBridge.options["hwdec"])
        assertEquals("no", pureBridge.options["sub-auto"])
        pureEngine.release()
    }

    @Test
    fun testLoad_resetsSubtitleAndAudioDelaysWhilePreservingSubtitleScale() {
        engine.tuning.setSubtitleDelay(1.8)
        engine.tuning.setAudioDelay(-0.6)
        engine.tuning.setSubtitleScale(1.4)

        engine.load("file:///tmp/next_episode.mkv")

        assertEquals(0.0, engine.tuning.subtitleDelaySec.value, 0.001)
        assertEquals(0.0, engine.tuning.audioDelaySec.value, 0.001)
        assertEquals(0.0, fakeBridge.properties["sub-delay"] as Double, 0.001)
        assertEquals(0.0, fakeBridge.properties["audio-delay"] as Double, 0.001)
        assertEquals(1.4, engine.tuning.subtitleScale.value, 0.001)
    }

    @Test
    fun testUpdateSettings_hotReloadsOptionsAndRuntimeProperties() {
        engine.updateSettings(
            settings = UserSettings(defaultHwdec = "no", subAutoLoad = false),
            userOptions = mapOf("deband-iterations" to "3", "vo" to "gpu")
        )

        assertEquals("no", fakeBridge.properties["hwdec"])
        assertEquals("no", fakeBridge.options["hwdec"])
        assertEquals("no", fakeBridge.options["sub-auto"])
        assertEquals("3", fakeBridge.properties["deband-iterations"])
        assertEquals("libmpv", fakeBridge.options["vo"])
    }

    @Test
    fun testLoadStringTarget_clearsPreviousCurrentUriInsteadOfLeaking() {
        val uri = TestUri("content://media/external/video/201")
        engine.load(uri)
        assertEquals(uri, engine.currentUri.value)

        engine.load("https://example.com/live.m3u8?token=1")
        assertNull(engine.currentUri.value)
    }

    @Test
    fun testLoadNetworkTarget_preservesFullUrlInLoadfile() {
        val url = "https://example.com/live.m3u8?token=1"
        engine.attachSurface(Any())
        engine.load(url)

        val loadfile = fakeBridge.findCommands("loadfile").single()
        assertEquals(url, loadfile[1])
    }

    @Test
    fun testLoadContentStringTarget_parsesUriAndRoutesThroughResolver() {
        val contentStr = "content://media/external/video/88"
        var capturedItem: MediaItem? = null
        val recordingResolver = object : MediaResourceResolver {
            override suspend fun resolve(item: MediaItem): ResolvedMediaSource {
                capturedItem = item
                return ResolvedMediaSource(item.target, NativeFileDescriptor { 88 })
            }
        }
        val localBridge = FakeMpvNativeBridge()
        val localEngine = GyroPlayerEngine(
            context = testContext,
            bridge = localBridge,
            ioDispatcher = Dispatchers.Unconfined,
            defaultDispatcher = Dispatchers.Unconfined,
            resolver = recordingResolver,
        )

        mockkStatic(Uri::class)
        try {
            every { Uri.parse(any()) } answers { TestUri(firstArg()) }
            localEngine.attachSurface(Any())
            localEngine.load(contentStr)

            val expectedUri = TestUri(contentStr)
            assertEquals(expectedUri, localEngine.currentUri.value)
            assertEquals(expectedUri, capturedItem?.uri)
            val loadfile = localBridge.findCommands("loadfile").single()
            assertEquals("fdclose://88", loadfile[1])
        } finally {
            localEngine.release()
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun testStop_resetsSnapshotToIdleClearsUriAndDisarmsBackgroundPlayback() {
        engine.attachSurface(Any())
        val uri = TestUri("file:///tmp/stop_test.mp4")
        engine.load(uri, displayTitle = "Stop Me")
        fakeBridge.emitFileLoaded(mediaTitle = "Stop Me")
        fakeBridge.emitPropertyDouble("duration", 95.0)
        engine.setBackgroundPlaybackAllowed(true)

        assertEquals(uri, engine.currentUri.value)
        assertEquals(PlaybackState.READY, engine.playbackState.value)
        assertTrue(engine.state.value.session is SessionPhase.Loaded)
        assertTrue(engine.isBackgroundPlaybackAllowed)

        engine.stop()

        val after = engine.state.value
        assertNull(after.currentUri)
        assertEquals(SessionPhase.Idle, after.session)
        assertEquals(PlaybackState.IDLE, after.playbackState)
        assertFalse(after.isPlaying)
        assertEquals("", after.mediaTitle)
        assertEquals(0L, after.durationMs)
        assertFalse(engine.isBackgroundPlaybackAllowed)
        assertFalse(engine.isSurfaceAttached)
        assertTrue(fakeBridge.hasCommand("stop"))
    }

    @Test
    fun testStaleEpochEndFileIsIgnoredByDispatch() {
        engine.attachSurface(Any())
        val firstUri = TestUri("file:///tmp/first.mp4")
        engine.load(firstUri)
        val staleEpoch = fakeBridge.currentEpoch()

        val secondUri = TestUri("file:///tmp/second.mp4")
        engine.load(secondUri)
        assertTrue(fakeBridge.currentEpoch() > staleEpoch)

        // A queued EndFile(ERROR) from the superseded epoch must not fail the new load.
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR, epoch = staleEpoch)
        assertEquals(PlaybackState.BUFFERING, engine.playbackState.value)
        assertEquals(secondUri, engine.currentUri.value)
    }

    @Test
    fun testStaleEpochRenderBackendEventStillUpdatesBackendState() {
        engine.attachSurface(Any())
        engine.load(TestUri("file:///tmp/first.mp4"))
        val staleEpoch = fakeBridge.currentEpoch()

        engine.load(TestUri("file:///tmp/second.mp4"))
        assertTrue(fakeBridge.currentEpoch() > staleEpoch)

        // RENDER_BACKEND describes the render context, not a single load: it must be accepted even when the epoch is stale,
        // otherwise after an episode switch/cold start drops it, it is never sent a second time.
        fakeBridge.attemptedRenderBackendResult =
            dev.gyro.core.model.RenderBackendMode.GPU_NEXT.nativeCode
        fakeBridge.renderBackendFailureResult = -13
        fakeBridge.emitEvent(MpvNativeBridge.Event.RENDER_BACKEND, epoch = staleEpoch)

        // The failure and the attempted tier must come from the same snapshot; do not read and combine the two fields separately in tests.
        val state = engine.renderBackendState.value
        assertEquals(-13, state.failure?.errorCode)
        assertEquals(dev.gyro.core.model.RenderBackendMode.GPU_NEXT, state.failure?.attempted)
    }

    @Test
    fun testReleaseClearsRenderBackendSessionState() {
        engine.attachSurface(Any())
        fakeBridge.attemptedRenderBackendResult =
            dev.gyro.core.model.RenderBackendMode.GPU_NEXT.nativeCode
        fakeBridge.renderBackendFailureResult = -20
        fakeBridge.emitEvent(MpvNativeBridge.Event.RENDER_BACKEND)
        assertEquals(-20, engine.renderBackendState.value.failure?.errorCode)

        engine.release()

        assertEquals(null, engine.renderBackendState.value.failure)
        assertEquals(false, engine.engineCoreInfo.value.isNativeInitialized)
        assertEquals(
            dev.gyro.core.model.RenderBackendMode.GPU,
            engine.engineCoreInfo.value.activeRenderBackend,
        )
    }

    @Test
    fun testPauseAndCachePropertiesDoNotClobberTerminalErrorOrEnded() {
        engine.attachSurface(Any())
        engine.load(TestUri("file:///tmp/terminal.mp4"))
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.ERROR)
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)

        fakeBridge.emitPropertyFlag("pause", false)
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)
        assertFalse(engine.isPlaying.value)

        fakeBridge.emitPropertyFlag("paused-for-cache", true)
        assertEquals(PlaybackState.ERROR, engine.playbackState.value)

        engine.load(TestUri("file:///tmp/terminal_eof.mp4"))
        fakeBridge.emitFileLoaded()
        fakeBridge.emitEndFile(MpvNativeBridge.EndReason.EOF)
        assertEquals(PlaybackState.ENDED, engine.playbackState.value)

        fakeBridge.emitPropertyFlag("pause", false)
        assertEquals(PlaybackState.ENDED, engine.playbackState.value)
        assertFalse(engine.isPlaying.value)
    }

    @Test
    fun testKeepOpenEofReached_updatesPlaybackStateAndSnapsTimePosUnlessAbLoopActive() {
        engine.attachSurface(Any())
        engine.load(TestUri("file:///tmp/keep_open_eof.mp4"))
        fakeBridge.emitFileLoaded()
        fakeBridge.emitPropertyDouble("duration", 60.0)
        fakeBridge.emitPropertyDouble("time-pos", 59.8)
        fakeBridge.emitPropertyFlag("pause", false)
        assertEquals(PlaybackState.READY, engine.playbackState.value)
        assertTrue(engine.isPlaying.value)

        // Active A-B loop keeps playback running and leaves timePosMs untouched.
        engine.setAbLoopA(5.0)
        engine.setAbLoopB(60.0)
        fakeBridge.emitPropertyFlag("eof-reached", true)
        assertEquals(PlaybackState.READY, engine.playbackState.value)
        assertEquals(59_800L, engine.timePosMs.value)

        // Without A-B loop, eof-reached=true ends playback and snaps timePosMs to durationMs.
        engine.clearAbLoop()
        fakeBridge.emitPropertyFlag("pause", true)
        fakeBridge.emitPropertyFlag("eof-reached", true)
        assertEquals(PlaybackState.ENDED, engine.playbackState.value)
        assertFalse(engine.isPlaying.value)
        assertEquals(60_000L, engine.timePosMs.value)

        // Reordered trailing time-pos must not pull timePosMs back below durationMs.
        fakeBridge.emitPropertyDouble("time-pos", 59.9)
        assertEquals(60_000L, engine.timePosMs.value)
    }

    @Test
    fun testRelease_resetsSurfaceAttachmentForSubsequentLoad() {
        engine.attachSurface(Any())
        assertTrue(engine.isSurfaceAttached)

        engine.release()
        assertFalse(engine.isSurfaceAttached)

        engine.load(TestUri("file:///tmp/after_release.mp4"))
        assertTrue(engine.state.value.session is SessionPhase.AwaitingSurface)
    }

    @Test
    fun testRenderBackendAndCoreInfo_propagateToEngineStateAndMediaInfo() = runTest {
        val freshBridge = FakeMpvNativeBridge()
        freshBridge.setProperty("libplacebo-version", "v7.401.0")
        val freshEngine = GyroPlayerEngine(context = testContext, bridge = freshBridge)
        try {
            freshEngine.configure(
                settings = dev.gyro.core.model.UserSettings(
                    renderBackend = dev.gyro.core.model.RENDER_BACKEND_GPU_NEXT
                )
            )
            freshEngine.warmUp()

            assertEquals(1, freshBridge.renderBackendResult)
            assertEquals(true, freshEngine.engineCoreInfo.value.isNativeInitialized)
            assertEquals(
                dev.gyro.core.model.RenderBackendMode.GPU_NEXT,
                freshEngine.engineCoreInfo.value.activeRenderBackend
            )
            assertEquals(
                dev.gyro.core.model.RenderBackendMode.GPU_NEXT,
                freshEngine.state.value.activeRenderBackend
            )

            val mediaInfo = freshEngine.queryMediaInfo()
            assertEquals("v7.401.0", mediaInfo.libplaceboVersion)
            assertEquals("gpu-next", mediaInfo.renderBackend)
        } finally {
            freshEngine.release()
        }
    }

    @Test
    fun refreshSubtitleFonts_clearsMissingListAndReloadsActiveSubtitle() {
        engine.warmUp()
        fakeBridge.properties["track-list/count"] = 1L
        fakeBridge.properties["track-list/0/id"] = 3L
        fakeBridge.properties["track-list/0/type"] = "sub"
        fakeBridge.properties["track-list/0/selected"] = true
        fakeBridge.emitFileLoaded()
        engine.trackManager.onEvent(MpvEvent.MissingSubtitleFont("FZLanTingHeiS-R-GB"))
        assertEquals(listOf("FZLanTingHeiS-R-GB"), engine.state.value.missingSubtitleFonts)

        engine.refreshSubtitleFonts()

        assertEquals(emptyList<String>(), engine.state.value.missingSubtitleFonts)
        assertEquals("3", fakeBridge.properties["sid"])
        assertTrue(fakeBridge.commands.any { it == listOf("sub-reload") })
    }
}
