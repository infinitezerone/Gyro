package dev.gyro.core.data.repository

import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.RemoteRelayServer
import dev.gyro.core.network.smb.SmbDiscovery
import dev.gyro.core.network.toRemoteError
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * Facade over remote protocol browsing, LAN discovery, relay lifecycle, and error mapping so
 * `:core:domain` use cases depend only on `:core:data` (Now in Android layering).
 */
interface RemoteAccessRepository {
    suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry>

    suspend fun listPage(
        source: RemoteSource,
        path: String,
        request: PageRequest,
    ): Page<RemoteFileEntry>

    suspend fun peekCachedListing(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
    ): List<RemoteFileEntry>?

    suspend fun testConnection(source: RemoteSource)

    fun invalidateSource(sourceId: String)

    fun stopRelayIfSource(sourceId: String)

    fun discoverSmbHosts(timeoutMs: Long = DEFAULT_SMB_DISCOVER_TIMEOUT_MS): Flow<List<DiscoveredSmbHost>>

    fun mapError(error: Throwable): RemoteError

    companion object {
        const val DEFAULT_SMB_DISCOVER_TIMEOUT_MS: Long = SmbDiscovery.DEFAULT_DISCOVER_TIMEOUT_MS
    }
}

@Singleton
class DefaultRemoteAccessRepository @Inject constructor(
    private val browserDispatcher: RemoteBrowserDispatcher,
    private val relayServer: RemoteRelayServer,
    private val smbDiscovery: SmbDiscovery,
) : RemoteAccessRepository {

    override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        browserDispatcher.browserFor(source.type).list(source, path)

    override suspend fun listPage(
        source: RemoteSource,
        path: String,
        request: PageRequest,
    ): Page<RemoteFileEntry> =
        browserDispatcher.browserFor(source.type).listPage(source, path, request)

    override suspend fun peekCachedListing(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
    ): List<RemoteFileEntry>? =
        browserDispatcher.browserFor(sourceType).peekCachedListing(sourceId, path)

    override suspend fun testConnection(source: RemoteSource) {
        browserDispatcher.browserFor(source.type).testConnection(source)
    }

    override fun invalidateSource(sourceId: String) {
        browserDispatcher.invalidateSource(sourceId)
    }

    override fun stopRelayIfSource(sourceId: String) {
        relayServer.stopIfSource(sourceId)
    }

    override fun discoverSmbHosts(timeoutMs: Long): Flow<List<DiscoveredSmbHost>> =
        smbDiscovery.discoverHosts(timeoutMs)

    override fun mapError(error: Throwable): RemoteError = error.toRemoteError()
}
