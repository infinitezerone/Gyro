package dev.gyro.core.network

import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType

/** 分页请求。用 offset/limit 表达，page 型服务端由实现自行换算。 */
data class PageRequest(
    val offset: Int = 0,
    val limit: Int = DEFAULT_PAGE_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE_SIZE = 100
    }
}

/** 一页结果。[nextOffset] 为 null 表示没有更多。 */
data class Page<T>(
    val items: List<T>,
    val nextOffset: Int?,
    /** 仅当来源能廉价给出总数时才非空。 */
    val totalCount: Int? = null,
)

/**
 * 来源的分页能力。必须显式声明，否则调用方会以为翻页一定省流量：
 * SMB / WebDAV 的目录枚举本身一次返回全部，切片只省内存。
 */
enum class PagingMode {
    NONE,
    CLIENT_SLICE,
    SERVER,
}

/**
 * 协议无关的远程目录浏览接口：列目录 + 连通性测试。
 * 播放链路不走这里——播放解析由 [dev.gyro.core.model.RemoteMediaResolver] 负责。
 */
interface RemoteBrowser {
    /** 列出 [source] 上 [path]（相对来源根，空串为根）下的条目。 */
    suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry>

    /** 该来源的分页能力。 */
    val pagingMode: PagingMode get() = PagingMode.CLIENT_SLICE

    /**
     * 按页列举。
     *
     * 默认实现基于 [peekCachedListing] / [list] 做客户端切片：首次调用枚举一次完整目录并
     * 写入缓存，同一 TTL 内后续页零额外网络。SMB / WebDAV 的枚举天然返回全部，因此切片
     * 只省内存，不省流量——真正省流量的是把 [pagingMode] 覆写为 [PagingMode.SERVER] 的实现。
     */
    suspend fun listPage(
        source: RemoteSource,
        path: String,
        page: PageRequest,
    ): Page<RemoteFileEntry> {
        val all = peekCachedListing(source.id, path) ?: list(source, path)
        val start = page.offset.coerceIn(0, all.size)
        val end = (start + page.limit).coerceAtMost(all.size)
        return Page(
            items = all.subList(start, end).toList(),
            nextOffset = end.takeIf { it < all.size },
            totalCount = all.size,
        )
    }

    /**
     * 只读缓存：返回 [sourceId] 最近一次 [list] 的结果（可能过期），无缓存时返回 null。
     * 供 UI 做「先渲染缓存、后台静默刷新」的秒开体验；不发起任何网络请求。
     */
    fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? = null

    /** 校验可达性与认证，失败抛异常。 */
    suspend fun testConnection(source: RemoteSource)

    /** 清理指定来源的内存目录缓存与底层连接池（配置修改或删除时调用）。 */
    fun invalidateSource(sourceId: String) {}
}

/** 按来源类型分发到对应协议浏览器。 */
interface RemoteBrowserDispatcher {
    suspend fun browserFor(type: RemoteSourceType): RemoteBrowser

    /** 通知所有协议浏览器失效指定来源的缓存与长连接。 */
    fun invalidateSource(sourceId: String) {}
}
