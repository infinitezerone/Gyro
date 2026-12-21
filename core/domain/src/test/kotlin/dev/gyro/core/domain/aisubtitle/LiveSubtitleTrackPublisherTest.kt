package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SrtFormatter
import dev.gyro.engine.api.controller.TrackController
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveSubtitleTrackPublisherTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeTrackController : TrackController {
        override val tracks = MutableStateFlow<List<TrackInfo>>(emptyList())
        override val chapters: StateFlow<List<ChapterInfo>> = MutableStateFlow(emptyList())
        override val currentChapter: StateFlow<Int> = MutableStateFlow(-1)
        override val secondarySubId: StateFlow<Int> = MutableStateFlow(-1)

        val added = mutableListOf<Triple<String, Boolean, String?>>()
        val reloaded = mutableListOf<Int?>()
        val removed = mutableListOf<Int?>()

        override fun selectTrack(type: TrackType, id: Int) = Unit
        override fun addAudioTrack(path: String) = Unit

        override fun addSubtitle(path: String, select: Boolean, title: String?) {
            added += Triple(path, select, title)
            tracks.value = listOf(
                TrackInfo(
                    id = 99,
                    type = TrackType.SUBTITLE,
                    title = title ?: "sub",
                    lang = null,
                    isSelected = select,
                ),
            )
        }

        override fun reloadSubtitle(id: Int?) {
            reloaded += id
        }

        override fun removeSubtitle(id: Int?) {
            removed += id
            tracks.value = emptyList()
        }
    }

    @Test
    fun srtFormatterParse_roundTripsBilingualAndMonolingual() {
        val cues = listOf(
            LiveSubtitleCue(1_250L, 3_500L, "こんにちは", "你好"),
            LiveSubtitleCue(4_000L, 6_000L, "ありがとう", null),
        )
        val bilingualSrt = SrtFormatter.format(cues, bilingual = true)
        val parsedBilingual = SrtFormatter.parse(bilingualSrt, bilingual = true)
        assertEquals(2, parsedBilingual.size)
        assertEquals("こんにちは", parsedBilingual[0].originalText)
        assertEquals("你好", parsedBilingual[0].translatedText)
        assertEquals(1_250L, parsedBilingual[0].startMs)
        assertEquals(3_500L, parsedBilingual[0].endMs)
        assertEquals("ありがとう", parsedBilingual[1].originalText)
        assertNull(parsedBilingual[1].translatedText)

        val monoSrt = SrtFormatter.format(cues, bilingual = false)
        val parsedMono = SrtFormatter.parse(monoSrt, bilingual = false)
        assertEquals("你好", parsedMono[0].originalText)
        assertNull(parsedMono[0].translatedText)
    }

    @Test
    fun publish_persistsSilentlyWithoutMpvReloadAndSecondPlayHydratesCache() {
        var nowMs = 10_000L
        val trackController = FakeTrackController()
        val cacheRoot = tempFolder.newFolder("cache")
        val publisher = LiveSubtitleTrackPublisher(
            cacheRootDir = cacheRoot,
            trackController = trackController,
            clockMs = { nowMs },
        )

        assertNull(publisher.prepareSession("file:///ep1.mkv|1|ja|zh-CN", bilingual = true))
        assertFalse(publisher.isMounted)

        val cue1 = LiveSubtitleCue(0L, 2_000L, "Line 1", "第一句")
        publisher.publish(listOf(cue1), listOf(0L to 5_000L), bilingual = true)
        assertFalse(publisher.isMounted)
        assertEquals(0, trackController.added.size)
        assertEquals(0, trackController.reloaded.size)

        val cue2 = LiveSubtitleCue(2_500L, 4_000L, "Line 2", "第二句")
        publisher.publish(listOf(cue1, cue2), listOf(0L to 10_000L), bilingual = true)
        assertEquals(0, trackController.reloaded.size)

        publisher.detach()
        assertFalse(publisher.isMounted)
        assertEquals(0, trackController.removed.size)

        // Second play of the same session hydrates cues & covered intervals from disk
        val secondPublisher = LiveSubtitleTrackPublisher(
            cacheRootDir = cacheRoot,
            trackController = trackController,
            clockMs = { nowMs },
        )
        val snapshot = secondPublisher.prepareSession("file:///ep1.mkv|1|ja|zh-CN", bilingual = true)
        assertNotNull(snapshot)
        assertEquals(2, snapshot!!.cues.size)
        assertEquals(listOf(0L to 10_000L), snapshot.coveredIntervals)
        assertFalse(secondPublisher.isMounted)
    }

    @Test
    fun monolingualDisplayStillPersistsOriginalAndTranslation() {
        val publisher = LiveSubtitleTrackPublisher(tempFolder.newFolder("mono"), FakeTrackController())
        publisher.prepareSession("mono", bilingual = false)
        publisher.publish(listOf(LiveSubtitleCue(0L, 2_000L, "source", "译文")), emptyList(), bilingual = false)
        val restored = publisher.prepareSession("mono", bilingual = false)!!.cues.single()
        assertEquals("source", restored.originalText)
        assertEquals("译文", restored.translatedText)
    }

    @Test
    fun cachedLegacyAsrTextIsNormalizedWhenHydrated() {
        val cacheRoot = tempFolder.newFolder("legacy-text")
        val publisher = LiveSubtitleTrackPublisher(cacheRoot, FakeTrackController())
        publisher.prepareSession("legacy", bilingual = true)
        publisher.publish(
            cues = listOf(
                LiveSubtitleCue(
                    startMs = 0L,
                    endMs = 2_000L,
                    originalText = "こ ん に ち は 。 こ ん",
                    translatedText = "你好",
                ),
            ),
            coveredIntervals = listOf(0L to 2_000L),
            bilingual = true,
        )

        val restored = LiveSubtitleTrackPublisher(cacheRoot, FakeTrackController())
            .prepareSession("legacy", bilingual = true)!!
            .cues
            .single()

        assertEquals("こんにちは。", restored.originalText)
        assertEquals("你好", restored.translatedText)
    }

    @Test
    fun unchangedCoverageIsNotWrittenAgain() {
        val root = tempFolder.newFolder("coverage")
        val publisher = LiveSubtitleTrackPublisher(root, FakeTrackController())
        publisher.prepareSession("coverage", bilingual = true)
        val covered = listOf(0L to 1000L)
        publisher.publish(listOf(LiveSubtitleCue(0, 500, "one")), covered, bilingual = true)
        val file = root.walkTopDown().single { it.extension == "covered" }
        assertTrue(file.setLastModified(1_700_000_000_000L))
        val timestamp = file.lastModified()
        publisher.publish(listOf(LiveSubtitleCue(0, 500, "one", "一")), covered, bilingual = true)
        assertEquals(timestamp, file.lastModified())
    }
}
