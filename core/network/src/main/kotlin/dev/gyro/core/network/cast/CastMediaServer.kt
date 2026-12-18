package dev.gyro.core.network.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.HttpRangeSupport
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.network.UpstreamHttpException
import dev.gyro.core.network.di.BaseHttpClient
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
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
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Source backed by [CastMediaServer] so a LAN TV/DLNA renderer can stream local files,
 * `content://` documents, SMB shares, authenticated WebDAV, or header-protected HTTP URLs
 * over plain HTTP with full byte-range seek support.
 */
sealed interface CastStreamSource {
    val fileName: String

    data class Remote(
        val source: RemoteSource,
        val reader: RemoteRangeReader,
        val relPath: String,
        override val fileName: String,
    ) : CastStreamSource

    data class LocalContent(
        val uriString: String,
        override val fileName: String,
        val mimeType: String? = null,
    ) : CastStreamSource

    data class LocalFile(
        val filePath: String,
        override val fileName: String,
    ) : CastStreamSource

    data class ProxiedHttp(
        val url: String,
        val headers: Map<String, String>,
        override val fileName: String,
    ) : CastStreamSource
}

/**
 * LAN URLs produced by [CastMediaServer] for a cast session.
 */
data class CastServeUrls(
    val mediaUrl: String?,
    val subtitleUrl: String? = null,
    val subtitleMimeType: String? = null,
)

/**
 * LAN-facing HTTP Range media server dedicated to active DLNA cast sessions.
 *
 * Security & lifecycle boundaries:
 * - Only started when casting a proxied source; stopped immediately when casting ends.
 * - Requires an unguessable per-session 32-char UUID token in the request path.
 * - Isolated from [dev.gyro.core.network.RemoteRelayServer] (which binds strictly to 127.0.0.1).
 */
@Singleton
class CastMediaServer internal constructor(
    private val context: Context?,
    private val appScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val baseHttpClient: OkHttpClient,
    private val clock: GyroClock = GyroClock.System,
    private val lanAddressProvider: (() -> String?)? = null,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @ApplicationScope appScope: CoroutineScope,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        @BaseHttpClient baseHttpClient: OkHttpClient,
        clock: GyroClock,
    ) : this(
        context = context,
        appScope = appScope,
        ioDispatcher = ioDispatcher,
        baseHttpClient = baseHttpClient,
        clock = clock,
        lanAddressProvider = null,
    )

    private data class CastServeSession(
        val token: String,
        val streamSource: CastStreamSource?,
        val subtitleSource: CastStreamSource.LocalFile?,
        val sessionJob: Job,
        val activeSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet(),
        @Volatile var cachedSize: Long = -1L,
        @Volatile var cachedSubtitleSize: Long = -1L,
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
    private var activeSession: CastServeSession? = null

    /**
     * Starts (or reuses) the LAN HTTP Range server for [streamSource] and returns the
     * full LAN URL `http://<lan-ip>:<port>/<token>/<encodedFileName>`.
     */
    fun startServing(streamSource: CastStreamSource): String =
        startServingSession(streamSource = streamSource, subtitleFilePath = null).mediaUrl
            ?: error("Media URL missing for primary cast stream")

    /**
     * Starts (or reuses) the LAN HTTP Range server for [streamSource] and/or a local companion
     * [subtitleFilePath] (`.srt`, `.vtt`, `.ass`), returning their LAN URLs under the session token.
     */
    fun startServingSession(
        streamSource: CastStreamSource?,
        subtitleFilePath: String?,
    ): CastServeUrls {
        val subtitleSource = subtitleFilePath
            ?.takeIf { it.isNotBlank() }
            ?.let { path -> File(path).takeIf { it.isFile } }
            ?.let { file -> CastStreamSource.LocalFile(filePath = file.absolutePath, fileName = file.name) }
        val lanIp = resolveLanIpv4()
            ?: throw IllegalStateException("No active LAN IPv4 address available for casting")
        return synchronized(lock) {
            lastUsedMs.set(clock.nowEpochMs())
            val current = activeSession
            if (serverSocket?.isClosed == false &&
                current != null &&
                current.streamSource == streamSource &&
                current.subtitleSource == subtitleSource
            ) {
                rearmIdleTimerLocked()
                return@synchronized buildServeUrls(lanIp, serverSocket?.localPort ?: 0, current)
            }
            stopLocked()
            val newSession = CastServeSession(
                token = UUID.randomUUID().toString().replace("-", ""),
                streamSource = streamSource,
                subtitleSource = subtitleSource,
                sessionJob = SupervisorJob(appScope.coroutineContext[Job]),
            )
            val socket = ServerSocket(0, 64, InetAddress.getByName("0.0.0.0"))
            serverSocket = socket
            activeSession = newSession
            sessionGeneration++
            Log.i(
                TAG,
                "cast media server started: host=$lanIp, port=${socket.localPort}, " +
                    "file=${streamSource?.fileName ?: "subtitle-only"}",
            )
            acceptJob = appScope.launch(ioDispatcher) {
                acceptLoop(socket, newSession)
            }
            rearmIdleTimerLocked()
            buildServeUrls(lanIp, socket.localPort, newSession)
        }
    }

    private fun buildServeUrls(lanIp: String, port: Int, session: CastServeSession): CastServeUrls {
        val mediaUrl = session.streamSource?.let { src ->
            buildMediaUrl(lanIp, port, session.token, src.fileName, subPrefix = false)
        }
        val subUrl = session.subtitleSource?.let { sub ->
            buildMediaUrl(lanIp, port, session.token, sub.fileName, subPrefix = true)
        }
        val subMime = session.subtitleSource?.let { HttpRangeSupport.mimeTypeForPath(it.fileName) }
        return CastServeUrls(mediaUrl = mediaUrl, subtitleUrl = subUrl, subtitleMimeType = subMime)
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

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
        }
        activeSession = null
    }

    private fun rearmIdleTimerLocked() {
        idleJob?.cancel()
        val expectedGen = sessionGeneration
        idleJob = appScope.launch {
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

    private suspend fun acceptLoop(socket: ServerSocket, session: CastServeSession) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                return
            }
            lastUsedMs.set(clock.nowEpochMs())
            appScope.launch(ioDispatcher + session.sessionJob) {
                connectionSemaphore.withPermit {
                    handleClient(client, session)
                }
            }
        }
    }

    private fun handleClient(socket: Socket, session: CastServeSession) {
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
                val method = parts[0].uppercase(Locale.US)
                if (method != "GET" && method != "HEAD") {
                    HttpRangeSupport.writeResponse(sock, 405, "Method Not Allowed", 0, null)
                    return
                }
                val rawPath = parts[1].substringBefore('?')
                if (!rawPath.startsWith("/${session.token}/")) {
                    HttpRangeSupport.writeResponse(sock, 403, "Forbidden", 0, null)
                    return
                }
                val isSubtitleRequest = rawPath.startsWith("/${session.token}/sub/")
                serve(sock, session, method, rangeHeader, isSubtitleRequest)
            }
        } catch (t: Exception) {
            Log.w(TAG, "cast media request ended: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            session.activeSockets.remove(socket)
        }
    }

    private fun serve(
        socket: Socket,
        session: CastServeSession,
        method: String,
        rangeHeader: String?,
        isSubtitleRequest: Boolean,
    ) {
        val targetSource = if (isSubtitleRequest) session.subtitleSource else session.streamSource
        if (targetSource == null) {
            HttpRangeSupport.writeResponse(socket, 404, "Not Found", 0, null)
            return
        }
        val totalSize = resolveSize(session, targetSource, isSubtitleRequest, socket) ?: return
        val range = HttpRangeSupport.parseRange(rangeHeader, totalSize)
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
        val mimeType = mimeTypeForSource(targetSource)
        val headers = buildString {
            append(if (rangeHeader != null) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK")
            append("\r\nContent-Type: ").append(mimeType)
            append("\r\nAccept-Ranges: bytes")
            append("\r\nContent-Length: ").append(contentLength)
            append("\r\n").append(HEADER_TRANSFER_MODE).append(": Streaming")
            append("\r\n").append(HEADER_CONTENT_FEATURES).append(": ").append(DLNA_CONTENT_FEATURES)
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
            streamSourceRange(targetSource, start, contentLength, socket.getOutputStream())
            socket.getOutputStream().flush()
        } catch (_: Exception) {
            if (isSubtitleRequest) {
                session.cachedSubtitleSize = -1L
            } else {
                session.cachedSize = -1L
            }
        } finally {
            lastUsedMs.set(clock.nowEpochMs())
            activeStreams.decrementAndGet()
        }
    }

    private fun resolveSize(
        session: CastServeSession,
        targetSource: CastStreamSource,
        isSubtitleRequest: Boolean,
        socket: Socket,
    ): Long? {
        val cached = if (isSubtitleRequest) session.cachedSubtitleSize else session.cachedSize
        if (cached > 0L) return cached
        val size = try {
            querySize(targetSource)
        } catch (e: UpstreamHttpException) {
            HttpRangeSupport.writeResponse(socket, e.statusCode, "Upstream Error", 0, null)
            return null
        } catch (_: Exception) {
            HttpRangeSupport.writeResponse(socket, 502, "Bad Gateway", 0, null)
            return null
        }
        if (size <= 0L) {
            HttpRangeSupport.writeResponse(socket, 404, "Not Found", 0, null)
            return null
        }
        if (isSubtitleRequest) {
            session.cachedSubtitleSize = size
        } else {
            session.cachedSize = size
        }
        return size
    }

    private fun querySize(source: CastStreamSource): Long = when (source) {
        is CastStreamSource.Remote -> source.reader.fileSize(source.source, source.relPath)
        is CastStreamSource.LocalFile -> File(source.filePath).takeIf { it.isFile }?.length() ?: -1L
        is CastStreamSource.LocalContent -> queryContentSize(source.uriString)
        is CastStreamSource.ProxiedHttp -> queryHttpSize(source)
    }

    private fun queryContentSize(uriString: String): Long {
        val resolver = context?.contentResolver ?: return -1L
        val uri = uriString.toUri()
        val afdSize = runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        if (afdSize > 0L) return afdSize
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
            }
        }.getOrNull() ?: -1L
    }

    private fun queryHttpSize(source: CastStreamSource.ProxiedHttp): Long {
        val request = buildHttpRequest(source, "bytes=0-0")
        baseHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw UpstreamHttpException(response.code, "HTTP size probe failed: ${response.code}")
            }
            val contentRange = response.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
            return contentRange ?: response.header("Content-Length")?.toLongOrNull() ?: -1L
        }
    }

    private fun streamSourceRange(
        source: CastStreamSource,
        start: Long,
        length: Long,
        output: OutputStream,
    ) {
        when (source) {
            is CastStreamSource.Remote ->
                source.reader.streamRange(source.source, source.relPath, start, length, output)
            is CastStreamSource.LocalFile -> streamLocalFile(source.filePath, start, length, output)
            is CastStreamSource.LocalContent -> streamLocalContent(source.uriString, start, length, output)
            is CastStreamSource.ProxiedHttp -> streamProxiedHttp(source, start, length, output)
        }
    }

    private fun streamLocalFile(filePath: String, start: Long, length: Long, output: OutputStream) {
        RandomAccessFile(File(filePath), "r").use { raf ->
            raf.seek(start)
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var remaining = length
            while (remaining > 0L) {
                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
    }

    private fun streamLocalContent(uriString: String, start: Long, length: Long, output: OutputStream) {
        val resolver = context?.contentResolver ?: throw IOException("ContentResolver unavailable")
        val uri = uriString.toUri()
        val afd = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("Cannot open $uriString")
        afd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { input ->
                val baseOffset = descriptor.startOffset.coerceAtLeast(0L)
                val positioned = runCatching {
                    input.channel.position(baseOffset + start)
                    true
                }.getOrDefault(false)
                if (!positioned) {
                    skipFully(input, baseOffset + start)
                }
                copyExact(input, output, length)
            }
        }
    }

    private fun streamProxiedHttp(
        source: CastStreamSource.ProxiedHttp,
        start: Long,
        length: Long,
        output: OutputStream,
    ) {
        val end = start + length - 1
        val request = buildHttpRequest(source, "bytes=$start-$end")
        val call = baseHttpClient.newCall(request)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw UpstreamHttpException(response.code, "HTTP range fetch failed: ${response.code}")
            }
            val body = response.body ?: throw IOException("HTTP range fetch empty body")
            body.byteStream().use { input ->
                if (response.code == 200 && start > 0L) {
                    skipFully(input, start)
                }
                copyExact(input, output, length, onWriteError = call::cancel)
            }
        }
    }

    private fun buildHttpRequest(source: CastStreamSource.ProxiedHttp, rangeHeader: String): Request =
        Request.Builder()
            .url(source.url)
            .apply {
                source.headers.forEach { (name, value) -> header(name, value) }
            }
            .header("Range", rangeHeader)
            .build()

    private fun copyExact(
        input: InputStream,
        output: OutputStream,
        length: Long,
        onWriteError: () -> Unit = {},
    ) {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            try {
                output.write(buffer, 0, read)
            } catch (e: IOException) {
                onWriteError()
                throw e
            }
            remaining -= read
        }
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        if (bytesToSkip <= 0L) return
        val discard = ByteArray(minOf(STREAM_BUFFER_BYTES.toLong(), bytesToSkip).toInt())
        var skipped = 0L
        while (skipped < bytesToSkip) {
            val want = bytesToSkip - skipped
            val n = input.skip(want)
            if (n > 0L) {
                skipped += n
                continue
            }
            val r = input.read(discard, 0, minOf(want, discard.size.toLong()).toInt())
            if (r == -1) break
            skipped += r
        }
    }

    private fun mimeTypeForSource(source: CastStreamSource): String {
        if (source is CastStreamSource.LocalContent && !source.mimeType.isNullOrBlank()) {
            return source.mimeType
        }
        return HttpRangeSupport.mimeTypeForPath(source.fileName)
    }

    private fun resolveLanIpv4(): String? {
        lanAddressProvider?.invoke()?.let { return it }
        val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeLink = cm?.activeNetwork?.let { network ->
            val caps = cm.getNetworkCapabilities(network)
            val isLan = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (isLan) cm.getLinkProperties(network) else null
        }
        activeLink?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
            ?.let { return it }

        return runCatching {
            NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    private fun buildMediaUrl(
        host: String,
        port: Int,
        token: String,
        fileName: String,
        subPrefix: Boolean = false,
    ): String {
        val safeName = fileName.ifBlank { "media.mp4" }
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { "media.mp4" }
        val encoded = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
        val prefix = if (subPrefix) "/sub" else ""
        return "http://$host:$port/$token$prefix/$encoded"
    }

    private companion object {
        private const val TAG = "Gyro/CastMediaServer"
        private val WHITESPACE_REGEX = Regex("\\s+")
        private const val MAX_CONCURRENT_CONNECTIONS = 16
        private const val MAX_HEADER_LINES = 64
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val REQUEST_TIMEOUT_MS = 15_000
        private const val IDLE_TIMEOUT_MS = 60 * 60_000L
        private const val HEADER_TRANSFER_MODE = "transferMode.dlna.org"
        private const val HEADER_CONTENT_FEATURES = "contentFeatures.dlna.org"
        private const val DLNA_CONTENT_FEATURES =
            "DLNA.ORG_OP=01;DLNA.ORG_FLAGS=01700000000000000000000000000000"
    }
}
