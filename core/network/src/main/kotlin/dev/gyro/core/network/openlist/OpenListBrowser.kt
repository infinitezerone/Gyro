package dev.gyro.core.network.openlist

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.Page
import dev.gyro.core.network.PageRequest
import dev.gyro.core.network.PagingMode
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

    override val pagingMode: PagingMode = PagingMode.SERVER

    override suspend fun listPage(
        source: RemoteSource,
        path: String,
        page: PageRequest,
    ): Page<RemoteFileEntry> = withContext(ioDispatcher) {
        // 服务端按 1-based 页码取，offset 未与 limit 对齐时回落到客户端切片，
        // 避免请求一页错位的数据。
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
