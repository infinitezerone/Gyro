package dev.gyro.feature.player.component.sheet.panels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OnlineSubtitleLanguageFilterTest {

    private val zhLocale = Locale.SIMPLIFIED_CHINESE

    @Test
    fun chineseVariantsNormalizeToSingleChineseLabel() {
        val zhLabel = Locale.forLanguageTag("zh").getDisplayLanguage(zhLocale)
        assertEquals(setOf(zhLabel), normalizeSubtitleLanguages(listOf("简体"), zhLocale))
        assertEquals(setOf(zhLabel), normalizeSubtitleLanguages(listOf("繁体"), zhLocale))
        assertEquals(setOf(zhLabel), normalizeSubtitleLanguages(listOf("zh-CN"), zhLocale))
        assertEquals(setOf(zhLabel), normalizeSubtitleLanguages(listOf("chs", "cht"), zhLocale))
    }

    @Test
    fun bilingualSubtitlesMatchBothChineseAndEnglish() {
        val zhLabel = Locale.forLanguageTag("zh").getDisplayLanguage(zhLocale)
        val enLabel = Locale.forLanguageTag("en").getDisplayLanguage(zhLocale)
        assertEquals(setOf(zhLabel, enLabel), normalizeSubtitleLanguages(listOf("双语"), zhLocale))
        assertEquals(setOf(zhLabel, enLabel), normalizeSubtitleLanguages(listOf("中英"), zhLocale))
        assertEquals(setOf(zhLabel, enLabel), normalizeSubtitleLanguages(listOf("简体", "英文"), zhLocale))
    }

    @Test
    fun nonZhEnLanguagesProduceDistinctLocalizedLabels() {
        val jaLabel = Locale.forLanguageTag("ja").getDisplayLanguage(zhLocale)
        val koLabel = Locale.forLanguageTag("ko").getDisplayLanguage(zhLocale)
        val frLabel = Locale.forLanguageTag("fr").getDisplayLanguage(zhLocale)
        val esLabel = Locale.forLanguageTag("es").getDisplayLanguage(zhLocale)
        val deLabel = Locale.forLanguageTag("de").getDisplayLanguage(zhLocale)

        assertEquals(setOf(jaLabel), normalizeSubtitleLanguages(listOf("ja"), zhLocale))
        assertEquals(setOf(jaLabel), normalizeSubtitleLanguages(listOf("日语"), zhLocale))
        assertEquals(setOf(koLabel), normalizeSubtitleLanguages(listOf("ko"), zhLocale))
        assertEquals(setOf(frLabel), normalizeSubtitleLanguages(listOf("fre"), zhLocale))
        assertEquals(setOf(esLabel), normalizeSubtitleLanguages(listOf("es"), zhLocale))
        assertEquals(setOf(deLabel), normalizeSubtitleLanguages(listOf("deu"), zhLocale))
    }

    @Test
    fun unknownOrBlankTagsReturnEmptySet() {
        assertTrue(normalizeSubtitleLanguages(emptyList(), zhLocale).isEmpty())
        assertTrue(normalizeSubtitleLanguages(listOf("", "未知", "und", "unknown"), zhLocale).isEmpty())
    }
}
