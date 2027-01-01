package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SfntFontNameReaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readsWindowsUtf16FamilyName() {
        val file = tempFolder.newFile("test.ttf")
        file.writeBytes(sfnt(listOf(1 to "Source Han Sans")))

        assertEquals("Source Han Sans", readSubtitleFontFamilyName(file))
    }

    @Test
    fun prefersTypographicFamilyOverLegacyFamily() {
        val file = tempFolder.newFile("typo.otf")
        file.writeBytes(
            sfnt(
                listOf(
                    1 to "Noto Sans CJK SC Regular",
                    16 to "Noto Sans CJK SC",
                ),
            ),
        )

        assertEquals("Noto Sans CJK SC", readSubtitleFontFamilyName(file))
    }

    @Test
    fun returnsNullForNonFontData() {
        val broken = tempFolder.newFile("broken.ttf")
        broken.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00))
        assertNull(readSubtitleFontFamilyName(broken))

        val tooShort = tempFolder.newFile("short.ttf")
        tooShort.writeBytes(ByteArray(4))
        assertNull(readSubtitleFontFamilyName(tooShort))
    }

        /**
     * Builds a minimal SFNT containing only a name table to verify parsing (not a real renderable font).
     * Strings uniformly use the Windows platform + UTF-16BE, matching real fonts.
     */
    private fun sfnt(familyRecords: List<Pair<Int, String>>): ByteArray {
        val sortedRecords = familyRecords.sortedBy { it.first }
        val encoded = sortedRecords.map { (nameId, text) -> nameId to text.toByteArray(Charsets.UTF_16BE) }
        val stringBytes = encoded.flatMap { it.second.toList() }.toByteArray()

        val storageOffset = 6 + sortedRecords.size * 12
        val nameTable = ByteArray(storageOffset + stringBytes.size)
        putU16(nameTable, 2, sortedRecords.size)
        putU16(nameTable, 4, storageOffset)

        var cursor = 0
        encoded.forEachIndexed { index, (nameId, bytes) ->
            val base = 6 + index * 12
            putU16(nameTable, base, 3) // platformID: Windows
            putU16(nameTable, base + 2, 1) // encodingID: UTF-16BE
            putU16(nameTable, base + 4, 0x0409) // en-US
            putU16(nameTable, base + 6, nameId)
            putU16(nameTable, base + 8, bytes.size)
            putU16(nameTable, base + 10, cursor)
            bytes.copyInto(nameTable, storageOffset + cursor)
            cursor += bytes.size
        }

        val tableOffset = 28 // 12-byte sfnt header + 1 table record of 16 bytes
        val font = ByteArray(tableOffset + nameTable.size)
        font[1] = 0x01 // sfntVersion 0x00010000
        putU16(font, 4, 1) // numTables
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
