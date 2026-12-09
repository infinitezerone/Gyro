package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.toRemoteError
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/**
 * 浏览远程目录：解析来源配置 → 按协议列出条目 → 目录优先、同类型按名称排序。
 */
class BrowseRemoteDirectoryUseCase @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val browserDispatcher: RemoteBrowserDispatcher,
    private val statusStore: RemoteConnectionStatusStore,
) {
    suspend operator fun invoke(sourceId: String, path: String): List<RemoteFileEntry> {
        val source = sourceRepository.getSource(sourceId)
            ?: throw RemoteOperationException(
                error = RemoteError.NotFound,
                message = "Remote source missing: $sourceId",
            )
        return try {
            val entries = browserDispatcher.browserFor(source.type).list(source, path)
            statusStore.markConnected(sourceId)
            entries.sortedWith(
                compareByDescending<RemoteFileEntry> { it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = t.toRemoteError()
            statusStore.markFailed(sourceId, error)
            throw if (t is RemoteOperationException) t else RemoteOperationException(error, cause = t)
        }
    }

    /**
     * 按页浏览当前目录。返回未排序的原始页：跨页顺序由调用方累积后统一排序决定，
     * 每页各自排序会打乱已加载内容的次序。
     */
    suspend fun page(
        sourceId: String,
        path: String,
        offset: Int,
        limit: Int,
    ): Page<RemoteFileEntry> {
        val source = sourceRepository.getSource(sourceId)
            ?: throw RemoteOperationException(
                error = RemoteError.NotFound,
                message = "Remote source missing: $sourceId",
            )
        return try {
            val page = browserDispatcher.browserFor(source.type)
                .listPage(source, path, PageRequest(offset = offset, limit = limit))
            statusStore.markConnected(sourceId)
            page
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = t.toRemoteError()
            statusStore.markFailed(sourceId, error)
            throw if (t is RemoteOperationException) t else RemoteOperationException(error, cause = t)
        }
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
