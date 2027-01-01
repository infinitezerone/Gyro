package dev.gyro.core.network

import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import dev.gyro.core.model.PagingMode
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType

/**
 * Protocol-agnostic remote directory browsing interface: list directory + connectivity test.
 * Playback does not go through here -- playback resolution belongs to [dev.gyro.core.model.RemoteMediaResolver].
 */
interface RemoteBrowser {
    /** Lists entries under [path] on [source] (relative to the source root; empty string is the root). */
    suspend fun list(source: RemoteSource, path: String): List<RemoteFileEntry>

    /** Paging capability of this source. */
    val pagingMode: PagingMode get() = PagingMode.CLIENT_SLICE

        /**
     * Lists page by page.
     *
     * The default implementation slices client-side using [peekCachedListing] / [list]: the first call enumerates the whole
     * directory once and caches it, so later pages within the same TTL cost no extra network. SMB / WebDAV enumeration
     * returns everything anyway, so slicing only saves memory, not traffic -- real traffic savings come from overriding [pagingMode] to [PagingMode.SERVER].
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
     * Read-only cache: returns the latest [list] result for [sourceId] (possibly stale), or null when uncached.
     * For UIs that render cache first and refresh silently for an instant-open feel; makes no network request.
     */
    fun peekCachedListing(sourceId: String, path: String): List<RemoteFileEntry>? = null

    /** Verifies reachability and authentication; throws on failure. */
    suspend fun testConnection(source: RemoteSource)

    /** Clears the in-memory directory cache and underlying connection pool for the given source (called when its config changes or is removed). */
    fun invalidateSource(sourceId: String) {}
}

/** Dispatches to the protocol browser for the source type. */
interface RemoteBrowserDispatcher {
    suspend fun browserFor(type: RemoteSourceType): RemoteBrowser

    /** Tells all protocol browsers to invalidate caches and connections for the given source. */
    fun invalidateSource(sourceId: String) {}
}
