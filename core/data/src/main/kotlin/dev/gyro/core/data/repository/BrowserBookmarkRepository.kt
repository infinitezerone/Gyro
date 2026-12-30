package dev.gyro.core.data.repository

import dev.gyro.core.model.BrowserBookmark
import kotlinx.coroutines.flow.Flow

/**
 * Persisted bookmarks contract for the built-in browser.
 */
interface BrowserBookmarkRepository {

    fun observeBookmarks(): Flow<List<BrowserBookmark>>

    fun observeIsBookmarked(url: String): Flow<Boolean>

    suspend fun addBookmark(url: String, title: String)

    suspend fun deleteByUrl(url: String)

    /**
     * Toggles the bookmark state for [url], returning `true` if added or `false` if removed
     * (or ignored when [url] is not a valid HTTP/HTTPS URL).
     */
    suspend fun toggleBookmark(url: String, title: String): Boolean
}
