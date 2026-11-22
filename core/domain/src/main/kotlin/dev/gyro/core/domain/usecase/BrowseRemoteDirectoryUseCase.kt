package dev.gyro.core.domain.usecase

import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteFileEntry
import javax.inject.Inject

/**
 * 浏览远程目录：解析来源配置 → 按协议列出条目 → 目录优先、同类型按名称排序。
 */
class BrowseRemoteDirectoryUseCase @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val browserDispatcher: RemoteBrowserDispatcher,
) {
    suspend operator fun invoke(sourceId: String, path: String): List<RemoteFileEntry> {
        val source = sourceRepository.getSource(sourceId)
            ?: throw IllegalStateException("Remote source missing: $sourceId")
        val entries = browserDispatcher.browserFor(source.type).list(source, path)
        return entries.sortedWith(
            compareByDescending<RemoteFileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }

    /**
     * 只读缓存：返回上次浏览的结果（可能过期），无缓存返回 null。不发起网络请求，
     * 供 UI 做「先渲染缓存、后台静默刷新」的秒开体验。排序规则与 [invoke] 一致。
     */
    suspend fun peek(sourceId: String, path: String): List<RemoteFileEntry>? {
        val source = sourceRepository.getSource(sourceId) ?: return null
        val cached = browserDispatcher.browserFor(source.type)
            .peekCachedListing(sourceId, path) ?: return null
        return cached.sortedWith(
            compareByDescending<RemoteFileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }
}
