package dev.gyro.core.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class DefaultSubtitleFontRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun ttfPayload(size: Int = 32): ByteArray = ByteArray(size).apply {
        this[0] = 0x00
        this[1] = 0x01
        this[2] = 0x00
        this[3] = 0x00
    }

    private fun otfPayload(size: Int = 32): ByteArray = ByteArray(size).apply {
        "OTTO".encodeToByteArray().copyInto(this)
    }

    private fun ttcPayload(size: Int = 32): ByteArray = ByteArray(size).apply {
        "ttcf".encodeToByteArray().copyInto(this)
    }

    @Test
    fun importStreams_importsValidFontsSkipsUnsupportedAndRejectsBadHeaders() = runTest {
        val fontsDir = tempFolder.newFolder("sub_fonts")
        val repo = DefaultSubtitleFontRepository(fontsDir, Dispatchers.Unconfined)

        val result = repo.importStreams(
            listOf(
                "FZLanTingHei.ttf" to { ByteArrayInputStream(ttfPayload(64)) },
                "/external/SourceHanSans.otf" to { ByteArrayInputStream(otfPayload(48)) },
                "NotoSansCJK.ttc" to { ByteArrayInputStream(ttcPayload(80)) },
                "episode01.ass" to { ByteArrayInputStream("[Script Info]".encodeToByteArray()) },
                "broken.ttf" to { ByteArrayInputStream(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x05)) },
            )
        )

        assertEquals(3, result.importedCount)
        assertEquals(1, result.skippedCount)
        assertEquals(1, result.failedCount)

        val fonts = repo.fonts.first()
        assertEquals(listOf("FZLanTingHei.ttf", "NotoSansCJK.ttc", "SourceHanSans.otf"), fonts.map { it.fileName })
        assertEquals(listOf(64L, 80L, 48L), fonts.map { it.sizeBytes })

        val tempLeftovers = fontsDir.listFiles()?.filter { it.name.startsWith(".importing_") }.orEmpty()
        assertTrue(tempLeftovers.isEmpty())
        assertFalse(File(fontsDir, "broken.ttf").exists())
    }

    @Test
    fun importStreams_overwritesExistingFontWithSameName() = runTest {
        val fontsDir = tempFolder.newFolder("sub_fonts_overwrite")
        val repo = DefaultSubtitleFontRepository(fontsDir, Dispatchers.Unconfined)

        repo.importStreams(listOf("SameFont.ttf" to { ByteArrayInputStream(ttfPayload(16)) }))
        assertEquals(16L, repo.fonts.first().single().sizeBytes)

        repo.importStreams(listOf("SameFont.ttf" to { ByteArrayInputStream(ttfPayload(40)) }))
        val fonts = repo.fonts.first()
        assertEquals(1, fonts.size)
        assertEquals(40L, fonts.single().sizeBytes)
    }

    @Test
    fun deleteFont_andClearAllFonts_updateFlowAndRejectTraversal() = runTest {
        val fontsDir = tempFolder.newFolder("sub_fonts_delete")
        val outsideFile = File(tempFolder.root, "outside.ttf").apply { writeBytes(ttfPayload(20)) }
        val repo = DefaultSubtitleFontRepository(fontsDir, Dispatchers.Unconfined)

        repo.importStreams(
            listOf(
                "A.ttf" to { ByteArrayInputStream(ttfPayload(24)) },
                "B.otf" to { ByteArrayInputStream(otfPayload(32)) },
                "C.ttc" to { ByteArrayInputStream(ttcPayload(40)) },
            )
        )
        assertEquals(3, repo.fonts.first().size)

        assertFalse(repo.deleteFont("../outside.ttf"))
        assertTrue(outsideFile.exists())
        assertFalse(repo.deleteFont("missing.ttf"))

        assertTrue(repo.deleteFont("B.otf"))
        assertEquals(listOf("A.ttf", "C.ttc"), repo.fonts.first().map { it.fileName })

        assertEquals(2, repo.clearAllFonts())
        assertTrue(repo.fonts.first().isEmpty())
    }
}
