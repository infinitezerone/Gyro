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
 * Local HTTP Range relay: serves remote files readable by [RemoteRangeReader] (currently SMB / WebDAV with custom headers)
 * to mpv as `http://127.0.0.1:<port>/<token>/<path>`. mpv's Range requests map to remote offset reads, so seeking works naturally;
 * `http://127.0.0.1` automatically hits the engine's existing network cache tier (64MB demuxer).
 *
 * Security boundary: binds only 127.0.0.1, paths must carry a random token, starts lazily per playback session and stops
 * automatically when idle; no port is exposed to the LAN.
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

    /** Ensures the relay is running for [source] (read via [reader]) and returns the base URL `http://127.0.0.1:<port>/<token>`. */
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
            // Must explicitly bind the IPv4 loopback: on some devices getLoopbackAddress() returns ::1 (IPv6),
            // while baseUrl() always emits 127.0.0.1 -- binding the wrong family makes all of mpv's IPv4 connections get RST.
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

    /** Stops the relay immediately if it is serving [sourceId] (cleans up active sessions when a source is edited or deleted). */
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
            // Check periodically instead of a one-shot delay: if there was activity in the window, run another round,
            // until truly idle; a one-shot check that hits activity would leave the relay unreclaimed forever.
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
            // An incoming connection means activity (mpv is requesting); restart the idle timer from now --
            // otherwise a long pause (no Range requests) lets the idle timer kill a relay that is still alive.
            lastUsedMs.set(clock.nowEpochMs())
            Log.i(TAG, "accepted connection from ${client.remoteSocketAddress}")
            appScope.launch(ioDispatcher + session.sessionJob) {
                connectionSemaphore.withPermit {
                    handle(client, session)
                }
            }
        }
    }

    /** Single HTTP request: validate method and token -> parse Range -> remote offset read -> chunked forward -> close. */
    private fun handle(socket: Socket, session: RelaySession) {
        session.activeSockets.add(socket)
        try {
            socket.use { sock ->
                sock.soTimeout = REQUEST_TIMEOUT_MS
                val reader = BufferedInputStream(sock.getInputStream(), 8 * 1024)
                val requestLine = HttpRangeSupport.readBoundedLine(reader) ?: return
                var rangeHeader: String? = null
                var lineCount = 0
                while (lineCount < MAX_HEADER_LINES) {
                    val line = HttpRangeSupport.readBoundedLine(reader) ?: break
                    if (line.isEmpty()) break
                    lineCount++
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }
                val parts = requestLine.trim().split(WHITESPACE_REGEX)
                if (parts.size < 2) return
                val method = parts[0].uppercase(java.util.Locale.US)
                if (method != "GET" && method != "HEAD") {
                    HttpRangeSupport.writeResponse(sock, 405, "Method Not Allowed", 0, null)
                    return
                }
                val rawPath = parts[1].substringBefore('?')
                if (!rawPath.startsWith("/${session.token}/")) {
                    HttpRangeSupport.writeResponse(sock, 403, "Forbidden", 0, null)
                    return
                }
                val relPath = decodeUrlPath(rawPath.removePrefix("/${session.token}/").trim('/'))
                if (relPath.isEmpty()) {
                    HttpRangeSupport.writeResponse(sock, 404, "Not Found", 0, null)
                    return
                }
                val segments = relPath.split('/', '\\')
                if (segments.any { it == ".." || it == "." }) {
                    HttpRangeSupport.writeResponse(sock, 400, "Bad Request", 0, null)
                    return
                }
                Log.i(TAG, "serve: method=$method, path=$relPath, range=$rangeHeader")
                serve(sock, session, method, relPath, rangeHeader)
            }
        } catch (t: Exception) {
            Log.w(TAG, "relay request failed: ${t.javaClass.simpleName}: ${t.message}")
            // Client disconnected or read failed: the connection is closed by use{}, and mpv retries on its own.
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
            HttpRangeSupport.writeResponse(socket, code, reason, 0, null)
            return
        } catch (_: Exception) {
            HttpRangeSupport.writeResponse(socket, 502, "Bad Gateway", 0, null)
            return
        }
        if (totalSize <= 0L) {
            HttpRangeSupport.writeResponse(socket, 404, "Not Found", 0, null)
            return
        }
        val range = parseRange(rangeHeader, totalSize)
        if (range == null) {
            HttpRangeSupport.writeResponse(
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
            // The client (e.g. mpv seek) actively closed this HTTP connection: keep fileSizeCache for the next seek.
        } catch (_: Exception) {
            // Remote read failed: invalidate the cached size for this path; the connection closes via use{} and mpv retries.
            session.fileSizeCache.remove(relPath)
        } finally {
            lastUsedMs.set(clock.nowEpochMs())
            activeStreams.decrementAndGet()
        }
    }

    internal companion object {
        private const val TAG = "Gyro/RemoteRelay"
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val MAX_CONCURRENT_CONNECTIONS = 16
        private const val MAX_HEADER_LINES = 64
        const val REQUEST_TIMEOUT_MS = 15_000

                /**
         * Idle self-destruct threshold. Must cover 'pauses far longer than expected': mpv sends no requests while paused,
         * and the timer is only refreshed by accept/serve. 30 minutes is generous, and the relay binds only 127.0.0.1, so keeping it costs nothing.
         */
        const val IDLE_TIMEOUT_MS = 30 * 60_000L

        internal fun decodeUrlPath(encoded: String): String =
            HttpRangeSupport.decodeUrlPath(encoded)

        internal fun parseRange(header: String?, totalSize: Long): Pair<Long, Long>? =
            HttpRangeSupport.parseRange(header, totalSize)

        internal fun mimeTypeForPath(relPath: String): String =
            HttpRangeSupport.mimeTypeForPath(relPath)
    }
}
