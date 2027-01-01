package dev.gyro.engine.video

import dev.gyro.core.model.HdrOutputMode
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.model.HdrDisplayCapabilities
import dev.gyro.engine.model.HdrDisplayCapabilities.HdrType
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.engine.state.PlaybackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VideoGeometryCoordinatorTest {

    /** A panel that understands HDR10 and HLG and claims 900 nits. */
    private val HDR_PANEL = HdrDisplayCapabilities(
        supportedHdrTypes = setOf(HdrType.HDR10, HdrType.HLG),
        peakLuminanceNits = 900f,
    )

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var coordinator: VideoGeometryCoordinator

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        coordinator = VideoGeometryCoordinator(bridge)
    }

    @Test
    fun testInitialState() {
        assertEquals(GeometrySessionState.Idle, coordinator.sessionState.value)
        assertFalse(coordinator.firstFrameRendered.value)
        assertFalse(coordinator.geometryReady.value)
        assertEquals(VideoDimensions(0, 0), coordinator.videoDimensions.value)
    }

    @Test
    fun testSwitchingSuppressesStaleVoParams() {
        // Given previous playback had 1920x1080 in VO
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        // When switch starts to a new video
        coordinator.onSwitchStarted("test://video2.mp4", 0L)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Switching)
        assertFalse(coordinator.firstFrameRendered.value)
        assertFalse(coordinator.geometryReady.value)

        // When VO fires stale property update at T+7ms
        coordinator.onVoParamsChanged()

        // Then stale VO dims must NOT be published
        assertEquals(VideoDimensions(0, 0), coordinator.videoDimensions.value)
        assertFalse(coordinator.geometryReady.value)
    }

    @Test
    fun testFileLoadedPublishesDemuxDimensionsImmediately() {
        coordinator.onSwitchStarted("test://vertical.mp4", 0L)

        // Given demuxer parsed vertical track (720x1570)
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 720L
        bridge.properties["track-list/0/demux-h"] = 1570L
        bridge.properties["track-list/0/demux-rotation"] = 0L

        // And VO still holds old horizontal dimensions (1920x1080)
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        // When FILE_LOADED arrives
        coordinator.onFileLoaded("test://vertical.mp4", hasVideo = true)

        // Then demux dimensions are prioritized!
        val state = coordinator.sessionState.value as GeometrySessionState.Demuxed
        assertEquals(720, state.dimensions.width)
        assertEquals(1570, state.dimensions.height)
        assertEquals(VideoDimensions(720, 1570), coordinator.videoDimensions.value)
        assertTrue(coordinator.geometryReady.value)
        // First frame is still waiting for decoder
        assertFalse(coordinator.firstFrameRendered.value)
    }

    @Test
    fun testFirstFramePresentedTransitionsToPresenting() {
        coordinator.onSwitchStarted("test://video.mp4", 0L)
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 1280L
        bridge.properties["track-list/0/demux-h"] = 720L
        coordinator.onFileLoaded("test://video.mp4", hasVideo = true)

        coordinator.onFirstFramePresented()

        val state = coordinator.sessionState.value as GeometrySessionState.Presenting
        assertEquals(VideoDimensions(1280, 720), state.dimensions)
        assertTrue(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.geometryReady.value)
    }

    @Test
    fun testDynamicAbrResolutionChangeWhenPresenting() {
        // Setup in Presenting state at 720p
        coordinator.onSwitchStarted("test://abr_stream.m3u8", 0L)
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 1280L
        bridge.properties["track-list/0/demux-h"] = 720L
        coordinator.onFileLoaded("test://abr_stream.m3u8", hasVideo = true)
        coordinator.onFirstFramePresented()

        // Dynamic ABR switches to 1080p
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L
        coordinator.onVoParamsChanged()

        // Authoritative VO update accepted during Presenting!
        assertEquals(VideoDimensions(1920, 1080), coordinator.videoDimensions.value)
    }

    @Test
    fun testAudioOnlyFile() {
        coordinator.onSwitchStarted("test://audio.mp3", 0L)
        coordinator.onFileLoaded("test://audio.mp3", hasVideo = false)

        assertTrue(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.geometryReady.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Presenting)
    }

    @Test
    fun testExpiredEpochEventIsSilentlyDropped() {
        // Advance the session (bridge-owned epoch) until epoch = 10
        repeat(10) { bridge.nextEpoch() }
        coordinator.onSwitchStarted("test://video2.mp4", 0L)
        assertEquals(10L, bridge.currentEpoch())
        assertFalse(coordinator.firstFrameRendered.value)

        // Old event from epoch 9 arrives
        coordinator.onEvent(dev.gyro.engine.MpvEvent.Lifecycle(dev.gyro.engine.MpvNativeBridge.Event.FIRST_FRAME, epoch = 9L))

        // Must be silently dropped, firstFrameRendered remains false!
        assertFalse(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Switching)

        // Valid event from epoch 10 arrives
        coordinator.onEvent(dev.gyro.engine.MpvEvent.Lifecycle(dev.gyro.engine.MpvNativeBridge.Event.FIRST_FRAME, epoch = 10L))

        // Now firstFrameRendered is true and state is Presenting!
        assertTrue(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Presenting)
    }

    @Test
    fun testSwitchResetsFirstFrameFromPreviousSession() {
        // Video 1 plays to a fully revealed state
        coordinator.onSwitchStarted("test://video1.mp4", 0L)
        coordinator.onFileLoaded("test://video1.mp4", hasVideo = true)
        coordinator.onFirstFramePresented()
        assertTrue(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Presenting)

        // Switching to video 2 must pull the first-frame flag back down IMMEDIATELY, before any
        // event of the new session arrives - otherwise the UI shutter would open over video 2
        // with video 1's stale buffer (the "corner jump" class).
        coordinator.onSwitchStarted("test://video2.mp4", 0L)
        assertFalse(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Switching)
    }

    @Test
    fun testPrewarmedDimensionsAreReadyBeforeFileLoads() {
        // Dimension pre-warm (bd223b4): playlist metadata flows in at switch start, so the UI
        // has the correct aspect BEFORE demux lands and the shutter can evaluate geometry
        // without waiting for the file to load.
        coordinator.onSwitchStarted("test://prewarmed.mp4", 0L, initialWidth = 1920, initialHeight = 1080)

        assertTrue(coordinator.geometryReady.value)
        assertEquals(VideoDimensions(1920, 1080), coordinator.videoDimensions.value)
        assertEquals(1920f / 1080f, coordinator.videoAspect.value, 0.001f)
        assertFalse(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Switching)
    }

    @Test
    fun testStartFileToGeometryToFirstFrameSequenceWithOutOfOrderArrival() {
        // 1. Simulate the previous video (1920x1080) stably Presenting
        coordinator.onSwitchStarted("test://video1.mp4", 0L)
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 1920L
        bridge.properties["track-list/0/demux-h"] = 1080L
        coordinator.onFileLoaded("test://video1.mp4", hasVideo = true)
        coordinator.onFirstFramePresented()

        assertEquals(VideoDimensions(1920, 1080), coordinator.videoDimensions.value)
        assertTrue(coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Presenting)

        // 2. Switch to a new video (portrait 720x1280), triggering START_FILE / onSwitchStarted
        bridge.nextEpoch()
        val newEpoch = bridge.currentEpoch()
        coordinator.onSwitchStarted("test://vertical_reel.mp4", 0L)

        // Timing invariant 1: first-frame flag and size-ready state must drop immediately so no stale first frame from the old video leaks
        assertFalse("换片开始必须立即拉低首帧状态", coordinator.firstFrameRendered.value)
        assertFalse("换片开始必须重置几何就绪状态", coordinator.geometryReady.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Switching)

        // 3. Out-of-order arrival: a leftover VO property from the previous video arrives at T+5ms
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L
        coordinator.onVoParamsChanged()

        // Timing invariant 2: old VO properties must be fully suppressed in Switching, size must not be published
        assertEquals(VideoDimensions(0, 0), coordinator.videoDimensions.value)
        assertFalse(coordinator.geometryReady.value)
        assertFalse(coordinator.firstFrameRendered.value)

        // 4. The new video's demuxer size is ready and FILE_LOADED fires
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 720L
        bridge.properties["track-list/0/demux-h"] = 1280L
        coordinator.onFileLoaded("test://vertical_reel.mp4", hasVideo = true)

        // Timing invariant 3: demux size established and the state machine enters Demuxed, but the first frame must still wait for decode
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Demuxed)
        assertEquals(VideoDimensions(720, 1280), coordinator.videoDimensions.value)
        assertTrue(coordinator.geometryReady.value)
        assertFalse("首帧仍未绘制，不得提前置 true", coordinator.firstFrameRendered.value)

        // 5. A stale first-frame event from the previous epoch arrives (FIRST_FRAME delayed by the old video's old epoch)
        coordinator.onEvent(dev.gyro.engine.MpvEvent.Lifecycle(
            dev.gyro.engine.MpvNativeBridge.Event.FIRST_FRAME,
            epoch = newEpoch - 1
        ))
        // Timing invariant 4: expired-epoch events must be dropped
        assertFalse("过期纪元事件不得放行首帧", coordinator.firstFrameRendered.value)
        assertTrue(coordinator.sessionState.value is GeometrySessionState.Demuxed)

        // 6. The real first frame is drawn and presented in the new epoch
        coordinator.onEvent(dev.gyro.engine.MpvEvent.Lifecycle(
            dev.gyro.engine.MpvNativeBridge.Event.FIRST_FRAME,
            epoch = newEpoch
        ))

        // Timing invariant 5: state machine enters Presenting, first frame presented, geometry complete with the new size
        assertTrue("新纪元首帧成功放行", coordinator.firstFrameRendered.value)
        val presentingState = coordinator.sessionState.value as GeometrySessionState.Presenting
        assertEquals(VideoDimensions(720, 1280), presentingState.dimensions)
    }

    @Test
    fun testHdrStateSuppressedDuringSwitchAndResetToSdr() {
        // 1. Simulate the previous video as HLG HDR in a normal Presenting state
        coordinator.setDisplayCapabilities(HDR_PANEL)
        coordinator.onSwitchStarted("test://hdr_video.mp4", 0L)
        bridge.properties["video-params/gamma"] = "hlg"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-w"] = 1920L
        bridge.properties["track-list/0/demux-h"] = 1080L
        coordinator.onFileLoaded("test://hdr_video.mp4", hasVideo = true)
        coordinator.onFirstFramePresented()

        // Verify HDR is lit
        assertTrue(coordinator.isHdr.value)
        assertEquals("HLG", coordinator.hdrFormat.value)
        assertEquals("pq", bridge.properties["hdr-output"])

        // 2. Switch to an SDR video (onSwitchStarted switch start)
        coordinator.onSwitchStarted("test://sdr_video.mp4", 0L)

        // Timing invariant 1: the switch start must immediately reset HDR UI state and actively set the underlying hdr-output back to "no"
        assertFalse("换片开始必须立即拉低 isHdr", coordinator.isHdr.value)
        assertEquals("", coordinator.hdrFormat.value)
        assertEquals("no", bridge.properties["hdr-output"])
        assertEquals("auto", bridge.properties["target-trc"])
        assertEquals("auto", bridge.properties["target-prim"])

        // 3. Simulate the switch vacuum: a leftover HLG VO property arrives again at T+5ms
        bridge.properties["video-params/gamma"] = "hlg"
        coordinator.onVoParamsChanged()

        // Timing invariant 2: during Switching, even a leftover hlg property must be strictly suppressed!
        assertFalse("换片真空期内旧 HDR 属性不得翻转状态", coordinator.isHdr.value)
        assertEquals("", coordinator.hdrFormat.value)
        assertEquals("no", bridge.properties["hdr-output"])

        // 4. The new SDR video finishes loading (onFileLoaded); its gamma is standard sdr
        bridge.properties["video-params/gamma"] = "bt.709"
        bridge.properties["video-params/colormatrix"] = "bt.709"
        coordinator.onFileLoaded("test://sdr_video.mp4", hasVideo = true)

        // Timing invariant 3: after the new video loads, the real verdict is SDR, never misjudged as HDR
        assertFalse("新视频装载后稳定为 SDR", coordinator.isHdr.value)
        assertEquals("", coordinator.hdrFormat.value)
        assertEquals("no", bridge.properties["hdr-output"])
    }

    @Test
    fun testHdrOutputPublishesReportedPanelPeakAsTargetPeak() {
        coordinator.setDisplayCapabilities(HdrDisplayCapabilities(setOf(HdrType.HDR10), 900f))
        coordinator.onSwitchStarted("test://hlg.mp4", 0L)
        bridge.properties["video-params/gamma"] = "hlg"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["track-list/count"] = 0L
        coordinator.onFileLoaded("test://hlg.mp4", hasVideo = true)

        assertTrue("HDR 应当被点亮", coordinator.isHdr.value)
        assertEquals("pq", bridge.properties["target-trc"])
        assertEquals("bt.2020", bridge.properties["target-prim"])
        // Without a peak level mpv tone-maps once before encoding PQ, flattening contrast
        assertEquals(900.0, (bridge.properties["target-peak"] as Number).toDouble(), 0.01)
    }

    @Test
    fun testHdrOutputDegradesToSdrToneMappingWhenPqSurfaceUnsupported() {
        // The driver does not declare EGL_EXT_gl_colorspace_bt2020_pq: requesting a PQ surface silently falls back to SDR,
        // and cramming PQ code values into an SDR buffer is worse, so we must downgrade proactively.
        coordinator.setDisplayCapabilities(HDR_PANEL)
        bridge.hdrColorSpaceSupportResult = HdrColorSpaceSupport(pq = false)
        coordinator.onSwitchStarted("test://hlg.mp4", 0L)
        bridge.properties["video-params/gamma"] = "hlg"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["track-list/count"] = 0L
        coordinator.onFileLoaded("test://hlg.mp4", hasVideo = true)

        assertFalse("PQ surface 不可用时不得声称 HDR", coordinator.isHdr.value)
        assertEquals("HLG", coordinator.hdrFormat.value)
        assertEquals("no", bridge.properties["hdr-output"])
        assertEquals("auto", bridge.properties["target-trc"])
        // AUTO keeps the engine's configured curve; in standard mode it is "auto".
        assertEquals("auto", bridge.properties["tone-mapping"])
        // And it must not hand the panel's HDR peak to an SDR tone mapper.
        assertEquals("auto", bridge.properties["target-peak"])
    }

    @Test
    fun testHlgPreferenceTakesEffectOnlyWhenThePanelAndDriverBothUnderstandHlg() {
        coordinator.setDisplayCapabilities(HDR_PANEL)
        bridge.hdrColorSpaceSupportResult = HdrColorSpaceSupport(pq = true, hlg = true)
        coordinator.setHdrOutputMode(HdrOutputMode.HLG)
        coordinator.onSwitchStarted("test://hlg.mp4", 0L)
        bridge.properties["video-params/gamma"] = "hlg"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["track-list/count"] = 0L
        coordinator.onFileLoaded("test://hlg.mp4", hasVideo = true)

        assertTrue(coordinator.isHdr.value)
        // The user chose HLG and both ends support it: this time it is no longer hardcoded to pq
        assertEquals("hlg", bridge.properties["hdr-output"])
        assertEquals("hlg", bridge.properties["target-trc"])
        assertEquals("auto", bridge.properties["target-peak"])
    }

    @Test
    fun testRegisterObservers_observesTrackList() {
        coordinator.registerObservers()
        assertTrue(bridge.isPropertyObserved("track-list", MpvNativeBridge.Format.NONE))
    }

    @Test
    fun testDoviTrackCache_avoidsRescanningTracksOnGeometryEventsAndRefreshesOnTrackListChange() {
        var trackListScanCount = 0
        val countingBridge = object : MpvNativeBridge by bridge {
            override fun getPropertyLong(name: String): Long? {
                if (name == "track-list/count") trackListScanCount++
                return bridge.getPropertyLong(name)
            }

            override fun getLong(name: String): Long? {
                if (name == "track-list/count") trackListScanCount++
                return bridge.getLong(name)
            }
        }
        val coord = VideoGeometryCoordinator(countingBridge)
        coord.registerObservers()

        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/codec"] = "hevc"
        bridge.properties["track-list/0/demux-w"] = 1920L
        bridge.properties["track-list/0/demux-h"] = 1080L
        bridge.properties["video-params/gamma"] = "pq"
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        coord.setDisplayCapabilities(HDR_PANEL)
        coord.onSwitchStarted("test://hdr10.mkv", 0L)
        coord.onFileLoaded("test://hdr10.mkv", hasVideo = true)
        assertTrue(coord.isHdr.value)
        assertEquals("HDR10", coord.hdrFormat.value)

        // Reset counter after initial file load; subsequent dimension events must reuse cached track scan
        trackListScanCount = 0
        repeat(5) {
            coord.onEvent(MpvEvent.LongProperty("width", 1920L, bridge.currentEpoch()))
            coord.onEvent(MpvEvent.LongProperty("height", 1080L, bridge.currentEpoch()))
            coord.onEvent(MpvEvent.LongProperty("dwidth", 1920L, bridge.currentEpoch()))
            coord.onEvent(MpvEvent.LongProperty("dheight", 1080L, bridge.currentEpoch()))
            coord.onEvent(MpvEvent.PropertyChanged("video-out-params", bridge.currentEpoch()))
        }
        assertEquals(0, trackListScanCount)

        // When track-list changes to Profile 5 Dolby Vision, cache refreshes and disables PQ lighting
        bridge.properties["track-list/0/codec"] = "dvhe"
        bridge.properties["video-params/colormatrix"] = "dolbyvision"
        coord.onEvent(MpvEvent.PropertyChanged("track-list", bridge.currentEpoch()))
        assertEquals(1, trackListScanCount)
        assertEquals("Dolby Vision", coord.hdrFormat.value)
        assertFalse(coord.isHdr.value)

        // TRACKS_CHANGED also refreshes cached Dolby Vision state
        bridge.properties["track-list/0/codec"] = "hevc"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        coord.onEvent(MpvEvent.Lifecycle(MpvNativeBridge.Event.TRACKS_CHANGED, bridge.currentEpoch()))
        assertEquals(2, trackListScanCount)
        assertEquals("HDR10", coord.hdrFormat.value)
        assertTrue(coord.isHdr.value)

        // Reset clears cache so standalone updateHdrState computes once and reuses
        coord.reset()
        trackListScanCount = 0
        coord.onVoParamsChanged()
        coord.onVoParamsChanged()
        assertEquals(1, trackListScanCount)
        assertTrue(coord.isHdr.value)
        assertEquals("HDR10", coord.hdrFormat.value)
    }

    @Test
    fun testVideoRotation_normalizesAndDispatchesToMpv() {
        assertEquals(0, coordinator.videoRotation.value)

        coordinator.setVideoRotation(90)
        assertEquals(90, coordinator.videoRotation.value)
        assertEquals(90L, bridge.properties["video-rotate"])

        coordinator.setVideoRotation(180)
        assertEquals(180, coordinator.videoRotation.value)
        assertEquals(180L, bridge.properties["video-rotate"])

        // Normalizes angle > 360 and snaps to nearest 90
        coordinator.setVideoRotation(450)
        assertEquals(90, coordinator.videoRotation.value)

        coordinator.setVideoRotation(0)
        assertEquals(0, coordinator.videoRotation.value)
        assertEquals(0L, bridge.properties["video-rotate"])
    }

    @Test
    fun testVideoHFlip_updatesStateFlow() {
        assertFalse(coordinator.videoHFlip.value)

        coordinator.setVideoHFlip(true)
        assertTrue(coordinator.videoHFlip.value)

        coordinator.setVideoHFlip(false)
        assertFalse(coordinator.videoHFlip.value)
    }

    @Test
    fun testReset_clearsRotationAndFlip() {
        coordinator.setResizeMode(ResizeMode.CROP)
        coordinator.setVideoRotation(90)
        coordinator.setVideoHFlip(true)
        assertEquals(ResizeMode.CROP, coordinator.resizeMode.value)
        assertEquals(90, coordinator.videoRotation.value)
        assertTrue(coordinator.videoHFlip.value)

        coordinator.reset()
        assertEquals(ResizeMode.FIT, coordinator.resizeMode.value)
        assertEquals(0, coordinator.videoRotation.value)
        assertFalse(coordinator.videoHFlip.value)
        assertEquals(0L, bridge.properties["video-rotate"])
    }

    @Test
    fun testFileEnded_preservesSessionScopedResizeModeAndHFlip() {
        coordinator.setResizeMode(ResizeMode.STRETCH)
        coordinator.setVideoHFlip(true)
        coordinator.setVideoRotation(90)

        // Both EOF and ERROR end-of-file events keep session-scoped geometry intact
        coordinator.onEvent(
            MpvEvent.EndFile(
                reason = MpvNativeBridge.EndReason.EOF,
                error = 0,
                epoch = bridge.currentEpoch(),
            ),
        )
        assertEquals(ResizeMode.STRETCH, coordinator.resizeMode.value)
        assertTrue(coordinator.videoHFlip.value)
        assertEquals(0, coordinator.videoRotation.value)

        coordinator.onFileEnded()
        assertEquals(ResizeMode.STRETCH, coordinator.resizeMode.value)
        assertTrue(coordinator.videoHFlip.value)

        // Leaving the player session resets both
        coordinator.reset()
        assertEquals(ResizeMode.FIT, coordinator.resizeMode.value)
        assertFalse(coordinator.videoHFlip.value)
    }

    @Test
    fun testDolbyVisionCompatibleBaseLayerPassesThroughWhileIctcpFolds() {
        coordinator.setDisplayCapabilities(HDR_PANEL)
        bridge.hdrColorSpaceSupportResult = HdrColorSpaceSupport(pq = true, hlg = true)
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/codec"] = "dvhe"
        bridge.properties["track-list/0/demux-w"] = 1920L
        bridge.properties["track-list/0/demux-h"] = 1080L
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        // Profile 5 (ICtCp): must still fold to SDR
        bridge.properties["video-params/colormatrix"] = "dolbyvision"
        bridge.properties["video-params/gamma"] = "pq"
        coordinator.onSwitchStarted("test://dv_p5.mkv", 0L)
        coordinator.onFileLoaded("test://dv_p5.mkv", hasVideo = true)
        assertEquals("Dolby Vision", coordinator.hdrFormat.value)
        assertFalse(coordinator.isHdr.value)
        assertEquals("no", bridge.properties["hdr-output"])

        // Profile 8.1 (PQ base layer): pass through HDR10 PQ
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["video-params/gamma"] = "pq"
        coordinator.onSwitchStarted("test://dv_p81.mkv", 0L)
        coordinator.onFileLoaded("test://dv_p81.mkv", hasVideo = true)
        assertEquals("HDR10", coordinator.hdrFormat.value)
        assertTrue(coordinator.isHdr.value)
        assertEquals("pq", bridge.properties["hdr-output"])

        // Profile 8.4 (HLG base layer): pass through HLG
        bridge.properties["track-list/0/codec"] = "dvh1"
        bridge.properties["video-params/gamma"] = "hlg"
        coordinator.onSwitchStarted("test://dv_p84.mov", 0L)
        coordinator.onFileLoaded("test://dv_p84.mov", hasVideo = true)
        assertEquals("HLG", coordinator.hdrFormat.value)
        assertTrue(coordinator.isHdr.value)
        assertEquals("hlg", bridge.properties["hdr-output"])
    }

    @Test
    fun testHdrComputePeak_autoOnHighQualityFoldAndNoOnPassThrough() {
        val store = PlaybackStore()
        store.update { it.copy(highQualityRendering = true) }
        val coord = VideoGeometryCoordinator(bridge, store)
        coord.setDisplayCapabilities(HDR_PANEL)
        bridge.properties["track-list/count"] = 0L
        bridge.properties["video-params/gamma"] = "pq"
        bridge.properties["video-params/colormatrix"] = "bt.2020-ncl"
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        coord.onSwitchStarted("test://hdr10.mkv", 0L)
        coord.onFileLoaded("test://hdr10.mkv", hasVideo = true)
        assertTrue(coord.isHdr.value)
        assertEquals("no", bridge.properties["hdr-compute-peak"])

        coord.setHdrOutputMode(HdrOutputMode.SDR)
        assertFalse(coord.isHdr.value)
        assertEquals("auto", bridge.properties["hdr-compute-peak"])
    }

    @Test
    fun testTracksChangedDuringSwitchingSkipsTrackListScan() {
        var trackListScans = 0
        val countingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun getLong(name: String): Long? {
                if (name == "track-list/count") trackListScans++
                return bridge.getLong(name)
            }
        }
        val coord = VideoGeometryCoordinator(countingBridge, PlaybackStore())
        coord.onSwitchStarted("test://next.mkv", 0L)

        coord.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(
                id = dev.gyro.engine.MpvNativeBridge.Event.TRACKS_CHANGED,
                epoch = countingBridge.currentEpoch(),
            ),
        )
        coord.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(
                name = "track-list",
                epoch = countingBridge.currentEpoch(),
            ),
        )
        assertEquals(0, trackListScans)
    }

    @Test
    fun testOnEngineInitializedSeedsToneMappingAndSkipsRedundantWrite() {
        var toneMappingWrites = 0
        val trackingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun setPropertyString(name: String, value: String) {
                if (name == "tone-mapping") toneMappingWrites++
                bridge.setPropertyString(name, value)
            }
        }
        val store = PlaybackStore()
        val coord = VideoGeometryCoordinator(trackingBridge, store)
        coord.onEngineInitialized(dev.gyro.core.model.UserSettings(), emptyMap())

        bridge.properties["track-list/count"] = 0L
        bridge.properties["video-params/gamma"] = "bt.1886"
        bridge.properties["video-params/colormatrix"] = "bt.709"
        bridge.properties["video-out-params/dw"] = 1920L
        bridge.properties["video-out-params/dh"] = 1080L

        coord.onSwitchStarted("test://sdr.mp4", 0L)
        coord.onFileLoaded("test://sdr.mp4", hasVideo = true)
        assertEquals(0, toneMappingWrites)

        coord.setToneMappingAlgorithm(dev.gyro.core.model.ToneMappingAlgorithm.SPLINE)
        assertEquals(1, toneMappingWrites)
        assertEquals("spline", bridge.properties["tone-mapping"])
    }

    @Test
    fun testOnConfigChangedSyncsAppliedToneMapping() {
        var toneMappingWrites = 0
        val trackingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun setPropertyString(name: String, value: String) {
                if (name == "tone-mapping") toneMappingWrites++
                bridge.setPropertyString(name, value)
            }
        }
        val coord = VideoGeometryCoordinator(trackingBridge, PlaybackStore())
        coord.onEngineInitialized(dev.gyro.core.model.UserSettings(), emptyMap())

        coord.onConfigChanged(
            previousSettings = dev.gyro.core.model.UserSettings(),
            newSettings = dev.gyro.core.model.UserSettings(toneMappingAlgorithm = "spline"),
            previousUserOptions = emptyMap(),
            newUserOptions = emptyMap(),
        )
        coord.setToneMappingAlgorithm(dev.gyro.core.model.ToneMappingAlgorithm.AUTO)
        assertEquals(1, toneMappingWrites)
        assertEquals("auto", bridge.properties["tone-mapping"])

        coord.onConfigChanged(
            previousSettings = dev.gyro.core.model.UserSettings(),
            newSettings = dev.gyro.core.model.UserSettings(),
            previousUserOptions = emptyMap(),
            newUserOptions = mapOf("tone-mapping" to "bt.2390"),
        )
        coord.setToneMappingAlgorithm(dev.gyro.core.model.ToneMappingAlgorithm.AUTO)
        assertEquals(2, toneMappingWrites)
        assertEquals("auto", bridge.properties["tone-mapping"])
    }
}
