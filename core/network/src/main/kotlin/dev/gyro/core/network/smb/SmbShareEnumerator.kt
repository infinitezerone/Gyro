package dev.gyro.core.network.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.PipeShare
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumSet

/**
 * Enumerates disk share names on a host via the SMB `IPC$` named pipe `\srvsvc` (DCE/RPC `NetrShareEnum` Level 1).
 * No extra RPC library: reuses `smbj`'s `PipeShare` / `NamedPipe` directly.
 */
internal object SmbShareEnumerator {

    private const val PDU_TYPE_REQUEST: Byte = 0
    private const val PDU_TYPE_RESPONSE: Byte = 2
    private const val PDU_TYPE_FAULT: Byte = 3
    private const val PDU_TYPE_BIND: Byte = 11
    private const val PDU_TYPE_BIND_ACK: Byte = 12
    private const val PFC_FIRST_FRAG: Int = 0x01
    private const val PFC_LAST_FRAG: Int = 0x02
    private const val OPNUM_NETR_SHARE_ENUM: Short = 15
    private const val MAX_FRAGMENTS = 64
    private const val PIPE_READ_BUFFER_SIZE = 16 * 1024

    private const val STYPE_MASK = 0x0FFFFFFF
    private const val STYPE_DISKTREE = 0
    private const val STYPE_SPECIAL = Int.MIN_VALUE

    // SRVSVC UUID: 4b324fc8-1670-01d3-1278-5a47bf6ee188 (little-endian wire order)
    private val SRVSVC_UUID = byteArrayOf(
        0xc8.toByte(), 0x4f, 0x32, 0x4b,
        0x70, 0x16,
        0xd3.toByte(), 0x01,
        0x12, 0x78, 0x5a, 0x47, 0xbf.toByte(), 0x6e, 0xe1.toByte(), 0x88.toByte(),
    )

    // NDR 2.0 Transfer Syntax UUID: 8a885d04-1ceb-11c9-9fe8-08002b104860 (little-endian wire order)
    private val NDR_UUID = byteArrayOf(
        0x04, 0x5d, 0x88.toByte(), 0x8a.toByte(),
        0xeb.toByte(), 0x1c,
        0xc9.toByte(), 0x11,
        0x9f.toByte(), 0xe8.toByte(), 0x08, 0x00, 0x2b, 0x10, 0x48, 0x60,
    )

    /** Enumerates visible disk share names on [host] for [session] (filtering special shares like `IPC$`, `C$`). */
    fun enumerateDiskShares(session: Session, host: String): List<String> {
        val pipeShare = session.connectShare("IPC$") as? PipeShare
            ?: throw IllegalStateException("IPC$ is not a PipeShare")
        return pipeShare.use { ipc ->
            val pipe = ipc.open(
                "srvsvc",
                SMB2ImpersonationLevel.Impersonation,
                EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
                EnumSet.noneOf(FileAttributes::class.java),
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                SMB2CreateDisposition.FILE_OPEN,
                EnumSet.noneOf(SMB2CreateOptions::class.java),
            )
            pipe.use { srvsvc ->
                val bindAck = srvsvc.transact(buildBindPdu())
                if (bindAck.size < 16 || bindAck[2] != PDU_TYPE_BIND_ACK) {
                    val pduType = bindAck.getOrNull(2)?.toInt()?.and(0xFF)
                    throw IllegalStateException("DCE/RPC bind rejected (pduType=$pduType)")
                }

                val stubStream = ByteArrayOutputStream()
                var pdu = srvsvc.transact(buildNetrShareEnumRequest(host))
                var fragments = 0
                while (fragments < MAX_FRAGMENTS) {
                    fragments++
                    val (fragmentStub, isLast) = extractResponseFragment(pdu)
                    stubStream.write(fragmentStub)
                    if (isLast) break
                    val readBuf = ByteArray(PIPE_READ_BUFFER_SIZE)
                    val read = srvsvc.read(readBuf)
                    if (read <= 0) break
                    pdu = readBuf.copyOf(read)
                }
                parseShareEnumResponseStub(stubStream.toByteArray())
            }
        }
    }

    internal fun buildBindPdu(callId: Int = 1): ByteArray {
        val buf = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN)
        writeCommonHeader(buf, PDU_TYPE_BIND, (PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte(), 72, callId)
        buf.putShort(4280) // max_xmit_frag
        buf.putShort(4280) // max_recv_frag
        buf.putInt(0) // assoc_group_id
        buf.put(1) // n_context_elem
        buf.put(0); buf.put(0); buf.put(0) // reserved padding
        buf.putShort(0) // p_cont_id
        buf.put(1) // n_transfer_syn
        buf.put(0) // reserved
        buf.put(SRVSVC_UUID)
        buf.putInt(3) // srvsvc v3.0
        buf.put(NDR_UUID)
        buf.putInt(2) // NDR v2.0
        return buf.array()
    }

    internal fun buildNetrShareEnumRequest(host: String, callId: Int = 2): ByteArray {
        val uncServer = "\\\\$host\u0000"
        val utf16Bytes = uncServer.toByteArray(Charsets.UTF_16LE)
        val charCount = uncServer.length
        val paddedStrLen = align4(utf16Bytes.size)
        val stubLen = 4 + 12 + paddedStrLen + 20 + 8
        val totalLen = 24 + stubLen

        val buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        writeCommonHeader(buf, PDU_TYPE_REQUEST, (PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte(), totalLen, callId)
        buf.putInt(stubLen) // alloc_hint
        buf.putShort(0) // p_cont_id
        buf.putShort(OPNUM_NETR_SHARE_ENUM)

        // [in, string, unique] SRVSVC_HANDLE ServerName
        buf.putInt(0x00020000) // referent ID
        buf.putInt(charCount) // max_count
        buf.putInt(0) // offset
        buf.putInt(charCount) // actual_count
        buf.put(utf16Bytes)
        repeat(paddedStrLen - utf16Bytes.size) { buf.put(0) }

        // [in, out] LPSHARE_ENUM_STRUCT InfoStruct (Level 1 empty container)
        buf.putInt(1) // Level = 1
        buf.putInt(1) // ShareInfo union switch_is(1)
        buf.putInt(0x00020004) // ShareInfo1 referent ID
        buf.putInt(0) // EntriesRead = 0
        buf.putInt(0) // Buffer = NULL

        // [in] PreferedMaximumLength & [in, out, unique] ResumeHandle
        buf.putInt(-1) // 0xFFFFFFFF
        buf.putInt(0) // ResumeHandle = NULL
        return buf.array()
    }

    /** Extracts the stub fragment from one DCE/RPC `RESPONSE` PDU and reports whether it is the last fragment (`PFC_LAST_FRAG`). */
    internal fun extractResponseFragment(pdu: ByteArray): Pair<ByteArray, Boolean> {
        if (pdu.size < 24) {
            throw IllegalStateException("DCE/RPC response too short: ${pdu.size} bytes")
        }
        val ptype = pdu[2]
        if (ptype == PDU_TYPE_FAULT) {
            throw IllegalStateException("DCE/RPC NetrShareEnum fault")
        }
        if (ptype != PDU_TYPE_RESPONSE) {
            throw IllegalStateException("Unexpected DCE/RPC pduType=${ptype.toInt() and 0xFF}")
        }
        val flags = pdu[3].toInt() and 0xFF
        val buf = ByteBuffer.wrap(pdu).order(ByteOrder.LITTLE_ENDIAN)
        val fragLength = buf.getShort(8).toInt() and 0xFFFF
        val authLength = buf.getShort(10).toInt() and 0xFFFF
        val end = (fragLength - authLength).coerceIn(24, pdu.size)
        val stub = pdu.copyOfRange(24, end)
        val isLast = (flags and PFC_LAST_FRAG) != 0
        return stub to isLast
    }

    /** Parses the `NetrShareEnum` Level 1 NDR response stub, keeping only regular disk share names. */
    internal fun parseShareEnumResponseStub(stub: ByteArray): List<String> {
        if (stub.size < 24) return emptyList()
        val buf = ByteBuffer.wrap(stub).order(ByteOrder.LITTLE_ENDIAN)
        val level = buf.int
        val unionSwitch = buf.int
        val containerPtr = buf.int
        if (level != 1 || unionSwitch != 1 || containerPtr == 0) return emptyList()

        val entriesRead = buf.int
        val bufferPtr = buf.int
        if (entriesRead <= 0 || bufferPtr == 0) return emptyList()

        val maxCount = buf.int
        val count = minOf(entriesRead, maxCount)
        if (count <= 0) return emptyList()

        val namePtrs = IntArray(count)
        val types = IntArray(count)
        val remarkPtrs = IntArray(count)
        for (i in 0 until count) {
            if (buf.remaining() < 12) return emptyList()
            namePtrs[i] = buf.int
            types[i] = buf.int
            remarkPtrs[i] = buf.int
        }

        val shares = mutableListOf<String>()
        for (i in 0 until count) {
            val name = if (namePtrs[i] != 0) readConformantVaryingUtf16String(buf) else ""
            if (remarkPtrs[i] != 0) {
                readConformantVaryingUtf16String(buf)
            }
            val type = types[i]
            val isDiskTree = (type and STYPE_MASK) == STYPE_DISKTREE
            val isSpecial = (type and STYPE_SPECIAL) != 0
            if (isDiskTree && !isSpecial && name.isNotBlank() && !name.endsWith("$")) {
                shares += name
            }
        }
        return shares
    }

    private fun readConformantVaryingUtf16String(buf: ByteBuffer): String {
        alignReader4(buf)
        if (buf.remaining() < 12) return ""
        buf.int // max_count
        buf.int // offset
        val actualCount = buf.int
        val byteLen = actualCount * 2
        if (actualCount <= 0 || byteLen > buf.remaining()) return ""
        val bytes = ByteArray(byteLen)
        buf.get(bytes)
        alignReader4(buf)
        return String(bytes, Charsets.UTF_16LE).trimEnd('\u0000')
    }

    private fun alignReader4(buf: ByteBuffer) {
        val mod = buf.position() and 3
        if (mod != 0) {
            val skip = minOf(4 - mod, buf.remaining())
            buf.position(buf.position() + skip)
        }
    }

    private fun align4(value: Int): Int = (value + 3) and 3.inv()

    private fun writeCommonHeader(
        buf: ByteBuffer,
        ptype: Byte,
        flags: Byte,
        fragLength: Int,
        callId: Int,
    ) {
        buf.put(5) // rpc_vers
        buf.put(0) // rpc_vers_minor
        buf.put(ptype)
        buf.put(flags)
        buf.put(0x10); buf.put(0); buf.put(0); buf.put(0) // little-endian IEEE ASCII
        buf.putShort(fragLength.toShort())
        buf.putShort(0) // auth_length
        buf.putInt(callId)
    }
}
