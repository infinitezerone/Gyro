package dev.gyro.core.aisubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSubtitleDocumentTest {

    @Test
    fun parseSrt_stripsBomHtmlAndSkipsSoundOnlyLines() {
        val raw = "\uFEFF1\r\n00:00:01,000 --> 00:00:03,200\r\n<i>Hello, world!</i>\r\n\r\n" +
            "2\r\n00:00:04,000 --> 00:00:05,500\r\n[Music]\r\n\r\n" +
            "3\r\n00:00:06,000 --> 00:00:08,000\r\n{\\an8}How are you?\r\n"

        val doc = TextSubtitleDocument.parse(raw, "movie.srt")
        assertEquals(TextSubtitleFormat.SRT, doc.format)
        assertEquals("srt", doc.outputExtension)
        assertEquals(2, doc.items.size)
        assertEquals("Hello, world!", doc.items[0].plainText)
        assertEquals("How are you?", doc.items[1].plainText)

        val rendered = doc.render(
            translations = mapOf(
                doc.items[0].id to "你好，世界！",
                doc.items[1].id to "你好吗？",
            ),
            bilingual = true,
        )
        assertTrue(rendered.contains("你好，世界！\nHello, world!"))
        assertTrue(rendered.contains("你好吗？\nHow are you?"))
        assertFalse(rendered.contains("<i>"))
    }

    @Test
    fun parseVtt_handlesShortTimestampsCueSettingsAndBlocks() {
        val raw = """
            WEBVTT

            NOTE This is a comment

            STYLE
            ::cue { color: white; }

            00:01.250 --> 00:03.500 align:start position:0%
            <c.speaker>Good morning</c>

            00:01:02.000 --> 00:01:05.000
            Tom &amp; Jerry
        """.trimIndent()

        val doc = TextSubtitleDocument.parse(raw, "sub.vtt")
        assertEquals(TextSubtitleFormat.VTT, doc.format)
        assertEquals("srt", doc.outputExtension)
        assertEquals(2, doc.items.size)
        assertEquals(1_250L, doc.items[0].startMs)
        assertEquals("Good morning", doc.items[0].plainText)
        assertEquals("Tom & Jerry", doc.items[1].plainText)

        val mono = doc.render(
            translations = mapOf(
                doc.items[0].id to "早上好",
                doc.items[1].id to "汤姆和杰瑞",
            ),
            bilingual = false,
        )
        assertTrue(mono.contains("00:00:01,250 --> 00:00:03,500\n早上好"))
        assertFalse(mono.contains("Good morning"))
    }

    @Test
    fun parseAss_preservesHeadersLeadingTagsDrawingLinesAndCommas() {
        val raw = """
            [Script Info]
            Title: Demo

            [V4+ Styles]
            Format: Name, Fontname, Fontsize
            Style: Default,Arial,20

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\an8\pos(320,50)}Hello, world!
            Dialogue: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,{\p1}m 0 0 l 100 0 100 100{\p0}
            Dialogue: 0,0:00:06.00,0:00:08.00,Default,,0,0,0,,Line 1\NLine 2
        """.trimIndent()

        val doc = TextSubtitleDocument.parse(raw, "anime.ass")
        assertEquals(TextSubtitleFormat.ASS, doc.format)
        assertEquals("ass", doc.outputExtension)
        assertEquals(2, doc.items.size)
        assertEquals("Hello, world!", doc.items[0].plainText)
        assertEquals("Line 1 Line 2", doc.items[1].plainText)

        val bilingual = doc.render(
            translations = mapOf(
                doc.items[0].id to "你好，世界！",
                doc.items[1].id to "第一行\n第二行",
            ),
            bilingual = true,
        )
        assertTrue(bilingual.contains("[Script Info]"))
        assertTrue(bilingual.contains("{\\an8\\pos(320,50)}你好，世界！\\NHello, world!"))
        assertTrue(bilingual.contains("{\\p1}m 0 0 l 100 0 100 100{\\p0}"))
        assertTrue(bilingual.contains("第一行\\N第二行\\NLine 1\\NLine 2"))

        val mono = doc.render(
            translations = mapOf(doc.items[0].id to "你好，世界！"),
            bilingual = false,
        )
        assertTrue(mono.contains("Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\\an8\\pos(320,50)}你好，世界！\n"))
        assertTrue(mono.contains("Dialogue: 0,0:00:06.00,0:00:08.00,Default,,0,0,0,,Line 1\\NLine 2"))
    }
}
