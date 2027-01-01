package dev.gyro.core.network.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleArchiveDownloaderTest {

    @Test
    fun finalizeSubtitleBytes_extractsMatchingEpisodeAndSimplifiedChineseFromZip() {
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("__MACOSX/._Frieren.E05.ass"))
            zos.write("junk".toByteArray())
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Season1/Frieren.E04.chs.ass"))
            zos.write("ep4".toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Season1/Frieren.E05.cht.ass"))
            zos.write("ep5-cht".toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Season1/Frieren.E05.chs.ass"))
            zos.write("ep5-chs".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val result = SubtitleArchiveDownloader.finalizeSubtitleBytes(zipOut.toByteArray(), episodeHint = 5)
        assertNotNull(result)
        assertEquals("ep5-chs", result!!.toString(Charsets.UTF_8))
    }

    @Test
    fun finalizeSubtitleBytes_convertsGb18030ToUtf8() {
        val text = "1\n00:00:01,000 --> 00:00:03,000\n中文字幕测试\n"
        val gbkBytes = text.toByteArray(Charset.forName("GB18030"))

        val result = SubtitleArchiveDownloader.finalizeSubtitleBytes(gbkBytes)
        assertNotNull(result)
        assertEquals(text, result!!.toString(Charsets.UTF_8))
    }

    @Test
    fun finalizeSubtitleBytes_convertsUtf16LeBomToUtf8() {
        val text = "Hello 世界"
        val utf16Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)

        val result = SubtitleArchiveDownloader.finalizeSubtitleBytes(utf16Bytes)
        assertNotNull(result)
        assertEquals(text, result!!.toString(Charsets.UTF_8))
    }

    @Test
    fun finalizeSubtitleBytes_stripsUtf8Bom() {
        val text = "1\n00:00:00,000 --> 00:00:01,000\n你好\n"
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)

        val result = SubtitleArchiveDownloader.finalizeSubtitleBytes(bomBytes)
        assertNotNull(result)
        assertEquals(text, result!!.toString(Charsets.UTF_8))
    }

    @Test
    fun finalizeSubtitleBytes_extractsGbkEncodedChineseZipEntry() {
        val gbk = Charset.forName("GB18030")
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut, gbk).use { zos ->
            zos.putNextEntry(ZipEntry("葬送的芙莉莲.E05.简体.ass"))
            zos.write("gbk-zip-chs".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val result = SubtitleArchiveDownloader.finalizeSubtitleBytes(zipOut.toByteArray(), episodeHint = 5)
        assertNotNull(result)
        assertEquals("gbk-zip-chs", result!!.toString(Charsets.UTF_8))
    }
}
