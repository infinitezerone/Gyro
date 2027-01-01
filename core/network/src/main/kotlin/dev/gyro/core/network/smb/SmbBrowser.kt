package dev.gyro.core.network.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.network.ClientWriteAbortedException
import dev.gyro.core.network.RemoteBrowser
import dev.gyro.core.network.RemoteRangeReader
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import java.io.IOException
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import dev.gyro.core.network.RemoteListingCache
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * SMB2/3 browser (smbj).
 *
 * - Supports an explicit share name or auto-enumeration when empty: with `source.share` empty, the root uses `IPC$`/`srvsvc`
 * to list disk share folders and routes to the share by first path segment;
 * - Maintains a persistent connection pool per `(source, shareName)`, locking only when acquiring/rebuilding [DiskShare]; actual file reads and
 * directory listings run concurrently outside the lock, so seeking and subtitle fetching never block each other;
 * - Ships [RemoteListingCache] in-memory listing cache (5 minute TTL) for fast SWR opens.
 */
@Singleton
class SmbBrowser @Inject constructor(
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val listingCache: RemoteListingCache = RemoteListingCache(),
) : RemoteBrowser, RemoteRangeReader {

    private data class CachedShare(
        val source: RemoteSource,
        val shareName: String,
        val connection: Connection,
        val share: DiskShare,
    )

    private val smbClient: SMBClient by lazy {
        val config = SmbConfig.builder()
            .withTimeout(15, TimeUnit.SECONDS)
            .withSoTimeout(30, TimeUnit.SECONDS)
            .withReadBufferSize(READ_BUFFER_BYTES)
            .withDialects(
                SMB2Dialect.SMB_3_1_1,
                SMB2Dialect.SMB_3_0_2,
                SMB2Dialect.SMB_3_0,
                SMB2Dialect.SMB_2_1,
                SMB2Dialect.SMB_2_0_2,
            )
            .withDfsEnabled(false)
            .withMultiProtocolNegotiate(true)
            .withSigningRequired(false)
            .withEncryptData(false)
            .build()
        SMBClient(config)
    }

    private val poolLock = Any()
    private val sharePool = mutableMapOf<String, CachedShare>()
    private val connectLocks = ConcurrentHashMap<String, Any>()

    override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        withContext(ioDispatcher) {
            val target = resolveShareAndRelativePath(source, path)
            val entries = if (target == null) {
                enumerateShares(source)
                    .sortedBy { it.lowercase() }
                    .map { share ->
                        RemoteFileEntry(
                            name = share,
                            path = "/$share",
                            isDirectory = true,
                        )
                    }
            } else {
                val (shareName, subPath) = target
                withShare(source, shareName) { share ->
                    val dirPath = toSmbPath(subPath)
                    val result = mutableListOf<RemoteFileEntry>()
                    for (info in share.list(dirPath)) {
                        val name = info.fileName
                        if (name == "." || name == "..") continue
                        result += RemoteFileEntry(
                            name = name,
                            path = joinPath(path, name),
                            isDirectory = (info.fileAttributes and FILE_ATTRIBUTE_DIRECTORY) != 0L,
                            sizeBytes = info.endOfFile,
                            lastModifiedMs = info.lastWriteTime?.toEpochMillis()?.coerceAtLeast(0L) ?: 0L,
                        )
                    }
                    result
                }
            }
            listingCache.put(source.id, path, entries)
            entries
        }

    override fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? =
        listingCache.get(sourceId, path)

    private val sourceGenerations = mutableMapOf<String, Long>()

    /** Invalidates the directory cache and SMB connections for the given source (e.g. after its config is edited or deleted). */
    override fun invalidateSource(sourceId: String) {
        if (sourceId.isBlank()) return
        listingCache.invalidateSource(sourceId)
        val prefix = "$sourceId#"
        val removedEntries = synchronized(poolLock) {
            sourceGenerations[sourceId] = (sourceGenerations[sourceId] ?: 0L) + 1L
            val matchingKeys = sharePool.keys.filter { it.startsWith(prefix) }
            matchingKeys.mapNotNull { key ->
                connectLocks.remove(key)
                sharePool.remove(key)
            }
        }
        for (entry in removedEntries) {
            runCatching { entry.share.close() }
            runCatching { entry.connection.close() }
        }
    }

    override suspend fun testConnection(source: RemoteSource) {
        withContext(ioDispatcher) {
            val explicitShare = source.share.trim('/', '\\')
            if (explicitShare.isNotEmpty()) {
                withShare(source, explicitShare) { share ->
                    share.list("")
                }
            } else {
                enumerateShares(source)
            }
        }
    }

    /** Invalidates all cached SMB connections and directory caches. */
    internal fun invalidateConnection() {
        val entries = synchronized(poolLock) {
            sharePool.values.toList().also { sharePool.clear() }
        }
        listingCache.clear()
        for (entry in entries) {
            runCatching { entry.share.close() }
            runCatching { entry.connection.close() }
        }
    }

    /** Remote file size (for the relay to compute Content-Range). */
    override fun fileSize(source: RemoteSource, path: String): Long {
        val (shareName, subPath) = resolveShareAndRelativePath(source, path)
            ?: throw IllegalArgumentException("SMB share missing in path: $path")
        return withShare(source, shareName) { share ->
            openReadHandle(share, subPath).use { file ->
                file.fileInformation.standardInformation.endOfFile
            }
        }
    }

        /**
     * Writes [length] bytes of [path] into [output] from [start] (one relay HTTP response body).
     * Returns the actual byte count; only SMB transport failures invalidate the connection, while downstream [output] write failures (e.g. a client seek disconnect)
     * throw [ClientWriteAbortedException] without destroying the SMB connection.
     */
    override fun streamRange(
        source: RemoteSource,
        path: String,
        start: Long,
        length: Long,
        output: OutputStream,
    ): Long {
        val (shareName, subPath) = resolveShareAndRelativePath(source, path)
            ?: throw IllegalArgumentException("SMB share missing in path: $path")
        return withShare(source, shareName) { share ->
            openReadHandle(share, subPath).use { file ->
                val buffer = ByteArray(CHUNK_BYTES)
                var fileOffset = start
                var remaining = length
                while (remaining > 0) {
                    val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                    val read = file.read(buffer, fileOffset, 0, toRead)
                    if (read <= 0) break
                    try {
                        output.write(buffer, 0, read)
                    } catch (io: IOException) {
                        throw ClientWriteAbortedException(io)
                    }
                    fileOffset += read
                    remaining -= read
                }
                length - remaining
            }
        }
    }

    private fun enumerateShares(source: RemoteSource): List<String> {
        val (connection, session) = openAuthenticatedSession(source)
        return try {
            SmbShareEnumerator.enumerateDiskShares(session, source.host)
        } finally {
            runCatching { session.close() }
            runCatching { connection.close() }
        }
    }

    /** Runs [block] outside the connection lock so long streams do not hold it and block concurrent seeks, listings or subtitle fetches. */
    private fun <T> withShare(source: RemoteSource, shareName: String, block: (DiskShare) -> T): T {
        val share = getOrConnectShare(source, shareName)
        return try {
            block(share)
        } catch (transport: TransportException) {
            invalidateShare(source, shareName, share)
            throw transport
        } catch (runtime: SMBRuntimeException) {
            if (hasTransportCause(runtime)) {
                invalidateShare(source, shareName, share)
            }
            throw runtime
        }
    }

    private fun getOrConnectShare(source: RemoteSource, shareName: String): DiskShare {
        val key = sharePoolKey(source, shareName)
        synchronized(poolLock) {
            val cached = sharePool[key]
            if (cached != null &&
                cached.source == source &&
                cached.shareName == shareName &&
                cached.share.isConnected
            ) {
                return cached.share
            }
        }
        val keyLock = connectLocks.computeIfAbsent(key) { Any() }
        return synchronized(keyLock) {
            synchronized(poolLock) {
                val cached = sharePool[key]
                if (cached != null &&
                    cached.source == source &&
                    cached.shareName == shareName &&
                    cached.share.isConnected
                ) {
                    return@synchronized cached.share
                }
            }
            val stale = synchronized(poolLock) { sharePool.remove(key) }
            if (stale != null) {
                runCatching { stale.share.close() }
                runCatching { stale.connection.close() }
            }
            val gen = synchronized(poolLock) { sourceGenerations[source.id] ?: 0L }
            val created = connectShare(source, shareName)
            var invalidated = false
            val replaced = synchronized(poolLock) {
                if ((sourceGenerations[source.id] ?: 0L) != gen) {
                    invalidated = true
                    null
                } else {
                    sharePool.put(key, created)
                }
            }
            if (invalidated) {
                runCatching { created.share.close() }
                runCatching { created.connection.close() }
                throw IOException("SMB source ${source.id} was invalidated while connecting")
            }
            if (replaced != null) {
                runCatching { replaced.share.close() }
                runCatching { replaced.connection.close() }
            }
            created.share
        }
    }

    private fun invalidateShare(source: RemoteSource, shareName: String, share: DiskShare) {
        val key = sharePoolKey(source, shareName)
        val removed = synchronized(poolLock) {
            val current = sharePool[key]
            if (current != null && current.share === share) {
                connectLocks.remove(key)
                sharePool.remove(key)
            } else {
                null
            }
        }
        if (removed != null) {
            runCatching { removed.share.close() }
            runCatching { removed.connection.close() }
        }
    }

    private fun connectShare(source: RemoteSource, shareName: String): CachedShare {
        val (connection, session) = openAuthenticatedSession(source)
        try {
            val share = session.connectShare(shareName) as DiskShare
            return CachedShare(
                source = source,
                shareName = shareName,
                connection = connection,
                share = share,
            )
        } catch (t: Throwable) {
            runCatching { session.close() }
            runCatching { connection.close() }
            throw t
        }
    }

    private fun openAuthenticatedSession(source: RemoteSource): Pair<Connection, Session> {
        // Port 0 (unconfigured) falls back to smbj's default 445; otherwise honor the port configured on the source (NAS port mapping).
        val connection = if (source.port > 0) {
            smbClient.connect(source.host, source.port)
        } else {
            smbClient.connect(source.host)
        }
        try {
            val auth = if (source.isAnonymous) {
                AuthenticationContext.anonymous()
            } else {
                AuthenticationContext(
                    source.username,
                    source.password.toCharArray(),
                    source.domain.ifBlank { null },
                )
            }
            val session = try {
                connection.authenticate(auth)
            } catch (t: Throwable) {
                if (!source.isAnonymous) throw t
                // On some NAS devices 'anonymous' is really a guest account: when the NULL session is rejected, retry as guest,
                // and rethrow the original exception if that still fails (error semantics unchanged).
                try {
                    connection.authenticate(AuthenticationContext("guest", charArrayOf(), null))
                } catch (_: Throwable) {
                    throw t
                }
            }
            return connection to session
        } catch (t: Throwable) {
            runCatching { connection.close() }
            throw t
        }
    }

    private fun openReadHandle(share: DiskShare, relativePath: String) =
        share.openFile(
            toSmbPath(relativePath),
            EnumSet.of(AccessMask.GENERIC_READ),
            EnumSet.noneOf(FileAttributes::class.java),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.noneOf(SMB2CreateOptions::class.java),
        )

    private fun sharePoolKey(source: RemoteSource, shareName: String): String =
        "${source.id.ifBlank { "${source.host}:${source.port}/${source.username}" }}#$shareName"

    private fun hasTransportCause(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is TransportException) return true
            current = current.cause
        }
        return false
    }

    private fun joinPath(parent: String, name: String): String =
        "${parent.trimEnd('/')}/$name".let { if (parent.isBlank()) "/$name" else it }

    internal companion object {
        const val FILE_ATTRIBUTE_DIRECTORY = 0x10L
        const val CHUNK_BYTES = 512 * 1024
        const val READ_BUFFER_BYTES = 1024 * 1024

        /** SMB2 protocol paths require backslash separators with no leading or trailing slash. */
        internal fun toSmbPath(path: String): String = path.trim('/').replace('/', '\\')

                /**
         * Resolves `(shareName, path relative to share)`:
         * - with `source.share` configured explicitly, returns `(share, path.trim('/'))` directly;
         * - with `source.share` empty, the root returns `null` (triggering share enumeration), and a non-empty path takes its first segment as the share name.
         */
        internal fun resolveShareAndRelativePath(
            source: RemoteSource,
            path: String,
        ): Pair<String, String>? {
            val explicitShare = source.share.trim('/', '\\')
            if (explicitShare.isNotEmpty()) {
                return explicitShare to path.trim('/')
            }
            val trimmed = path.trim('/')
            if (trimmed.isEmpty()) return null
            val shareName = trimmed.substringBefore('/')
            val relative = trimmed.substringAfter('/', missingDelimiterValue = "")
            return shareName to relative
        }
    }
}
