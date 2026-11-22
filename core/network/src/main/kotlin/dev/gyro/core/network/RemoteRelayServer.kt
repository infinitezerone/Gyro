package dev.gyro.core.network

import android.util.Log
import dev.gyro.core.common.dispatcher.ApplicationScope
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 本地 HTTP Range 中继：把 [RemoteRangeReader] 可读的远端文件（目前 SMB）
 * 以 `http://127.0.0.1:<port>/<token>/<path>` 的形式喂给 mpv。mpv 的 Range 请求映射为
 * 远端偏移读，seek 天然成立；`http://127.0.0.1` 自动命中引擎现有的网络缓存分级（64MB demuxer）。
 *
 * 安全边界：仅绑定 127.0.0.1、路径必须携带随机 token、随播放会话惰性启动并在
 * 空闲后自动关闭，不向局域网暴露任何端口。
 */
@Singleton
class RemoteRelayServer @Inject constructor(
    @ApplicationScope private val appScope: CoroutineScope,
) {

    private val lock = Any()
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var token: String = ""

    @Volatile
    private var activeSource: dev.gyro.core.model.RemoteSource? = null

    @Volatile
    private var activeReader: RemoteRangeReader? = null

    private var acceptThread: Thread? = null
    private val lastUsedMs = AtomicLong(0)
    private var idleJob: Job? = null
    private val fileSizeCache = ConcurrentHashMap<String, Long>()
    private val connectionExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "gyro-remote-relay-conn").apply { isDaemon = true }
    }

    /** 确保中继已为 [source]（以 [reader] 读取）运行，返回基址 `http://127.0.0.1:<port>/<token>`。 */
    fun ensureStarted(source: dev.gyro.core.model.RemoteSource, reader: RemoteRangeReader): String =
        synchronized(lock) {
            lastUsedMs.set(System.currentTimeMillis())
            if (serverSocket?.isClosed == false && activeSource == source && activeReader === reader) {
                rearmIdleTimer()
                return baseUrl()
            }
            stopLocked()
            activeSource = source
            activeReader = reader
            token = UUID.randomUUID().toString().replace("-", "")
            // 必须显式绑定 IPv4 回环：部分设备的 getLoopbackAddress() 返回 ::1（IPv6），
            // 而 baseUrl() 固定输出 127.0.0.1 — 绑错族会让 mpv 的 IPv4 连接全部 RST。
            val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            Log.i(TAG, "relay started: port=${socket.localPort}, source=${source.name}")
            acceptThread = Thread({ acceptLoop(socket) }, "gyro-remote-relay").apply {
                isDaemon = true
                start()
            }
            rearmIdleTimer()
            baseUrl()
        }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    fun baseUrl(): String = "http://127.0.0.1:${serverSocket?.localPort ?: 0}/$token"

    private fun stopLocked() {
        idleJob?.cancel()
        idleJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSource = null
        activeReader = null
        fileSizeCache.clear()
    }

    private fun rearmIdleTimer() {
        idleJob?.cancel()
        idleJob = appScope.launch {
            // 周期性检查而不是一次性 delay：窗口期内有活动就再来一轮，
            // 直到真正空闲才 stop——一次性检查若碰上活动会让中继永不回收。
            while (true) {
                delay(IDLE_TIMEOUT_MS)
                if (System.currentTimeMillis() - lastUsedMs.get() >= IDLE_TIMEOUT_MS) {
                    stop()
                    return@launch
                }
            }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        Log.i(TAG, "accept loop running on port=${socket.localPort}")
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                Log.w(TAG, "accept loop ended: closed=${socket.isClosed}")
                return
            }
            // 有连接进来就是活跃（mpv 在请求），空闲计时从此刻重新起算——
            // 否则长时间暂停播放（无 Range 请求）会让空闲计时器关掉还活着的中继。
            lastUsedMs.set(System.currentTimeMillis())
            Log.i(TAG, "accepted connection from ${client.remoteSocketAddress}")
            connectionExecutor.execute { handle(client) }
        }
    }

    /** 单个 HTTP 请求：校验方法与 token → 解析 Range → 远端偏移读 → 分块转发 → 关闭。 */
    private fun handle(socket: Socket) {
        try {
            socket.use { sock ->
                sock.setSoTimeout(REQUEST_TIMEOUT_MS)
                val reader = BufferedInputStream(sock.getInputStream(), 8 * 1024)
                val requestLine = readLine(reader) ?: return
                var rangeHeader: String? = null
                while (true) {
                    val line = readLine(reader) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }
                val parts = requestLine.trim().split(WHITESPACE_REGEX)
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                if (method != "GET" && method != "HEAD") {
                    writeResponse(sock, 405, "Method Not Allowed", 0, null)
                    return
                }
                val rawPath = parts[1].substringBefore('?')
                if (!rawPath.startsWith("/$token/")) {
                    writeResponse(sock, 403, "Forbidden", 0, null)
                    return
                }
                val relPath = decodeUrlPath(rawPath.removePrefix("/$token/").trim('/'))
                if (relPath.isEmpty()) {
                    writeResponse(sock, 404, "Not Found", 0, null)
                    return
                }
                val segments = relPath.split('/', '\\')
                if (segments.any { it == ".." || it == "." }) {
                    writeResponse(sock, 400, "Bad Request", 0, null)
                    return
                }
                Log.i(TAG, "serve: method=$method, path=$relPath, range=$rangeHeader")
                serve(sock, method, relPath, rangeHeader)
            }
        } catch (t: Exception) {
            Log.w(TAG, "relay request failed: ${t.javaClass.simpleName}: ${t.message}")
            // 客户端断开或读流失败：连接由 use{} 关闭，mpv 会自行重试。
        }
    }

    private fun serve(socket: Socket, method: String, relPath: String, rangeHeader: String?) {
        val source = activeSource ?: return
        val reader = activeReader ?: return
        val totalSize = fileSizeCache[relPath] ?: reader.fileSize(source, relPath).also { size ->
            if (size > 0L) fileSizeCache[relPath] = size
        }
        if (totalSize <= 0L) {
            writeResponse(socket, 404, "Not Found", 0, null)
            return
        }
        val range = parseRange(rangeHeader, totalSize)
        if (range == null) {
            writeResponse(
                socket = socket,
                code = 416,
                reason = "Range Not Satisfiable",
                length = 0,
                body = null,
                extraHeaders = mapOf("Content-Range" to "bytes */$totalSize"),
            )
            return
        }
        val (start, endInclusive) = range
        val contentLength = endInclusive - start + 1
        val headers = buildString {
            append(if (rangeHeader != null) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK")
            append("\r\nContent-Type: ").append(mimeTypeForPath(relPath))
            append("\r\nAccept-Ranges: bytes")
            append("\r\nContent-Length: ").append(contentLength)
            if (rangeHeader != null) {
                append("\r\nContent-Range: bytes ").append(start)
                    .append('-').append(endInclusive).append('/').append(totalSize)
            }
            append("\r\nConnection: close\r\n\r\n")
        }
        socket.getOutputStream().write(headers.toByteArray(Charsets.ISO_8859_1))
        socket.getOutputStream().flush()
        if (method == "HEAD") return

        lastUsedMs.set(System.currentTimeMillis())
        try {
            reader.streamRange(source, relPath, start, contentLength, socket.getOutputStream())
            socket.getOutputStream().flush()
        } catch (_: ClientWriteAbortedException) {
            // 客户端（如 mpv Seek）主动关闭了本次 HTTP 连接：保留 fileSizeCache 供下次 Seek 复用。
        } catch (_: Exception) {
            // 远端读取失败：使该路径大小缓存失效，连接随 use{} 关闭由 mpv 重试。
            fileSizeCache.remove(relPath)
        }
    }

    private fun writeResponse(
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

    private fun readLine(stream: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val byte = stream.read()
            if (byte == -1) return if (sb.isEmpty()) null else sb.toString()
            if (byte == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(byte.toChar())
        }
    }

    internal companion object {
        private const val TAG = "Gyro/RemoteRelay"
        private val WHITESPACE_REGEX = Regex("\\s+")
        const val REQUEST_TIMEOUT_MS = 15_000

        /**
         * 空闲自毁阈值。必须覆盖「暂停远超预期」的场景：暂停期间 mpv 不发任何请求，
         * 计时只靠 accept/serve 刷新。30 分钟足够宽，且中继只绑 127.0.0.1，多留无风险。
         */
        const val IDLE_TIMEOUT_MS = 30 * 60_000L

        internal fun decodeUrlPath(encoded: String): String =
            URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")

        internal fun parseRange(header: String?, totalSize: Long): Pair<Long, Long>? {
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
            if (end < start) return null
            return start to end
        }

        internal fun mimeTypeForPath(relPath: String): String {
            val ext = relPath.substringAfterLast('.', "").lowercase(Locale.US)
            return when (ext) {
                "mkv" -> "video/x-matroska"
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "ts", "m2ts" -> "video/mp2t"
                "avi" -> "video/x-msvideo"
                "mov" -> "video/quicktime"
                else -> "application/octet-stream"
            }
        }
    }
}
