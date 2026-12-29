package dev.gyro.core.aisubtitle

import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.LiveSubtitleCue
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextSubtitleTranslatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun translateDocument_cachesOutputAndSplitsPartialBatches() = runTest {
        val srt = (1..48).joinToString("\n\n") { idx ->
            val startSec = idx * 2
            val endSec = startSec + 1
            val s = "%02d".format(startSec % 60)
            val e = "%02d".format(endSec % 60)
            val min = "%02d".format(startSec / 60)
            val minE = "%02d".format(endSec / 60)
            "$idx\n00:$min:$s,000 --> 00:$minE:$e,000\nLine $idx"
        }
        val doc = TextSubtitleDocument.parse(srt, "test.srt")
        val calls = AtomicInteger(0)
        val translator = object : SubtitleTranslationEngine {
            override val id = "fake-cloud"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> = translate(cues, contextHistory, targetLanguage, null, emptyMap())

            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
                mediaTitle: String?,
                glossary: Map<String, String>,
            ): List<LiveSubtitleCue> {
                calls.incrementAndGet()
                val limit = if (cues.size > 1) cues.size - 1 else cues.size
                return cues.mapIndexed { i, cue ->
                    if (i < limit) cue.copy(translatedText = "译:${cue.originalText}") else cue
                }
            }
        }

        val cacheDir = tempFolder.newFolder("sub_cache")
        val progressUpdates = mutableListOf<Pair<Int, Int>>()
        val outFile: File = TextSubtitleTranslator.translateDocument(
            document = doc,
            translator = translator,
            targetLanguage = "zh-CN",
            bilingual = true,
            modelTag = "gpt-4o-mini",
            cacheDir = cacheDir,
            onProgress = { done, total -> progressUpdates += done to total },
        )

        assertTrue(outFile.isFile)
        val content = outFile.readText()
        assertTrue(content.contains("译:Line 1\nLine 1"))
        assertTrue(content.contains("译:Line 48\nLine 48"))
        assertEquals(48, progressUpdates.last().second)

        val callsAfterFirst = calls.get()
        assertTrue(callsAfterFirst >= 2)

        // Second run with identical parameters hits disk cache without calling translator.
        val cachedFile = TextSubtitleTranslator.translateDocument(
            document = doc,
            translator = translator,
            targetLanguage = "zh-CN",
            bilingual = true,
            modelTag = "gpt-4o-mini",
            cacheDir = cacheDir,
        )
        assertEquals(outFile.absolutePath, cachedFile.absolutePath)
        assertEquals(callsAfterFirst, calls.get())
    }

    @Test
    fun translateDocument_deduplicatesIdenticalLinesAndResetsSession() = runTest {
        val srt = """
            1
            00:00:01,000 --> 00:00:02,000
            Yes.

            2
            00:00:03,000 --> 00:00:04,000
            No.

            3
            00:00:05,000 --> 00:00:06,000
            Yes.

            4
            00:00:07,000 --> 00:00:08,000
            Yes.
        """.trimIndent()
        val doc = TextSubtitleDocument.parse(srt, "dup.srt")
        val translatedLines = mutableListOf<String>()
        val resetCount = AtomicInteger(0)
        val translator = object : SubtitleTranslationEngine {
            override val id = "dedup-local"
            override val backendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL
            override fun isAvailable() = true
            override fun resetSession() {
                resetCount.incrementAndGet()
            }

            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> = translate(cues, contextHistory, targetLanguage, null, emptyMap())

            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
                mediaTitle: String?,
                glossary: Map<String, String>,
            ): List<LiveSubtitleCue> {
                cues.forEach { translatedLines += it.originalText }
                return cues.map { it.copy(translatedText = "译:${it.originalText}") }
            }
        }

        val outFile = TextSubtitleTranslator.translateDocument(
            document = doc,
            translator = translator,
            targetLanguage = "zh-CN",
            bilingual = false,
            modelTag = "on_device",
            cacheDir = tempFolder.newFolder("dedup_cache"),
        )
        assertEquals(1, resetCount.get())
        assertEquals(listOf("Yes.", "No."), translatedLines)
        val rendered = outFile.readText()
        assertEquals(3, Regex("译:Yes\\.").findAll(rendered).count())
    }

    @Test
    fun translateDocument_extractsGlossaryOnLongTracksAndResumesFromPartialCheckpoint() = runTest {
        val srt = (1..50).joinToString("\n\n") { idx ->
            val startSec = idx * 2
            val endSec = startSec + 1
            val s = "%02d".format(startSec % 60)
            val e = "%02d".format(endSec % 60)
            val min = "%02d".format(startSec / 60)
            val minE = "%02d".format(endSec / 60)
            "$idx\n00:$min:$s,000 --> 00:$minE:$e,000\nKurumi says line $idx"
        }
        val doc = TextSubtitleDocument.parse(srt, "long.srt")
        val failOnLast = AtomicBoolean(true)
        val glossaryCalls = AtomicInteger(0)
        val receivedGlossaries = mutableListOf<Map<String, String>>()
        val translatedUniqueCount = AtomicInteger(0)

        val translator = object : SubtitleTranslationEngine {
            override val id = "resume-cloud"
            override val backendKind = AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
            override fun isAvailable() = true
            override suspend fun extractGlossary(
                sampleLines: List<String>,
                targetLanguage: String,
                mediaTitle: String?,
            ): Map<String, String> {
                glossaryCalls.incrementAndGet()
                return mapOf("Kurumi" to "胡桃")
            }

            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
            ): List<LiveSubtitleCue> = translate(cues, contextHistory, targetLanguage, null, emptyMap())

            override suspend fun translate(
                cues: List<LiveSubtitleCue>,
                contextHistory: List<LiveSubtitleCue>,
                targetLanguage: String,
                mediaTitle: String?,
                glossary: Map<String, String>,
            ): List<LiveSubtitleCue> {
                receivedGlossaries += glossary
                if (failOnLast.get() && cues.any { it.originalText.endsWith("50") }) {
                    error("simulated network drop")
                }
                translatedUniqueCount.addAndGet(cues.size)
                return cues.map { it.copy(translatedText = "胡桃说:${it.originalText}") }
            }
        }

        val cacheDir = tempFolder.newFolder("resume_cache")
        var failed = false
        try {
            TextSubtitleTranslator.translateDocument(
                document = doc,
                translator = translator,
                targetLanguage = "zh-CN",
                bilingual = false,
                modelTag = "gpt-4o-mini",
                cacheDir = cacheDir,
                mediaTitle = "FX Senshi Kurumi-chan",
            )
        } catch (_: Throwable) {
            failed = true
        }
        assertTrue(failed)
        assertEquals(1, glossaryCalls.get())
        assertTrue(receivedGlossaries.all { it["Kurumi"] == "胡桃" })

        val partialFiles = cacheDir.listFiles { f -> f.name.endsWith(".partial") }.orEmpty()
        assertEquals(1, partialFiles.size)
        val countBeforeResume = translatedUniqueCount.get()
        assertTrue(countBeforeResume in 1..49)

        // Second attempt recovers from .partial and only translates the remaining lines.
        failOnLast.set(false)
        val outFile = TextSubtitleTranslator.translateDocument(
            document = doc,
            translator = translator,
            targetLanguage = "zh-CN",
            bilingual = false,
            modelTag = "gpt-4o-mini",
            cacheDir = cacheDir,
            mediaTitle = "FX Senshi Kurumi-chan",
        )
        assertTrue(outFile.isFile)
        assertEquals(5, translatedUniqueCount.get() - countBeforeResume)
        assertTrue(outFile.readText().contains("胡桃说:Kurumi says line 50"))
        assertFalse(partialFiles.first().exists())
    }
}
