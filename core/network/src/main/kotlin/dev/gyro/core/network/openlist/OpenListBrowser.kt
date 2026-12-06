package dev.gyro.core.network.openlist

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
 * OpenList / Alist v3 目录浏览器。
 *
 * 目录列表缓存复用 [RemoteListingCache]（5 分钟 TTL），失效时同步清理 [OpenListClient] 缓存的 JWT token。
 */
@Singleton
class OpenListBrowser @Inject constructor(
    private val client: OpenListClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val listingCache: RemoteListingCache = RemoteListingCache(),
) : RemoteBrowser {

    override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        withContext(ioDispatcher) {
            val entries = client.list(source, path)
            listingCache.put(source.id, path, entries)
            entries
        }

    override fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? =
        listingCache.get(sourceId, path)

    override suspend fun testConnection(source: RemoteSource) {
        withContext(ioDispatcher) {
            client.testConnection(source)
        }
    }

    override fun invalidateSource(sourceId: String) {
        listingCache.invalidateSource(sourceId)
        client.invalidateSource(sourceId)
    }
}
