package dev.gyro.core.data.repository

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 每个字体文件的家族名必须独立解析。
 *
 * 曾经把缓存键写成 `"${'$'}{file.name}:..."`（字面量而非插值），所有文件共用同一个 key，
 * 结果整库字体都显示第一个文件的家族名。
 */
class SubtitleFontFamilyNameCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun listFonts_resolvesFamilyNamePerFile() = runTest {
        val fontsDir = tempFolder.newFolder("sub_fonts")
        File(fontsDir, "Alpha.ttf").writeBytes(sfntWithFamily("Alpha"))
        File(fontsDir, "Beta.ttf").writeBytes(sfntWithFamily("Beta"))
        val repo = DefaultSubtitleFontRepository(fontsDir, Dispatchers.Unconfined)

        val families = repo.fonts.first().associate { it.fileName to it.familyName }

        assertEquals("Alpha", families["Alpha.ttf"])
        assertEquals("Beta", families["Beta.ttf"])
    }

    /** 最小 SFNT：只有 name 表，字符串为 Windows/UTF-16BE，与真实字体结构一致。 */
    private fun sfntWithFamily(family: String): ByteArray {
        val nameBytes = family.toByteArray(Charsets.UTF_16BE)
        val storageOffset = 6 + 12
        val nameTable = ByteArray(storageOffset + nameBytes.size)
        putU16(nameTable, 2, 1) // count
        putU16(nameTable, 4, storageOffset)
        putU16(nameTable, 6, 3) // platformID Windows
        putU16(nameTable, 8, 1) // encodingID UTF-16BE
        putU16(nameTable, 10, 0x0409)
        putU16(nameTable, 12, 1) // nameID 1
        putU16(nameTable, 14, nameBytes.size)
        putU16(nameTable, 16, 0)
        nameBytes.copyInto(nameTable, storageOffset)

        val tableOffset = 28
        val font = ByteArray(tableOffset + nameTable.size)
        font[1] = 0x01
        putU16(font, 4, 1)
        "name".toByteArray(Charsets.ISO_8859_1).copyInto(font, 12)
        putU32(font, 20, tableOffset)
        putU32(font, 24, nameTable.size)
        nameTable.copyInto(font, tableOffset)
        return font
    }

    private fun putU16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value shr 8) and 0xFF).toByte()
        target[offset + 1] = (value and 0xFF).toByte()
    }

    private fun putU32(target: ByteArray, offset: Int, value: Int) {
        target[offset] = ((value shr 24) and 0xFF).toByte()
        target[offset + 1] = ((value shr 16) and 0xFF).toByte()
        target[offset + 2] = ((value shr 8) and 0xFF).toByte()
        target[offset + 3] = (value and 0xFF).toByte()
    }
}
