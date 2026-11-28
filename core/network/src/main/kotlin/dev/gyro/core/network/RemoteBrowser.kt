package dev.gyro.core.network

import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType

/**
 * 协议无关的远程目录浏览接口：列目录 + 连通性测试。
 * 播放链路不走这里——播放解析由 [dev.gyro.core.model.RemoteMediaResolver] 负责。
 */
interface RemoteBrowser {
    /** 列出 [source] 上 [path]（相对来源根，空串为根）下的条目。 */
    suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry>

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
