package dev.gyro.core.network.danmaku

import dev.gyro.core.model.DanmakuMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuParserTest {

    @Test
    fun parseDandanJsonResult_parsesAndSortsValidEntries() {
        val json = """
            {
              "count": 3,
              "comments": [
                {"cid": 2, "p": "12.5,5,16711680", "m": "Top red"},
                {"cid": 1, "p": "3.2,1,16777215", "m": "Scroll white"},
                {"cid": 3, "p": "20.0,4,65280", "m": "Bottom green"},
                {"cid": 4, "p": "1.0,1,16777215", "m": "   "}
              ]
            }
        """.trimIndent()

        val result = DanmakuParser.parseDandanJsonResult(json)
        assertTrue(result is DanmakuParseResult.Success)
        val items = (result as DanmakuParseResult.Success).items
        assertEquals(3, items.size)

        assertEquals(3_200L, items[0].timeMs)
        assertEquals("Scroll white", items[0].text)
        assertEquals(DanmakuMode.SCROLL, items[0].mode)
        assertEquals(16777215, items[0].color)

        assertEquals(12_500L, items[1].timeMs)
        assertEquals(DanmakuMode.TOP, items[1].mode)
        assertEquals(16711680, items[1].color)

        assertEquals(20_000L, items[2].timeMs)
        assertEquals(DanmakuMode.BOTTOM, items[2].mode)
        assertEquals(65280, items[2].color)
    }

    @Test
    fun parseDandanJsonResult_detectsTruncatedAndNonJsonPayloads() {
        assertTrue(DanmakuParser.parseDandanJsonResult("") is DanmakuParseResult.Failure)
        assertTrue(DanmakuParser.parseDandanJsonResult("<html>502</html>") is DanmakuParseResult.Failure)
        assertTrue(
            DanmakuParser.parseDandanJsonResult("""{"count":1,"comments":[{"cid":1""")
                is DanmakuParseResult.Failure
        )
    }

    @Test
    fun parseXml_parsesBilibiliCommentsAndUnescapesEntities() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <i>
              <d p="15.5000,4,25,16776960,1700000000,0,abc,1">A &amp; B &lt;3&gt;</d>
              <d p="2.2500,1,25,16777215,1700000000,0,def,2">First&#33; &quot;Hi&quot;</d>
              <d p="8.0,5,25,255,1700000000,0,ghi,3">Top &#x4E2D;</d>
            </i>
        """.trimIndent()

        val items = DanmakuParser.parseXml(xml)
        assertEquals(3, items.size)

        assertEquals(2_250L, items[0].timeMs)
        assertEquals("""First! "Hi"""", items[0].text)
        assertEquals(DanmakuMode.SCROLL, items[0].mode)
        assertEquals(16777215, items[0].color)

        assertEquals(8_000L, items[1].timeMs)
        assertEquals("Top 中", items[1].text)
        assertEquals(DanmakuMode.TOP, items[1].mode)
        assertEquals(255, items[1].color)

        assertEquals(15_500L, items[2].timeMs)
        assertEquals("A & B <3>", items[2].text)
        assertEquals(DanmakuMode.BOTTOM, items[2].mode)
        assertEquals(16776960, items[2].color)
    }

    @Test
    fun episodeNumberFromLabel_extractsFormatsCleanly() {
        assertEquals(4f, DanmakuParser.episodeNumberFromLabel("第04话 标题"))
        assertEquals(12.5f, DanmakuParser.episodeNumberFromLabel("第12.5集 总集篇"))
        assertEquals(7f, DanmakuParser.episodeNumberFromLabel("[07]"))
        assertEquals(3f, DanmakuParser.episodeNumberFromLabel("EP03"))
        assertEquals(9f, DanmakuParser.episodeNumberFromLabel("9"))
        assertNull(DanmakuParser.episodeNumberFromLabel("剧场版"))
    }
}
