package dev.gyro.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSubtitleModelsTest {

    @Test
    fun audioPcmSegment_usesContentBasedEqualityForPcmBytes() {
        val a = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 3))
        val b = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 3))
        val c = AudioPcmSegment(0L, 1_000L, pcm16 = byteArrayOf(1, 2, 4))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    @Test
    fun srtFormatter_formatsBilingualCommittedCuesAndSkipsProvisionalOrBlank() {
        val cues = listOf(
            LiveSubtitleCue(
                startMs = 65_500L,
                endMs = 68_250L,
                originalText = "Hello world",
                translatedText = "你好，世界",
            ),
            LiveSubtitleCue(
                startMs = 5_000L,
                endMs = 6_500L,
                originalText = "Provisional draft",
                isProvisional = true,
            ),
            LiveSubtitleCue(
                startMs = 1_000L,
                endMs = 3_000L,
                originalText = "First line",
            ),
            LiveSubtitleCue(
                startMs = 10_000L,
                endMs = 12_000L,
                originalText = "   ",
            ),
        )

        val expectedBilingual = buildString {
            append("1\n00:00:01,000 --> 00:00:03,000\nFirst line\n\n")
            append("2\n00:01:05,500 --> 00:01:08,250\n你好，世界\nHello world\n\n")
        }
        assertEquals(expectedBilingual, SrtFormatter.format(cues, bilingual = true))

        val expectedMonolingual = buildString {
            append("1\n00:00:01,000 --> 00:00:03,000\nFirst line\n\n")
            append("2\n00:01:05,500 --> 00:01:08,250\n你好，世界\n\n")
        }
        assertEquals(expectedMonolingual, SrtFormatter.format(cues, bilingual = false))
    }

    @Test
    fun aiSubtitleSettings_sanitizesClampsAndResolvesTranslationFallback() {
        val raw = AiSubtitleSettings(
            enabled = true,
            asrBaseUrl = "  https://api.groq.com/openai/v1  ",
            asrApiKey = "  gsk_123  ",
            asrModel = "  whisper-large-v3  ",
            translationEnabled = true,
            translationBaseUrl = "   ",
            translationApiKey = "",
            translationModel = "  llama-3.3-70b  ",
            sourceLanguage = "  ",
            targetLanguage = "  zh-CN  ",
            lookaheadWindowMs = 999_999L,
            chunkDurationMs = 500L,
            contextWindowLines = 42,
        )

        val clean = raw.sanitized()
        assertEquals("https://api.groq.com/openai/v1", clean.asrBaseUrl)
        assertEquals("gsk_123", clean.asrApiKey)
        assertEquals("whisper-large-v3", clean.asrModel)
        assertEquals("https://api.groq.com/openai/v1", clean.effectiveTranslationBaseUrl)
        assertEquals("gsk_123", clean.effectiveTranslationApiKey)
        assertEquals("auto", clean.sourceLanguage)
        assertEquals("zh-CN", clean.targetLanguage)
        assertEquals(AiSubtitleSettings.MAX_LOOKAHEAD_WINDOW_MS, clean.lookaheadWindowMs)
        assertEquals(AiSubtitleSettings.MIN_CHUNK_DURATION_MS, clean.chunkDurationMs)
        assertEquals(AiSubtitleSettings.MAX_CONTEXT_WINDOW_LINES, clean.contextWindowLines)

        val runtimeOn = clean.toRuntimeConfig()
        assertEquals("zh-CN", runtimeOn.targetLanguage)
        assertEquals(AiSubtitleSettings.MAX_LOOKAHEAD_WINDOW_MS, runtimeOn.lookaheadWindowMs)

        val runtimeOff = clean.copy(translationEnabled = false).toRuntimeConfig()
        assertNull(runtimeOff.targetLanguage)
    }

    @Test
    fun userSettingsJson_backwardsCompatibleWhenAiSubtitleIsAbsent() {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val legacyJson = """{"autoResume":false,"seekStepSeconds":15}"""
        val decoded = json.decodeFromString(UserSettings.serializer(), legacyJson)

        assertFalse(decoded.autoResume)
        assertEquals(15, decoded.seekStepSeconds)
        assertFalse(decoded.aiSubtitle.enabled)
        assertEquals(AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL, decoded.aiSubtitle.asrBaseUrl)
        assertTrue(decoded.aiSubtitle.translationEnabled)

        val roundTrip = json.decodeFromString(
            UserSettings.serializer(),
            json.encodeToString(
                UserSettings.serializer(),
                decoded.copy(aiSubtitle = decoded.aiSubtitle.copy(enabled = true, asrApiKey = "sk-test")),
            ),
        )
        assertTrue(roundTrip.aiSubtitle.enabled)
        assertEquals("sk-test", roundTrip.aiSubtitle.asrApiKey)
    }

    @Test
    fun isSameLanguageFamily_recognizesChineseLabelsAndDistinguishesEnglish() {
        assertTrue(isSameLanguageFamily("繁体&英语", "zh-CN"))
        assertTrue(isSameLanguageFamily("简体", "zh-CN"))
        assertTrue(isSameLanguageFamily("中文", "zh-TW"))
        assertFalse(isSameLanguageFamily("English", "zh-CN"))
        assertFalse(isSameLanguageFamily("英语", "zh-CN"))
    }
}
