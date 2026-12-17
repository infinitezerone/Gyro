package dev.gyro.core.network

import java.io.BufferedInputStream
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale

/**
 * Shared HTTP Range server helpers reused by both local loopback [RemoteRelayServer]
 * and LAN [dev.gyro.core.network.cast.CastMediaServer].
 */
internal object HttpRangeSupport {

    private const val MAX_HEADER_LINE_BYTES = 8 * 1024

    fun decodeUrlPath(encoded: String): String =
        URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")

    fun parseRange(header: String?, totalSize: Long): Pair<Long, Long>? {
        if (totalSize <= 0L) return null
        if (header == null) return 0L to (totalSize - 1)
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substring(6).trim()
        if (spec.contains(',') || !spec.contains('-')) return null
        val startPart = spec.substringBefore('-').trim()
        val endPart = spec.substringAfter('-').trim()
        if (startPart.isEmpty()) {
            val suffixLength = endPart.toLongOrNull() ?: return null
            if (suffixLength <= 0L) return null
            val start = (totalSize - suffixLength).coerceAtLeast(0L)
            return start to (totalSize - 1)
        }
        val start = startPart.toLongOrNull() ?: return null
        if (start < 0L || start >= totalSize) return null
        val end = if (endPart.isEmpty()) {
            totalSize - 1
        } else {
            (endPart.toLongOrNull() ?: return null).coerceAtMost(totalSize - 1)
        }
        return if (end < start) null else start to end
    }

    fun mimeTypeForPath(relPath: String): String {
        val ext = relPath.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "flv" -> "video/x-flv"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "srt" -> "application/x-subrip"
            "vtt" -> "text/vtt"
            else -> "application/octet-stream"
        }
    }

    fun writeResponse(
        socket: Socket,
        code: Int,
        reason: String,
        length: Int,
        body: ByteArray?,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val headers = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason)
            for ((k, v) in extraHeaders) {
                append("\r\n").append(k).append(": ").append(v)
            }
            append("\r\nContent-Length: ").append(length)
            append("\r\nConnection: close\r\n\r\n")
        }
        socket.getOutputStream().write(headers.toByteArray(Charsets.ISO_8859_1))
        body?.let { socket.getOutputStream().write(it) }
        socket.getOutputStream().flush()
    }

    fun readBoundedLine(stream: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < MAX_HEADER_LINE_BYTES) {
            val byte = stream.read()
            if (byte == -1) return if (sb.isEmpty()) null else sb.toString()
            if (byte == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(byte.toChar())
        }
        return sb.toString().trimEnd('\r')
    }
}
