package dev.gyro.engine.tracks

import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TrackAndChapterManagerTest {

    private lateinit var bridge: FakeMpvNativeBridge
    private lateinit var manager: TrackAndChapterManager

    @Before
    fun setUp() {
        bridge = FakeMpvNativeBridge()
        manager = TrackAndChapterManager(bridge)
    }

    @Test
    fun testInitialState() {
        assertTrue(manager.tracks.value.isEmpty())
        assertTrue(manager.chapters.value.isEmpty())
        assertEquals(-1, manager.currentChapter.value)
    }

    @Test
    fun testChapterParsing_multipleChapters() {
        bridge.properties["chapter-list/count"] = 3L
        bridge.properties["chapter-list/0/title"] = "Prologue"
        bridge.properties["chapter-list/0/time"] = 0.0
        bridge.properties["chapter-list/1/title"] = "The Journey"
        bridge.properties["chapter-list/1/time"] = 125.5
        bridge.properties["chapter-list/2/title"] = "Credits"
        bridge.properties["chapter-list/2/time"] = 600.0
        bridge.properties["chapter"] = 0L

        manager.refreshChapters()

        val chapters = manager.chapters.value
        assertEquals(3, chapters.size)
        assertEquals("Prologue", chapters[0].title)
        assertEquals(0L, chapters[0].timeMs)
        assertEquals("The Journey", chapters[1].title)
        assertEquals(125500L, chapters[1].timeMs)
        assertEquals("Credits", chapters[2].title)
        assertEquals(600000L, chapters[2].timeMs)
        assertEquals(0, manager.currentChapter.value)
    }

    @Test
    fun testTrackSelection() {
        manager.selectTrack(TrackType.AUDIO, 2)
        assertEquals("2", bridge.properties["aid"])

        manager.selectTrack(TrackType.AUDIO, 0)
        assertEquals("no", bridge.properties["aid"])

        manager.selectTrack(TrackType.SUBTITLE, 1)
        assertEquals("1", bridge.properties["sid"])

        manager.selectTrack(TrackType.SUBTITLE, 0)
        assertEquals("no", bridge.properties["sid"])
    }

    @Test
    fun testAddSubtitle() {
        manager.addSubtitle("/sdcard/sub.srt")
        assertTrue(bridge.hasCommand("sub-add", "/sdcard/sub.srt", "select"))

        manager.addSubtitle("/sdcard/sub_en.srt", select = false, title = "English")
        assertTrue(bridge.hasCommand("sub-add", "/sdcard/sub_en.srt", "auto", "English"))
    }

    @Test
    fun testAddAudioTrack() {
        manager.addAudioTrack("/sdcard/audio.mka")
        assertTrue(bridge.hasCommand("audio-add", "/sdcard/audio.mka", "select"))
    }

    @Test
    fun testClearChapters() {
        bridge.properties["chapter-list/count"] = 1L
        bridge.properties["chapter-list/0/title"] = "Intro"
        bridge.properties["chapter-list/0/time"] = 0.0
        manager.refreshChapters()
        assertEquals(1, manager.chapters.value.size)

        manager.clearChapters()
        assertTrue(manager.chapters.value.isEmpty())
        assertEquals(-1, manager.currentChapter.value)
    }

    @Test
    fun testClearTracksAndReset() {
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "audio"
        bridge.properties["track-list/0/title"] = "Stereo"
        manager.refreshTracks()
        assertEquals(1, manager.tracks.value.size)

        manager.clearTracks()
        assertTrue(manager.tracks.value.isEmpty())

        manager.refreshTracks()
        assertEquals(1, manager.tracks.value.size)
        manager.reset()
        assertTrue(manager.tracks.value.isEmpty())
        assertTrue(manager.chapters.value.isEmpty())
    }

    @Test
    fun testEndFile_clearsChaptersAndRetainsTracks() {
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "sub"
        bridge.properties["chapter-list/count"] = 1L
        bridge.properties["chapter-list/0/title"] = "Intro"
        manager.refreshTracks()
        manager.refreshChapters()
        assertEquals(1, manager.tracks.value.size)
        assertEquals(1, manager.chapters.value.size)

        manager.onEvent(dev.gyro.engine.MpvEvent.EndFile(dev.gyro.engine.MpvNativeBridge.EndReason.EOF))
        assertEquals(1, manager.tracks.value.size)
        assertTrue(manager.chapters.value.isEmpty())

        manager.reset()
        assertTrue(manager.tracks.value.isEmpty())
        assertTrue(manager.chapters.value.isEmpty())
    }

    // region Secondary subtitle (dual subtitles)

    private fun seedTwoSubtitleTracks(primaryId: Long = 1L) {
        bridge.properties["track-list/count"] = 2L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "sub"
        bridge.properties["track-list/0/title"] = "Chinese"
        bridge.properties["track-list/0/selected"] = primaryId == 1L
        bridge.properties["track-list/1/id"] = 2L
        bridge.properties["track-list/1/type"] = "sub"
        bridge.properties["track-list/1/title"] = "English"
        bridge.properties["track-list/1/selected"] = primaryId == 2L
        manager.refreshTracks()
    }

    @Test
    fun selectSecondarySubtitle_setsIdAndMirrorsState() {
        seedTwoSubtitleTracks()

        manager.selectSecondarySubtitle(2)

        assertEquals("2", bridge.properties["secondary-sid"])
        assertEquals(2, manager.secondarySubId.value)

        manager.selectSecondarySubtitle(0)

        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun selectSecondarySubtitle_rejectsPrimaryTrack() {
        seedTwoSubtitleTracks()

        manager.selectSecondarySubtitle(1)

        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun selectSecondarySubtitle_rejectsWhenPrimarySubtitleIsOff() {
        seedTwoSubtitleTracks(primaryId = 0L)

        manager.selectSecondarySubtitle(2)

        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun selectPrimarySubtitleOff_clearsSecondary() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        manager.selectTrack(TrackType.SUBTITLE, 0)

        assertEquals("no", bridge.properties["sid"])
        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun refreshTracks_clearsSecondaryWhenPrimarySubtitleIsOff() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        bridge.properties["track-list/0/selected"] = false
        bridge.properties["track-list/1/selected"] = false
        manager.refreshTracks()

        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun selectPrimarySubtitle_movesSecondaryOffTheSameTrack() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        manager.selectTrack(TrackType.SUBTITLE, 2)

        assertEquals("2", bridge.properties["sid"])
        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun refreshTracks_clearsSecondaryThatBecamePrimaryOnNextFile() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        // In the new file the same track number became the primary subtitle (mpv reuses track ids).
        bridge.properties["track-list/0/selected"] = false
        bridge.properties["track-list/1/selected"] = true
        manager.refreshTracks()

        assertEquals("no", bridge.properties["secondary-sid"])
        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun secondarySidPropertyWithoutValue_isTreatedAsOff() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        // Non-numeric values such as "no" reach PropertyChanged as MPV_FORMAT_NONE (no data).
        manager.onEvent(dev.gyro.engine.MpvEvent.PropertyChanged("secondary-sid"))

        assertEquals(0, manager.secondarySubId.value)
    }

    @Test
    fun reset_clearsSecondarySubtitleState() {
        seedTwoSubtitleTracks()
        manager.selectSecondarySubtitle(2)

        manager.reset()

        assertEquals(0, manager.secondarySubId.value)
    }

    // endregion

    // region Subtitle track kind detection (codec -> SubtitleTrackKind)

    @Test
    fun refreshTracks_classifiesSubtitleKindFromCodec() {
        seedTrackCodecs("subrip", "ass", "hdmv_pgs_subtitle", "dvb_subtitle")
        manager.refreshTracks()

        assertEquals(
            listOf(
                SubtitleTrackKind.TEXT_PLAIN,
                SubtitleTrackKind.TEXT_STYLED,
                SubtitleTrackKind.BITMAP,
                SubtitleTrackKind.BITMAP,
            ),
            manager.tracks.value.map { it.subtitleKind },
        )
        assertEquals("hdmv_pgs_subtitle", manager.tracks.value[2].codec)
    }

    @Test
    fun refreshTracks_blankOrUnknownCodecDefaultsToPlainText() {
        seedTrackCodecs(null, "mov_text")
        manager.refreshTracks()

        assertEquals(
            listOf(SubtitleTrackKind.TEXT_PLAIN, SubtitleTrackKind.TEXT_PLAIN),
            manager.tracks.value.map { it.subtitleKind },
        )
    }

    @Test
    fun subtitleKindFromCodec_isCaseInsensitiveAndCoversVobSub() {
        assertEquals(SubtitleTrackKind.TEXT_STYLED, SubtitleTrackKind.fromCodec("SSA"))
        assertEquals(SubtitleTrackKind.BITMAP, SubtitleTrackKind.fromCodec("VobSub"))
        assertEquals(SubtitleTrackKind.BITMAP, SubtitleTrackKind.fromCodec(" dvd_subtitle "))
        assertEquals(SubtitleTrackKind.TEXT_PLAIN, SubtitleTrackKind.fromCodec(""))
        assertEquals(SubtitleTrackKind.TEXT_PLAIN, SubtitleTrackKind.fromCodec(null))
        assertEquals(SubtitleTrackKind.TEXT_PLAIN, SubtitleTrackKind.fromCodec("webvtt"))
    }

    private fun seedTrackCodecs(vararg codecs: String?) {
        bridge.properties["track-list/count"] = codecs.size.toLong()
        codecs.forEachIndexed { index, codec ->
            bridge.properties["track-list/$index/id"] = (index + 1L)
            bridge.properties["track-list/$index/type"] = "sub"
            bridge.properties["track-list/$index/title"] = "Track $index"
            codec?.let { bridge.properties["track-list/$index/codec"] = it }
        }
    }

    @Test
    fun refreshTracks_parsesDemuxDurationSec() {
        bridge.properties["track-list/count"] = 2L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "audio"
        bridge.properties["track-list/0/demux-duration"] = 123.5
        bridge.properties["track-list/1/id"] = 2L
        bridge.properties["track-list/1/type"] = "sub"
        bridge.properties["track-list/1/demux-duration"] = -1.0

        manager.refreshTracks()

        assertEquals(123.5, manager.tracks.value[0].demuxDurationSec!!, 0.001)
        assertEquals(null, manager.tracks.value[1].demuxDurationSec)
    }

    @Test
    fun refreshTracks_parsesDemuxFpsAndDemuxBitrate() {
        bridge.properties["track-list/count"] = 2L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "video"
        bridge.properties["track-list/0/demux-fps"] = 23.976
        bridge.properties["track-list/0/demux-bitrate"] = 12_400_000L
        bridge.properties["track-list/1/id"] = 2L
        bridge.properties["track-list/1/type"] = "audio"
        bridge.properties["track-list/1/demux-fps"] = 0.0
        bridge.properties["track-list/1/demux-bitrate"] = -500L

        manager.refreshTracks()

        assertEquals(23.976, manager.tracks.value[0].demuxFps!!, 0.001)
        assertEquals(12_400_000L, manager.tracks.value[0].demuxBitrate)
        assertEquals(null, manager.tracks.value[1].demuxFps)
        assertEquals(null, manager.tracks.value[1].demuxBitrate)
    }

    @Test
    fun refreshEditionsAndSelectEdition_tracksHlsOrTsProgramsAndClearsOnEnd() {
        bridge.properties["edition-list/count"] = 2L
        bridge.properties["edition-list/0/id"] = 0L
        bridge.properties["edition-list/0/title"] = "1080p"
        bridge.properties["edition-list/0/default"] = true
        bridge.properties["edition-list/1/id"] = 1L
        bridge.properties["edition-list/1/title"] = "720p"
        bridge.properties["edition-list/1/default"] = false
        bridge.properties["current-edition"] = 0L

        manager.refreshEditions()

        assertEquals(2, manager.editions.value.size)
        assertEquals("1080p", manager.editions.value[0].title)
        assertEquals(true, manager.editions.value[0].isSelected)
        assertEquals(false, manager.editions.value[1].isSelected)

        manager.selectEdition(1)
        assertEquals(1L, bridge.properties["edition"])
        assertEquals(false, manager.editions.value[0].isSelected)
        assertEquals(true, manager.editions.value[1].isSelected)

        manager.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(dev.gyro.engine.MpvNativeBridge.Event.END_FILE)
        )
        assertEquals(0, manager.editions.value.size)
    }

    @Test
    fun refreshTracks_preservesLowerIdSecondarySubtitleWhenPrimaryHasHigherId() {
        bridge.properties["sid"] = 2L
        bridge.properties["track-list/count"] = 2L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "sub"
        bridge.properties["track-list/0/title"] = "English"
        bridge.properties["track-list/0/selected"] = true
        bridge.properties["track-list/1/id"] = 2L
        bridge.properties["track-list/1/type"] = "sub"
        bridge.properties["track-list/1/title"] = "Chinese"
        bridge.properties["track-list/1/selected"] = true

        manager.refreshTracks()
        manager.selectSecondarySubtitle(1)
        assertEquals(1, manager.secondarySubId.value)

        // Subsequent track refresh when mpv reports both tracks as selected must keep primary=2 and secondary=1.
        manager.refreshTracks()
        assertEquals(1, manager.secondarySubId.value)
        val tracks = manager.tracks.value
        assertFalse(tracks.first { it.id == 1 }.isSelected)
        assertTrue(tracks.first { it.id == 2 }.isSelected)
    }

    @Test
    fun missingSubtitleFonts_deduplicatesAndClearsOnTrackSwitchOrEnd() {
        manager.onEvent(dev.gyro.engine.MpvEvent.MissingSubtitleFont("Source Han Sans SC"))
        manager.onEvent(dev.gyro.engine.MpvEvent.MissingSubtitleFont("source han sans sc"))
        manager.onEvent(dev.gyro.engine.MpvEvent.MissingSubtitleFont("FZLanTingHeiS-R-GB"))
        manager.onEvent(dev.gyro.engine.MpvEvent.MissingSubtitleFont("   "))

        assertEquals(listOf("Source Han Sans SC", "FZLanTingHeiS-R-GB"), manager.missingSubtitleFonts.value)

        manager.selectTrack(TrackType.SUBTITLE, 2)
        assertEquals(emptyList<String>(), manager.missingSubtitleFonts.value)

        manager.onEvent(dev.gyro.engine.MpvEvent.MissingSubtitleFont("Arial"))
        assertEquals(listOf("Arial"), manager.missingSubtitleFonts.value)

        manager.onEvent(dev.gyro.engine.MpvEvent.Lifecycle(dev.gyro.engine.MpvNativeBridge.Event.END_FILE))
        assertEquals(emptyList<String>(), manager.missingSubtitleFonts.value)
    }

    @Test
    fun offloadedMetadataRefresh_coalescesBurstAndSkipsStaleEpoch() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val completed = java.util.concurrent.CountDownLatch(1)
        var trackListCountReads = 0
        val countingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun getLong(name: String): Long? {
                if (name == "track-list/count") trackListCountReads++
                return bridge.getLong(name)
            }
        }
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "video"

        val metadataQueue = dev.gyro.engine.SerialTaskQueue("TestMetadata")
        val offloaded = TrackAndChapterManager(
            bridge = countingBridge,
            store = dev.gyro.engine.state.PlaybackStore(),
            metadataQueue = metadataQueue,
            shouldOffloadMetadata = { true },
        )

        // Hold the metadata worker so the burst arrives while one refresh is already queued.
        metadataQueue.execute { gate.await(2, java.util.concurrent.TimeUnit.SECONDS) }

        val currentEpoch = bridge.currentEpoch()
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(
                id = dev.gyro.engine.MpvNativeBridge.Event.FILE_LOADED,
                epoch = currentEpoch,
            ),
        )
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(
                id = dev.gyro.engine.MpvNativeBridge.Event.TRACKS_CHANGED,
                epoch = currentEpoch,
            ),
        )
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(
                name = "track-list",
                epoch = currentEpoch,
            ),
        )

        // Enqueue a stale-epoch refresh before releasing the gate after advancing epoch.
        gate.countDown()
        metadataQueue.execute { completed.countDown() }
        assertTrue(completed.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, trackListCountReads)

        // Advance epoch and send a stale event; it must not scan track-list.
        val staleEpoch = currentEpoch
        bridge.nextEpoch()
        val staleGate = java.util.concurrent.CountDownLatch(1)
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(
                name = "track-list",
                epoch = staleEpoch,
            ),
        )
        metadataQueue.execute { staleGate.countDown() }
        assertTrue(staleGate.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, trackListCountReads)
    }

    @Test
    fun offloadedMetadataRefresh_upgradesPendingEpochAndRecoversAfterClearReset() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        var trackListCountReads = 0
        val countingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun getLong(name: String): Long? {
                if (name == "track-list/count") trackListCountReads++
                return bridge.getLong(name)
            }
        }
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "video"

        val metadataQueue = dev.gyro.engine.SerialTaskQueue("TestMetadataUpgrade")
        val offloaded = TrackAndChapterManager(
            bridge = countingBridge,
            store = dev.gyro.engine.state.PlaybackStore(),
            metadataQueue = metadataQueue,
            shouldOffloadMetadata = { true },
        )

        // Hold worker, enqueue stale epoch refresh, then advance epoch and enqueue new epoch.
        metadataQueue.execute { gate.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        val epoch1 = bridge.currentEpoch()
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(name = "track-list", epoch = epoch1),
        )
        val epoch2 = bridge.nextEpoch()
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(
                id = dev.gyro.engine.MpvNativeBridge.Event.FILE_LOADED,
                epoch = epoch2,
            ),
        )
        gate.countDown()
        metadataQueue.execute { done.countDown() }
        assertTrue(done.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, trackListCountReads)

        // Simulate release(): queue.clear() drops queued work before it runs, then reset() clears pending state.
        val gate2 = java.util.concurrent.CountDownLatch(1)
        val done2 = java.util.concurrent.CountDownLatch(1)
        metadataQueue.execute { gate2.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(name = "track-list", epoch = epoch2),
        )
        metadataQueue.clear()
        offloaded.reset()
        gate2.countDown()

        val epoch3 = bridge.nextEpoch()
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(name = "track-list", epoch = epoch3),
        )
        metadataQueue.execute { done2.countDown() }
        assertTrue(done2.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(2, trackListCountReads)
    }

    @Test
    fun offloadedMetadataRefresh_ignoresOutOfOrderStaleEpochAndDropsInFlightWriteAfterReset() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        var trackListCountReads = 0
        val countingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun getLong(name: String): Long? {
                if (name == "track-list/count") trackListCountReads++
                return bridge.getLong(name)
            }
        }
        bridge.properties["track-list/count"] = 1L
        bridge.properties["track-list/0/id"] = 1L
        bridge.properties["track-list/0/type"] = "video"

        val metadataQueue = dev.gyro.engine.SerialTaskQueue("TestMetadataStaleEpoch")
        val offloaded = TrackAndChapterManager(
            bridge = countingBridge,
            store = dev.gyro.engine.state.PlaybackStore(),
            metadataQueue = metadataQueue,
            shouldOffloadMetadata = { true },
        )

        // Hold worker, enqueue epoch2, then enqueue out-of-order stale epoch1; epoch2 must win.
        metadataQueue.execute { gate.await(2, java.util.concurrent.TimeUnit.SECONDS) }
        val epoch1 = bridge.currentEpoch()
        val epoch2 = bridge.nextEpoch()
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.Lifecycle(
                id = dev.gyro.engine.MpvNativeBridge.Event.FILE_LOADED,
                epoch = epoch2,
            ),
        )
        offloaded.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(name = "track-list", epoch = epoch1),
        )
        gate.countDown()
        metadataQueue.execute { done.countDown() }
        assertTrue(done.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, trackListCountReads)
        assertEquals(1, offloaded.tracks.value.size)

        // Block worker INSIDE refreshTracks() read, reset() concurrently, then let read finish.
        // The stale in-flight result must be discarded without repopulating tracks.
        val enteredRead = java.util.concurrent.CountDownLatch(1)
        val allowReadFinish = java.util.concurrent.CountDownLatch(1)
        val done2 = java.util.concurrent.CountDownLatch(1)
        val blockingBridge = object : dev.gyro.engine.MpvNativeBridge by bridge {
            override fun getPropertyString(name: String): String? {
                if (name == "track-list/0/type") {
                    enteredRead.countDown()
                    allowReadFinish.await(2, java.util.concurrent.TimeUnit.SECONDS)
                }
                return bridge.getPropertyString(name)
            }
        }
        val metadataQueue2 = dev.gyro.engine.SerialTaskQueue("TestMetadataInFlightReset")
        val offloaded2 = TrackAndChapterManager(
            bridge = blockingBridge,
            store = dev.gyro.engine.state.PlaybackStore(),
            metadataQueue = metadataQueue2,
            shouldOffloadMetadata = { true },
        )
        offloaded2.onEvent(
            dev.gyro.engine.MpvEvent.PropertyChanged(name = "track-list", epoch = epoch2),
        )
        assertTrue(enteredRead.await(2, java.util.concurrent.TimeUnit.SECONDS))
        offloaded2.reset()
        allowReadFinish.countDown()
        metadataQueue2.execute { done2.countDown() }
        assertTrue(done2.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(offloaded2.tracks.value.isEmpty())
    }

    // endregion
}
