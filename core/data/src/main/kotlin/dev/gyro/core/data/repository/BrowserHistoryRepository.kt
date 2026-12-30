package dev.gyro.core.data.repository

import dev.gyro.core.model.BrowserHistoryEntry
import kotlinx.coroutines.flow.Flow

/**
 * Persisted browsing history contract for the built-in browser.
 *
 * Webpage visits stay strictly separate from video playback history.
 */
interface BrowserHistoryRepository {

    fun observeHistory(): Flow<List<BrowserHistoryEntry>>

    fun observeRecent(limit: Int): Flow<List<BrowserHistoryEntry>> =
        observeHistory().let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { entries -> emit(entries.take(limit)) }
            }
        }

    fun searchHistory(query: String): Flow<List<BrowserHistoryEntry>>

    suspend fun recordVisit(url: String, title: String)

    suspend fun deleteByUrl(url: String)

    suspend fun clearAll()
}
