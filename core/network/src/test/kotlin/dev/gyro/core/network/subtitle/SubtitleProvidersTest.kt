package dev.gyro.core.network.subtitle

import dev.gyro.core.model.OnlineSubtitleSourceId
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleProvidersTest {

    @Test
    fun openSubtitles_parsesSearchResponse() {
        val provider = OpenSubtitlesSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            baseUrl = "https://api.opensubtitles.com/api/v1",
        )
        val json = """
            {
              "data": [
                {
                  "id": "101",
                  "attributes": {
                    "language": "zh-cn",
                    "download_count": 500,
                    "ratings": 8.5,
                    "release": "Dune.Part.Two.2024.1080p",
                    "files": [
                      { "file_id": 98765, "file_name": "Dune.Part.Two.chs.ass" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val items = provider.parseSearchResponse(json)
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals("98765", item.id)
        assertEquals("Dune.Part.Two.2024.1080p", item.title)
        assertEquals("ass", item.extension)
        assertEquals(listOf("zh-cn"), item.languages)
        assertEquals(OnlineSubtitleSourceId.OPENSUBTITLES.displayName, item.sourceName)
        assertEquals("opensubtitles://file/98765", item.downloadUrl)
    }

    @Test
    fun assrt_parsesSearchResponseAndDetailUrl() {
        val provider = AssrtSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            baseUrl = "https://api.assrt.net/v1",
        )
        val searchJson = """
            {
              "status": 0,
              "sub": {
                "subs": [
                  {
                    "id": 555123,
                    "native_name": "沙丘2 官方中字",
                    "subtype": "ASS/SRT",
                    "lang": { "desc": "简体" },
                    "vote_score": 4.8
                  }
                ]
              }
            }
        """.trimIndent()

        val items = provider.parseSearchResponse(searchJson)
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals("555123", item.id)
        assertEquals("沙丘2 官方中字", item.title)
        assertEquals("ass", item.extension)
        assertEquals(listOf("简体"), item.languages)
        assertEquals(OnlineSubtitleSourceId.ASSRT.displayName, item.sourceName)

        val detailJson = """
            {
              "status": 0,
              "sub": {
                "subs": [
                  {
                    "filename": "archive.zip",
                    "url": "https://example.com/archive.zip",
                    "filelist": [
                      { "f": "readme.txt", "url": "https://example.com/readme.txt" },
                      { "f": "dune2.chs.ass", "url": "https://example.com/dune2.chs.ass" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals("https://example.com/dune2.chs.ass", provider.extractDownloadUrlFromDetail(detailJson))

        val archiveOnlyJson = """
            {
              "status": 0,
              "sub": {
                "subs": [
                  {
                    "filename": "archive.rar",
                    "url": "https://example.com/archive.rar"
                  }
                ]
              }
            }
        """.trimIndent()
        assertNull(provider.extractDownloadUrlFromDetail(archiveOnlyJson))

        val zipTopOnlyJson = """
            {
              "status": 0,
              "sub": {
                "subs": [
                  {
                    "filename": "archive.zip",
                    "url": "https://example.com/archive.zip"
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals("https://example.com/archive.zip", provider.extractDownloadUrlFromDetail(zipTopOnlyJson))

        val seasonPackJson = """
            {
              "status": 0,
              "sub": {
                "subs": [
                  {
                    "filelist": [
                      { "f": "Show.E01.ass", "url": "https://example.com/e01.ass" },
                      { "f": "Show.E05.ass", "url": "https://example.com/e05.ass" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            "https://example.com/e05.ass",
            provider.extractDownloadUrlFromDetail(seasonPackJson, episodeHint = 5),
        )
    }

    @Test
    fun customJson_parsesFlexibleJsonFormats() {
        val provider = CustomJsonSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
        )
        val json = """
            {
              "results": [
                {
                  "id": "c1",
                  "title": "Inception 2010 1080p",
                  "file_name": "Inception.chs.srt",
                  "url": "https://subs.example.com/1.srt",
                  "lang": "zh-cn",
                  "ext": "srt",
                  "score": 9.2
                }
              ]
            }
        """.trimIndent()

        val items = provider.parseResponse(json, "MySubSite")
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals("c1", item.id)
        assertEquals("Inception 2010 1080p", item.title)
        assertEquals("Inception.chs.srt", item.fileName)
        assertEquals("srt", item.extension)
        assertEquals(listOf("zh-cn"), item.languages)
        assertEquals("MySubSite", item.sourceName)
        assertEquals(9.2, item.score, 0.001)
    }

    @Test
    fun thunder_parsesSublistSkipsEmptyAndDecodesNames() {
        val provider = ThunderSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            baseUrl = "http://sub.xmp.sandai.net:8000",
        )
        val json = """
            {
              "sublist": [
                {
                  "scid": "ABC123",
                  "sname": "C%3A%5CSubs%5CDune.Part.Two.chs.ass",
                  "language": "未知语言",
                  "rate": "4",
                  "surl": "http://subtitle.v.geilijiasu.com/AB/C1/ABC123.ass",
                  "svote": 1200
                },
                {}
              ]
            }
        """.trimIndent()

        val items = provider.parseSearchResponse(json)
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals("ABC123", item.id)
        assertEquals("Dune.Part.Two.chs.ass", item.fileName)
        assertEquals("ass", item.extension)
        assertEquals(listOf("简体"), item.languages)
        assertEquals(OnlineSubtitleSourceId.THUNDER.displayName, item.sourceName)
        assertTrue(item.isHashMatch)
    }

    @Test
    fun openSubtitles_parsesMovieHashMatchFlag() {
        val provider = OpenSubtitlesSubtitleProvider(
            httpClient = OkHttpClient(),
            ioDispatcher = Dispatchers.IO,
            baseUrl = "https://api.opensubtitles.com/api/v1",
        )
        val json = """
            {
              "data": [
                {
                  "id": "202",
                  "attributes": {
                    "language": "en",
                    "moviehash_match": true,
                    "release": "Dune.2024",
                    "files": [{ "file_id": 777, "file_name": "Dune.srt" }]
                  }
                }
              ]
            }
        """.trimIndent()

        val items = provider.parseSearchResponse(json)
        assertEquals(1, items.size)
        assertTrue(items.first().isHashMatch)
    }
}
