package dev.gyro.core.network

import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.RemoteFileEntry
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory LRU cache for remote directory listings with TTL expiry.
 *
 * Used by [RemoteBrowser] implementations (WebDAV, SMB) for an SWR instant-open experience: render cache first, refresh silently in the background.
 * Avoids hammering the NAS while preventing stale/offline data from lingering.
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
        const val DEFAULT_TTL_MS = 5 * 60 * 1000L // 5 minutes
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

    /** Returns an unexpired directory cache entry; null when absent or expired (past [ttlMs]). */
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

    /** Writes the cache for the given directory. */
    fun put(sourceId: String, path: String, entries: List<RemoteFileEntry>) {
        synchronized(lock) {
            map[cacheKey(sourceId, path)] = CacheEntry(
                entries = entries,
                timestampMs = clock.nowEpochMs(),
            )
        }
    }

    /** Clears the cache for one path of the given source. */
    fun invalidate(sourceId: String, path: String) {
        synchronized(lock) {
            map.remove(cacheKey(sourceId, path))
        }
    }

    /** Clears all directory caches for the given source. */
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

    /** Clears the entire cache. */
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
