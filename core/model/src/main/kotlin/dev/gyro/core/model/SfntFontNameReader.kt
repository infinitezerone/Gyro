package dev.gyro.core.model

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads the family name of an SFNT font (ttf / otf / ttc).
 *
 * libass matches `sub-font` by **family name**, and file names are unreliable (`SourceHanSans-Regular.ttf` has family
 * `Source Han Sans`), so font selection must rely on the name table: prefer nameID 16 (typographic family),
 * fall back to nameID 1; look for a Windows/UTF-16BE record first, then fall back to Mac Roman.
 *
 * Any out-of-range, truncated or non-SFNT file returns null and the caller falls back to the file name.
 */
fun readSubtitleFontFamilyName(file: File): String? = runCatching {
    if (!file.isFile || file.length() < 12L) return null
    RandomAccessFile(file, "r").use { raf ->
        val header = ByteArray(12)
        raf.readFully(header)
        val directory = resolveTableDirectory(raf, header) ?: return null
        val nameTable = findTable(raf, directory) ?: return null
        readFamilyFromNameTable(raf, nameTable.offset, nameTable.length)
    }
}.getOrNull()

private const val NAME_TAG = "name"

private class TableDirectory(val offset: Long, val count: Int)

private class TableRange(val offset: Long, val length: Int)

/**
 * Locates the table directory: SFNT starts at byte 12; TTC first takes the offset table of its first font
 * (magic + version take 8 bytes, followed by numFonts and each font's offset).
 */
private fun resolveTableDirectory(raf: RandomAccessFile, header: ByteArray): TableDirectory? {
    if (String(header, 0, 4, Charsets.ISO_8859_1) != "ttcf") {
        val count = u16(header, 4)
        return if (count > 0) TableDirectory(12L, count) else null
    }
    raf.seek(8)
    if (readU32(raf) <= 0L) return null
    val firstFont = readU32(raf)
    raf.seek(firstFont + 4)
    val count = readU16(raf)
    return if (count > 0) TableDirectory(firstFont + 12, count) else null
}

private fun findTable(raf: RandomAccessFile, directory: TableDirectory): TableRange? {
    raf.seek(directory.offset)
    val entries = ByteArray(directory.count * 16)
    raf.readFully(entries)
    for (index in 0 until directory.count) {
        val base = index * 16
        if (String(entries, base, 4, Charsets.ISO_8859_1) != NAME_TAG) continue
        return TableRange(
            offset = u32(entries, base + 8).toLong(),
            length = u32(entries, base + 12),
        )
    }
    return null
}

private fun readFamilyFromNameTable(raf: RandomAccessFile, offset: Long, length: Int): String? {
    if (length < 6) return null
    raf.seek(offset)
    val header = ByteArray(6)
    raf.readFully(header)
    val recordCount = u16(header, 2)
    val storageOffset = u16(header, 4)
    if (recordCount <= 0) return null

    val records = ByteArray(recordCount * 12)
    raf.readFully(records)

    var bestScore = 0
    var bestFamily: String? = null
    for (index in 0 until recordCount) {
        val base = index * 12
        val platformId = u16(records, base)
        val nameId = u16(records, base + 6)
        if (nameId != 1 && nameId != 16) continue

        val recordLength = u16(records, base + 8)
        val recordOffset = u16(records, base + 10)
        if (recordLength <= 0) continue
        val absolute = offset + storageOffset + recordOffset
        if (absolute + recordLength > offset + length) continue

        val score = (if (nameId == 16) 4 else 2) + (if (platformId == 3) 2 else 1)
        if (score <= bestScore) continue

        raf.seek(absolute)
        val raw = ByteArray(recordLength)
        raf.readFully(raw)
        val decoded = decodeName(raw, platformId).trim().trim('\u0000')
        if (decoded.isNotEmpty()) {
            bestScore = score
            bestFamily = decoded
        }
    }
    return bestFamily
}

private fun decodeName(raw: ByteArray, platformId: Int): String =
    if (platformId == 3 || platformId == 0) {
        String(raw, Charsets.UTF_16BE)
    } else {
        String(raw, Charsets.ISO_8859_1)
    }

private fun u16(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

private fun u32(bytes: ByteArray, offset: Int): Int =
    (u16(bytes, offset) shl 16) or u16(bytes, offset + 2)

private fun readU16(raf: RandomAccessFile): Int {
    val bytes = ByteArray(2)
    raf.readFully(bytes)
    return u16(bytes, 0)
}

private fun readU32(raf: RandomAccessFile): Long {
    val bytes = ByteArray(4)
    raf.readFully(bytes)
    return u32(bytes, 0).toLong() and 0xFFFFFFFFL
}
