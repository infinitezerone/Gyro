package dev.gyro.core.network

import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.RemoteFileEntry
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 远程目录列表的内存 LRU 缓存，带 TTL 过期机制。
 *
 * 供 [RemoteBrowser] 实现类（WebDAV、SMB）做「先渲染缓存、后台静默刷新」的 SWR 秒开体验。
 * 避免频繁请求远端 NAS，同时防止脱机/过期数据长期残留。
 */
@Singleton
class RemoteListingCache @Inject constructor(
    private val clock: GyroClock,
) {
    internal constructor(clock: () -> Long) : this(
        object : GyroClock {
            override fun nowEpochMs(): Long = clock()
            override fun uptimeMs(): Long = clock()
        }
    )

    constructor() : this(GyroClock.System)

    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_TTL_MS = 5 * 60 * 1000L // 5 分钟
    }

    private data class CacheEntry(
        val entries: List<RemoteFileEntry>,
        val timestampMs: Long,
    )

    private val lock = Any()
    private val map = object : LinkedHashMap<String, CacheEntry>(DEFAULT_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>): Boolean =
            size > DEFAULT_MAX_ENTRIES
    }

    /**
     * 获取未过期的目录缓存；无缓存或已过期（超过 [ttlMs]）返回 null。
     */
    fun get(
        sourceId: String,
        path: String,
        ttlMs: Long = DEFAULT_TTL_MS,
    ): List<RemoteFileEntry>? = synchronized(lock) {
        val key = cacheKey(sourceId, path)
        val entry = map[key] ?: return null
        if (clock.nowEpochMs() - entry.timestampMs > ttlMs) {
            map.remove(key)
            null
        } else {
            entry.entries
        }
    }

    /** 写入指定目录的缓存。 */
    fun put(sourceId: String, path: String, entries: List<RemoteFileEntry>) {
        synchronized(lock) {
            map[cacheKey(sourceId, path)] = CacheEntry(
                entries = entries,
                timestampMs = clock.nowEpochMs(),
            )
        }
    }

    /** 清除指定来源特定路径的缓存。 */
    fun invalidate(sourceId: String, path: String) {
        synchronized(lock) {
            map.remove(cacheKey(sourceId, path))
        }
    }

    /** 清除指定来源的所有目录缓存。 */
    fun invalidateSource(sourceId: String) {
        val prefix = "$sourceId:"
        synchronized(lock) {
            val iterator = map.keys.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().startsWith(prefix)) {
                    iterator.remove()
                }
            }
        }
    }

    /** 清空全部缓存。 */
    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }

    private fun cacheKey(sourceId: String, path: String): String {
        val normalizedPath = path.trim('/').let { if (it.isEmpty()) "/" else "/$it" }
        return "$sourceId:$normalizedPath"
    }
}
