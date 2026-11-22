package dev.gyro.core.network.webdav

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.network.RemoteBrowser
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * WebDAV 浏览器：PROPFIND 列目录。条目路径按「当前目录 + 条目名」拼装，
 * 只信任文件名（而非服务器 href 的完整路径）以规避服务器路径前缀差异。
 *
 * 目录列表缓存：最近浏览过的目录保留在内存 LRU 里，供 UI 做
 * 「先渲染缓存、后台静默刷新」的秒开体验；上限 [CACHE_MAX_ENTRIES] 个目录。
 */
@Singleton
class WebDavBrowser @Inject constructor(
    private val davClient: WebDavClient,
    private val clientFactory: WebDavClientFactory,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : RemoteBrowser {

    private val listingCache =
        object : LinkedHashMap<String, List<RemoteFileEntry>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RemoteFileEntry>>): Boolean =
                size > CACHE_MAX_ENTRIES
        }

    override suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry> =
        withContext(ioDispatcher) {
            listLocked(source, path).also { entries ->
                synchronized(listingCache) {
                    listingCache[cacheKey(source.id, path)] = entries
                }
            }
        }

    override fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? =
        synchronized(listingCache) { listingCache[cacheKey(sourceId, path)] }

    private suspend fun listLocked(source: RemoteSource, path: String): List<RemoteFileEntry> {
        val httpUrl = WebDavClient.buildUrl(
            host = source.host,
            port = source.port,
            useTls = source.useTls,
            basePath = source.basePath,
            subPath = path,
        )
        val httpClient = clientFactory.create(source)
        val selfName = selfSegment(source, path)
        return davClient.list(httpClient, httpUrl)
            .filterNot { entry -> entry.name == selfName }
            .map { entry ->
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

    private fun cacheKey(sourceId: String, path: String): String = "$sourceId|$path"

    /** 当前目录自身的 href 尾段名，用于过滤 PROPFIND 返回中的自引用条目。 */
    private fun selfSegment(source: RemoteSource, path: String): String {
        if (path.isNotBlank()) return path.trim('/').substringAfterLast('/')
        return source.basePath.trim('/').substringAfterLast('/').ifBlank { source.host }
    }

    private fun joinPath(parent: String, name: String): String =
        "${parent.trimEnd('/')}/$name".let { if (parent.isBlank()) "/$name" else it }

    private companion object {
        const val CACHE_MAX_ENTRIES = 64
    }
}
