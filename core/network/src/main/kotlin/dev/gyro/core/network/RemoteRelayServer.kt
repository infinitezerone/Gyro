package dev.gyro.core.network

import android.util.Log
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.RemoteSource
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 本地 HTTP Range 中继：把 [RemoteRangeReader] 可读的远端文件（目前 SMB / 带自定义头的 WebDAV）
 * 以 `http://127.0.0.1:<port>/<token>/<path>` 的形式喂给 mpv。mpv 的 Range 请求映射为
 * 远端偏移读，seek 天然成立；`http://127.0.0.1` 自动命中引擎现有的网络缓存分级（64MB demuxer）。
 *
 * 安全边界：仅绑定 127.0.0.1、路径必须携带随机 token、随播放会话惰性启动并在
 * 空闲后自动关闭，不向局域网暴露任何端口。
 */
@Singleton
class RemoteRelayServer @Inject constructor(
    @ApplicationScope private val appScope: CoroutineScope,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val clock: GyroClock = GyroClock.System,
) {

    private data class RelaySession(
        val token: String,
        val source: RemoteSource,
        val reader: RemoteRangeReader,
        val sessionJob: Job,
        val activeSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet(),
        val fileSizeCache: ConcurrentHashMap<String, Long> = ConcurrentHashMap(),
    )

    private val lock = Any()
    private val connectionSemaphore = Semaphore(MAX_CONCURRENT_CONNECTIONS)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var idleJob: Job? = null
    private val lastUsedMs = AtomicLong(0L)
    private val activeStreams = AtomicInteger(0)
    private var sessionGeneration: Long = 0L

    @Volatile
    private var activeSession: RelaySession? = null

    /** 确保中继已为 [source]（以 [reader] 读取）运行，返回基址 `http://127.0.0.1:<port>/<token>`。 */
    fun ensureStarted(source: RemoteSource, reader: RemoteRangeReader): String =
        synchronized(lock) {
            lastUsedMs.set(clock.nowEpochMs())
            val current = activeSession
            if (serverSocket?.isClosed == false &&
                current != null &&
                current.source == source &&
                current.reader === reader
            ) {
                rearmIdleTimerLocked()
                return baseUrlLocked(current.token)
            }
            stopLocked()
            val newSession = RelaySession(
                token = UUID.randomUUID().toString().replace("-", ""),
                source = source,
                reader = reader,
                sessionJob = SupervisorJob(appScope.coroutineContext[Job]),
            )
            // 必须显式绑定 IPv4 回环：部分设备的 getLoopbackAddress() 返回 ::1（IPv6），
            // 而 baseUrl() 固定输出 127.0.0.1 — 绑错族会让 mpv 的 IPv4 连接全部 RST。
            val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            activeSession = newSession
            sessionGeneration++
            Log.i(TAG, "relay started: port=${socket.localPort}, source=${source.name}")
            acceptJob = appScope.launch(ioDispatcher) {
                acceptLoop(socket, newSession)
            }
            rearmIdleTimerLocked()
            baseUrlLocked(newSession.token)
        }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    /** 若当前中继正在服务指定 [sourceId]，立即停止（供编辑或删除来源时清理活跃会话）。 */
    fun stopIfSource(sourceId: String) {
        if (sourceId.isBlank()) return
        synchronized(lock) {
            if (activeSession?.source?.id == sourceId) {
                stopLocked()
            }
        }
    }

    fun baseUrl(): String = synchronized(lock) {
        baseUrlLocked(activeSession?.token.orEmpty())
    }

    private fun baseUrlLocked(token: String): String =
        "http://127.0.0.1:${serverSocket?.localPort ?: 0}/$token"

    private fun stopLocked() {
        sessionGeneration++
        idleJob?.cancel()
        idleJob = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSession?.let { session ->
            session.activeSockets.forEach { sock -> runCatching { sock.close() } }
            session.activeSockets.clear()
            session.sessionJob.cancel()
            session.fileSizeCache.clear()
        }
        activeSession = null
    }

    private fun rearmIdleTimerLocked() {
        idleJob?.cancel()
        val expectedGen = sessionGeneration
        idleJob = appScope.launch {
            // 周期性检查而不是一次性 delay：窗口期内有活动就再来一轮，
            // 直到真正空闲才 stop——一次性检查若碰上活动会让中继永不回收。
            while (isActive) {
                delay(IDLE_TIMEOUT_MS)
                val stopped = synchronized(lock) {
                    if (sessionGeneration == expectedGen &&
                        activeStreams.get() == 0 &&
                        clock.nowEpochMs() - lastUsedMs.get() >= IDLE_TIMEOUT_MS
                    ) {
                        stopLocked()
                        true
                    } else {
                        false
                    }
                }
                if (stopped) return@launch
            }
        }
    }

    private suspend fun acceptLoop(socket: ServerSocket, session: RelaySession) {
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
            lastUsedMs.set(clock.nowEpochMs())
            Log.i(TAG, "accepted connection from ${client.remoteSocketAddress}")
            appScope.launch(ioDispatcher + session.sessionJob) {
                connectionSemaphore.withPermit {
                    handle(client, session)
                }
            }
        }
    }

    /** 单个 HTTP 请求：校验方法与 token → 解析 Range → 远端偏移读 → 分块转发 → 关闭。 */
    private fun handle(socket: Socket, session: RelaySession) {
        session.activeSockets.add(socket)
        try {
            socket.use { sock ->
                sock.soTimeout = REQUEST_TIMEOUT_MS
                val reader = BufferedInputStream(sock.getInputStream(), 8 * 1024)
                val requestLine = readBoundedLine(reader) ?: return
                var rangeHeader: String? = null
                var lineCount = 0
                while (lineCount < MAX_HEADER_LINES) {
                    val line = readBoundedLine(reader) ?: break
                    if (line.isEmpty()) break
                    lineCount++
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
                if (!rawPath.startsWith("/${session.token}/")) {
                    writeResponse(sock, 403, "Forbidden", 0, null)
                    return
                }
                val relPath = decodeUrlPath(rawPath.removePrefix("/${session.token}/").trim('/'))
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
                serve(sock, session, method, relPath, rangeHeader)
            }
        } catch (t: Exception) {
            Log.w(TAG, "relay request failed: ${t.javaClass.simpleName}: ${t.message}")
            // 客户端断开或读流失败：连接由 use{} 关闭，mpv 会自行重试。
        } finally {
            session.activeSockets.remove(socket)
        }
    }

    private fun serve(
        socket: Socket,
        session: RelaySession,
        method: String,
        relPath: String,
        rangeHeader: String?,
    ) {
        val totalSize = try {
            session.fileSizeCache[relPath]
                ?: session.reader.fileSize(session.source, relPath).also { size ->
                    if (size > 0L) session.fileSizeCache[relPath] = size
                }
        } catch (e: UpstreamHttpException) {
            val (code, reason) = when (e.statusCode) {
                401 -> 401 to "Unauthorized"
                403 -> 403 to "Forbidden"
                404 -> 404 to "Not Found"
                410 -> 410 to "Gone"
                else -> 502 to "Bad Gateway"
            }
            writeResponse(socket, code, reason, 0, null)
            return
        } catch (_: Exception) {
            writeResponse(socket, 502, "Bad Gateway", 0, null)
            return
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

        lastUsedMs.set(clock.nowEpochMs())
        activeStreams.incrementAndGet()
        try {
            session.reader.streamRange(session.source, relPath, start, contentLength, socket.getOutputStream())
            socket.getOutputStream().flush()
        } catch (_: ClientWriteAbortedException) {
            // 客户端（如 mpv Seek）主动关闭了本次 HTTP 连接：保留 fileSizeCache 供下次 Seek 复用。
        } catch (_: Exception) {
            // 远端读取失败：使该路径大小缓存失效，连接随 use{} 关闭由 mpv 重试。
            session.fileSizeCache.remove(relPath)
        } finally {
            lastUsedMs.set(clock.nowEpochMs())
            activeStreams.decrementAndGet()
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

    private fun readBoundedLine(stream: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < MAX_HEADER_LINE_BYTES) {
            val byte = stream.read()
            if (byte == -1) return if (sb.isEmpty()) null else sb.toString()
            if (byte == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(byte.toChar())
        }
        return sb.toString().trimEnd('\r')
    }

    internal companion object {
        private const val TAG = "Gyro/RemoteRelay"
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val MAX_CONCURRENT_CONNECTIONS = 16
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
        private const val MAX_HEADER_LINES = 64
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
