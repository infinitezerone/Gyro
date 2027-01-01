package dev.gyro.core.network.webdav

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.RemoteBrowser
import dev.gyro.core.network.RemoteListingCache
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * WebDAV browser: PROPFIND directory listing. Entry paths are built as 'current directory + entry name',
 * trusting only the file name (not the server href's full path) to avoid server path-prefix differences.
 *
 * Directory listing cache: [RemoteListingCache] keeps recently browsed directories in memory (5 minute TTL),
 * for an SWR instant-open experience in the UI.
 */
@Singleton
class WebDavBrowser @Inject constructor(
    private val davClient: WebDavClient,
    private val clientFactory: WebDavClientFactory,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val listingCache: RemoteListingCache = RemoteListingCache(),
) : RemoteBrowser {

    override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        withContext(ioDispatcher) {
            val entries = listLocked(source, path)
            listingCache.put(source.id, path, entries)
            entries
        }

    override fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? =
        listingCache.get(sourceId, path)

    override fun invalidateSource(sourceId: String) {
        listingCache.invalidateSource(sourceId)
    }

    private fun listLocked(source: RemoteSource, path: String): List<RemoteFileEntry> {
        val httpUrl = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = path,
        )
        val httpClient = clientFactory.create(source)
        return davClient.list(httpClient, httpUrl).map { entry ->
            RemoteFileEntry(
                name = entry.name,
                path = joinPath(path, entry.name),
                isDirectory = entry.isDirectory,
                sizeBytes = entry.sizeBytes,
                lastModifiedMs = entry.lastModifiedMs,
            )
        }
    }

    override suspend fun testConnection(source: RemoteSource) {
        withContext(ioDispatcher) {
            val httpUrl = WebDavClient.buildUrl(
                host = source.host,
                port = source.port,
                useTls = source.useTls,
                basePath = source.basePath,
                subPath = "",
            )
            val httpClient = clientFactory.create(source)
            davClient.probe(httpClient, httpUrl)
        }
    }

    private fun joinPath(parent: String, name: String): String =
        if (parent.isBlank()) "/$name" else "${parent.trimEnd('/')}/$name"
}
