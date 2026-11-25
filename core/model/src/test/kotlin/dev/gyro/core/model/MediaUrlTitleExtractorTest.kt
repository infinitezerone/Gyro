package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaUrlTitleExtractorTest {

    @Test
    fun extractsFilenameQueryParam() {
        val url = "https://dl.example.com/download/?fid=abc123&filename=Interstellar.2014.2160p.HDR.mkv&expire=1700000000"
        assertEquals("Interstellar.2014.2160p.HDR.mkv", MediaUrlTitleExtractor.extractFromUrl(url))
    }

    @Test
    fun extractsRfc5987ContentDispositionFilenameStar() {
        val url = "https://bucket.oss-cn-hangzhou.aliyuncs.com/download?response-content-disposition=attachment%3B%20filename*%3DUTF-8''%E6%B5%8B%E8%AF%95%E8%A7%86%E9%A2%91.mp4&X-Oss-Signature=123"
        assertEquals("测试视频.mp4", MediaUrlTitleExtractor.extractFromUrl(url))
    }

    @Test
    fun extractsQuotedContentDispositionFilename() {
        val url = "https://cdn.example.com/download?response-content-disposition=attachment%3B%20filename%3D%22Show%20S01E01.mkv%22"
        assertEquals("Show S01E01.mkv", MediaUrlTitleExtractor.extractFromUrl(url))
    }

    @Test
    fun extractsFallbackQueryParamsAndReturnsNullWhenAbsent() {
        assertEquals(
            "Anime.01.mp4",
            MediaUrlTitleExtractor.extractFromUrl("https://pan.example.com/dl?fn=Anime.01.mp4")
        )
        assertEquals(
            "clip.mkv",
            MediaUrlTitleExtractor.extractFromUrl("https://pan.example.com/dl?name=%2Ffolder%2Fclip.mkv")
        )
        assertNull(MediaUrlTitleExtractor.extractFromUrl("https://cdn.example.com/download/video.mp4"))
        assertNull(MediaUrlTitleExtractor.extractFromUrl("https://cdn.example.com/download?token=xyz"))
    }
}
