package dev.gyro.core.network.smb

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbShareEnumeratorTest {

    @Test
    fun `buildBindPdu constructs 72-byte DCE RPC v5 BIND PDU`() {
        val pdu = SmbShareEnumerator.buildBindPdu()
        assertEquals(72, pdu.size)
        assertEquals(5, pdu[0].toInt())
        assertEquals(0, pdu[1].toInt())
        assertEquals(11, pdu[2].toInt()) // BIND
        assertEquals(0x03, pdu[3].toInt()) // FIRST | LAST
        val fragLen = ByteBuffer.wrap(pdu).order(ByteOrder.LITTLE_ENDIAN).getShort(8).toInt() and 0xFFFF
        assertEquals(72, fragLen)
    }

    @Test
    fun `buildNetrShareEnumRequest encodes opnum 15 and UNC server name`() {
        val pdu = SmbShareEnumerator.buildNetrShareEnumRequest("192.168.1.10")
        val buf = ByteBuffer.wrap(pdu).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, pdu[2].toInt()) // REQUEST
        assertEquals(15, buf.getShort(22).toInt()) // opnum = 15
        assertEquals(0, pdu.size % 4)
        val expectedUnc = "\\\\192.168.1.10\u0000".toByteArray(Charsets.UTF_16LE)
        val actualUnc = pdu.copyOfRange(40, 40 + expectedUnc.size)
        assertTrue(expectedUnc.contentEquals(actualUnc))
    }

    @Test
    fun `parseShareEnumResponseStub filters special and non-disk shares and decodes UTF-16LE`() {
        val entries = listOf(
            Triple("Movies", 0x00000000, "Video Share"),
            Triple("IPC$", -0x7FFFFFFD, null), // STYPE_IPC | STYPE_SPECIAL
            Triple("C$", Int.MIN_VALUE, null), // STYPE_DISKTREE | STYPE_SPECIAL
            Triple("LaserPrinter", 0x00000001, null), // STYPE_PRINTQ
            Triple("动漫", 0x00000000, null),
        )
        val stub = buildSyntheticShareEnumStub(entries)

        val result = SmbShareEnumerator.parseShareEnumResponseStub(stub)
        assertEquals(listOf("Movies", "动漫"), result)
    }

    @Test
    fun `extractResponseFragment handles fragmented responses and rejects faults`() {
        val firstFrag = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(5); put(0); put(2); put(0x01) // RESPONSE | PFC_FIRST_FRAG
            putInt(0x10)
            putShort(28); putShort(0); putInt(2)
            putInt(4); putShort(0); putShort(0)
            put(byteArrayOf(1, 2, 3, 4))
        }.array()
        val (stub1, last1) = SmbShareEnumerator.extractResponseFragment(firstFrag)
        assertFalse(last1)
        assertEquals(listOf<Byte>(1, 2, 3, 4), stub1.toList())

        val lastFrag = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(5); put(0); put(2); put(0x02) // RESPONSE | PFC_LAST_FRAG
            putInt(0x10)
            putShort(26); putShort(0); putInt(2)
            putInt(2); putShort(0); putShort(0)
            put(byteArrayOf(5, 6))
        }.array()
        val (stub2, last2) = SmbShareEnumerator.extractResponseFragment(lastFrag)
        assertTrue(last2)
        assertEquals(listOf<Byte>(5, 6), stub2.toList())

        val fault = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(5); put(0); put(3); put(0x03) // FAULT
            putInt(0x10); putShort(24); putShort(0); putInt(2)
            putInt(0); putShort(0); putShort(0)
        }.array()
        assertThrows(IllegalStateException::class.java) {
            SmbShareEnumerator.extractResponseFragment(fault)
        }
    }

    private fun buildSyntheticShareEnumStub(entries: List<Triple<String, Int, String?>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeInt(v: Int) {
            val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
            out.write(b)
        }
        fun writeAlignedString(text: String) {
            while (out.size() % 4 != 0) out.write(0)
            val withNull = "$text\u0000"
            val bytes = withNull.toByteArray(Charsets.UTF_16LE)
            writeInt(withNull.length) // max_count
            writeInt(0) // offset
            writeInt(withNull.length) // actual_count
            out.write(bytes)
            while (out.size() % 4 != 0) out.write(0)
        }

        writeInt(1) // level
        writeInt(1) // union switch
        writeInt(0x00020000) // container ptr
        writeInt(entries.size) // entriesRead
        writeInt(0x00020004) // buffer ptr
        writeInt(entries.size) // maxCount

        entries.forEachIndexed { index, (_, type, remark) ->
            writeInt(0x00020010 + index * 8) // netname ptr
            writeInt(type)
            writeInt(if (remark != null) 0x00020014 + index * 8 else 0) // remark ptr
        }
        for ((name, _, remark) in entries) {
            writeAlignedString(name)
            if (remark != null) writeAlignedString(remark)
        }
        return out.toByteArray()
    }
}
