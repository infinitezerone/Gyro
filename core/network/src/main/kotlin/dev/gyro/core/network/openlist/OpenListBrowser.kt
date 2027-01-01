package dev.gyro.core.network.openlist

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import dev.gyro.core.model.PagingMode
import dev.gyro.core.network.RemoteBrowser
import dev.gyro.core.network.RemoteListingCache
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * OpenList / Alist v3 directory browser.
 *
 * Directory listing cache reuses [RemoteListingCache] (5 minute TTL); invalidation also clears the JWT token cached by [OpenListClient].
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

    override val pagingMode: PagingMode = PagingMode.SERVER

    override suspend fun listPage(
        source: RemoteSource,
        path: String,
        page: PageRequest,
    ): Page<RemoteFileEntry> = withContext(ioDispatcher) {
        // The server pages by 1-based page number; when offset is not aligned to limit, fall back to client slicing,
        // avoiding a misaligned page request.
        if (page.offset % page.limit != 0) {
            return@withContext super.listPage(source, path, page)
        }
        val result = client.listPage(source, path, page.offset, page.limit)
        val consumed = page.offset + result.entries.size
        val hasMore = result.total?.let { consumed < it } ?: (result.entries.size >= page.limit)
        Page(
            items = result.entries,
            nextOffset = consumed.takeIf { hasMore },
            totalCount = result.total,
        )
    }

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
