package dev.gyro.core.data.thumbnail

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalTsFrameExtractorTest {

    @Test
    fun streamVideoAnnexB_parsesPatPmtAndExtractsHevcPayload() {
        val pmtPid = 0x100
        val videoPid = 0x101
        val expectedAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0x0C, 0x01)

        val pat = buildTsPacket(pid = 0x00, pusi = true) { buf, off ->
            buf[off] = 0x00 // pointer field
            buf[off + 1] = 0x00 // table_id PAT
            buf[off + 2] = 0xB0.toByte()
            buf[off + 3] = 0x0D // section_length = 13
            buf[off + 9] = 0x00 // program_number hi
            buf[off + 10] = 0x01 // program_number lo
            buf[off + 11] = (0xE0 or (pmtPid shr 8)).toByte()
            buf[off + 12] = (pmtPid and 0xFF).toByte()
        }
        val pmt = buildTsPacket(pid = pmtPid, pusi = true) { buf, off ->
            buf[off] = 0x00 // pointer field
            buf[off + 1] = 0x02 // table_id PMT
            buf[off + 2] = 0xB0.toByte()
            buf[off + 3] = 0x12 // section_length = 18
            buf[off + 11] = 0xF0.toByte()
            buf[off + 12] = 0x00 // program_info_length = 0
            buf[off + 13] = 0x24 // STREAM_TYPE_HEVC
            buf[off + 14] = (0xE0 or (videoPid shr 8)).toByte()
            buf[off + 15] = (videoPid and 0xFF).toByte()
            buf[off + 16] = 0xF0.toByte()
            buf[off + 17] = 0x00 // es_info_length = 0
        }
        val videoPacket = buildTsPacket(pid = videoPid, pusi = true) { buf, off ->
            buf[off] = 0x00
            buf[off + 1] = 0x00
            buf[off + 2] = 0x01 // PES start code
            buf[off + 3] = 0xE0.toByte() // video stream id
            buf[off + 8] = 0x00 // PES header length = 0
            System.arraycopy(expectedAnnexB, 0, buf, off + 9, expectedAnnexB.size)
        }

        val file = File.createTempFile("gyro_stream_", ".ts").apply {
            writeBytes(pat + pmt + videoPacket)
            deleteOnExit()
        }

        val extracted = LocalTsFrameExtractor.streamVideoAnnexB(file)!!
        assertArrayEquals(expectedAnnexB, extracted.copyOf(expectedAnnexB.size))
    }

    @Test
    fun streamVideoAnnexB_returnsNullWhenNoHevcTrackPresent() {
        val file = File.createTempFile("gyro_non_ts_", ".bin").apply {
            writeBytes(ByteArray(512) { 0x11 })
            deleteOnExit()
        }
        assertNull(LocalTsFrameExtractor.streamVideoAnnexB(file))
    }

    private fun buildTsPacket(
        pid: Int,
        pusi: Boolean,
        fillPayload: (ByteArray, Int) -> Unit,
    ): ByteArray {
        val buf = ByteArray(188) { 0xFF.toByte() }
        buf[0] = 0x47
        buf[1] = ((if (pusi) 0x40 else 0x00) or (pid shr 8)).toByte()
        buf[2] = (pid and 0xFF).toByte()
        buf[3] = 0x10 // payload only
        fillPayload(buf, 4)
        return buf
    }
}
