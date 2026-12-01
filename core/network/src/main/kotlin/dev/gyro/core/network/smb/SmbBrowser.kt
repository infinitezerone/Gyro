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
 * SMB2/3 浏览器（smbj）。
 *
 * - 支持显式指定共享名或留空自动枚举：`source.share` 为空时，根目录通过 `IPC$`/`srvsvc`
 *   列出可见磁盘共享文件夹，进入后按首段路由到对应共享；
 * - 按 `(source, shareName)` 维护持久连接池，只在获取/重建 [DiskShare] 时加锁，实际文件读流与
 *   目录列举在锁外并发执行，Seek 与配套字幕拉取互不阻塞；
 * - 搭载 [RemoteListingCache] 内存目录缓存（5 分钟 TTL），支持 SWR 快速秒开。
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

    /** 使指定来源的目录缓存与 SMB 长连接失效（例如来源配置被修改或删除）。 */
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

    /** 使全部缓存的 SMB 连接及目录缓存失效。 */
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

    /** 远程文件大小（供中继计算 Content-Range）。 */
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
     * 从 [start] 起向 [output] 写入 [length] 字节（中继的单个 HTTP 请求体）。
     * 返回实际写入字节数；仅 SMB 传输层失败会失效连接，下游 [output] 写入失败（如客户端 seek 断开）
     * 抛出 [ClientWriteAbortedException] 且不销毁 SMB 连接。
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

    /** 在连接锁外执行 [block]，避免长流占锁阻塞并发 Seek、列目录或配套字幕拉取。 */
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
        // 端口 0（未配置）时回退 smbj 默认 445；否则尊重来源里填的端口（NAS 端口映射场景）。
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
                // 部分 NAS 的「匿名」实际是 guest 账号：NULL session 被拒时降级 guest 重试，
                // 仍失败则抛出原始异常（错误语义不变）。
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

        /** SMB2 协议路径要求反斜杠分隔且无首尾斜杠。 */
        internal fun toSmbPath(path: String): String = path.trim('/').replace('/', '\\')

        /**
         * 解析 `(shareName, 共享内相对路径)`：
         * - 显式配置了 `source.share` 时，直接返回 `(share, path.trim('/'))`；
         * - `source.share` 为空时，根目录返回 `null`（触发枚举共享名），非空路径以第一段为共享名。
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
