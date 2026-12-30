package dev.gyro.core.data.repository

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.database.dao.BrowserHistoryDao
import dev.gyro.core.database.entity.BrowserHistoryEntity
import dev.gyro.core.model.BrowserHistoryEntry
import dev.gyro.core.model.HttpUrlNormalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DefaultBrowserHistoryRepository @Inject constructor(
    private val dao: BrowserHistoryDao,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : BrowserHistoryRepository {

    override fun observeHistory(): Flow<List<BrowserHistoryEntry>> =
        dao.observeAll()
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)

    override fun observeRecent(limit: Int): Flow<List<BrowserHistoryEntry>> =
        dao.observeRecent(limit.coerceAtLeast(0))
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)

    override fun searchHistory(query: String): Flow<List<BrowserHistoryEntry>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return observeHistory()
        return dao.search(escapeLike(trimmed))
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)
    }

    override suspend fun recordVisit(url: String, title: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalized = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl) ?: return
        val effectiveTitle = title.trim().ifBlank { normalized.host }
        val entry = BrowserHistoryEntity(
            url = normalized.url,
            title = effectiveTitle,
            host = normalized.host,
            visitedAtMs = clock.nowEpochMs(),
        )
        withContext(ioDispatcher) {
            dao.upsert(entry)
        }
    }

    override suspend fun deleteByUrl(url: String) {
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty()) return
        val normalizedUrl = HttpUrlNormalizer.normalizeHttpUrlOrNull(trimmedUrl)?.url
        withContext(ioDispatcher) {
            if (normalizedUrl != null) {
                dao.deleteByUrl(normalizedUrl)
            }
            if (normalizedUrl != trimmedUrl) {
                dao.deleteByUrl(trimmedUrl)
            }
        }
    }

    override suspend fun clearAll() {
        withContext(ioDispatcher) {
            dao.clearAll()
        }
    }
}

private fun escapeLike(raw: String): String = raw
    .replace("\\", "\\\\")
    .replace("%", "\\%")
    .replace("_", "\\_")
