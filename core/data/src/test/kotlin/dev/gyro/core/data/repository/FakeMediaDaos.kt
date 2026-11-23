package dev.gyro.core.data.repository

import dev.gyro.core.database.dao.MediaItemDao
import dev.gyro.core.database.dao.MediaSyncStateDao
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSyncStateEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * In-memory stand-ins for the Room DAOs. The repository is the only writer, so the fakes only need
 * the same semantics: upsert by uri, soft delete, and a visible-rows flow that re-publishes on every
 * write.
 */
internal class FakeMediaItemDao : MediaItemDao {

    private val rows = LinkedHashMap<String, MediaItemEntity>()

    private val visible = MutableStateFlow<List<MediaItemEntity>>(emptyList())

    val allRows: List<MediaItemEntity> get() = rows.values.toList()

    /** Rows actually written, so a sync that changes nothing can be asserted to stay read-only. */
    var upsertedRows: Int = 0
        private set

    var markInvisibleCalls: Int = 0
        private set

    override fun observeVisible(): StateFlow<List<MediaItemEntity>> = visible

    override suspend fun getBySource(source: String): List<MediaItemEntity> =
        rows.values.filter { it.source == source }

    override suspend fun upsertAll(items: List<MediaItemEntity>) {
        items.forEach { rows[it.uri] = it }
        upsertedRows += items.size
        publish()
    }

    override suspend fun markInvisible(uris: List<String>, now: Long) {
        markInvisibleCalls += 1
        uris.forEach { uri ->
            rows[uri]?.let { rows[uri] = it.copy(isVisible = false, metadataUpdatedAt = now) }
        }
        publish()
    }

    override suspend fun delete(uris: List<String>) {
        uris.forEach(rows::remove)
        publish()
    }

    override suspend fun countVisible(): Int = rows.values.count { it.isVisible }

    /** Seeds rows without counting as a sync write, then clears the counters for the assertion. */
    fun seed(seedRows: List<MediaItemEntity>) {
        seedRows.forEach { rows[it.uri] = it }
        publish()
        resetCounters()
    }

    fun resetCounters() {
        upsertedRows = 0
        markInvisibleCalls = 0
    }

    private fun publish() {
        visible.value = rows.values
            .filter { it.isVisible }
            .sortedByDescending { it.dateModified }
    }
}

internal class FakeMediaSyncStateDao : MediaSyncStateDao {

    private val states = LinkedHashMap<String, MediaSyncStateEntity>()

    private val lastSynced = MutableStateFlow<Long?>(null)

    override suspend fun get(source: String): MediaSyncStateEntity? = states[source]

    override fun observeLastSyncedAt(): StateFlow<Long?> = lastSynced

    /** Seeds a watermark without going through the suspend API. */
    fun seed(source: String, lastSyncedAt: Long, generation: Long = 0L) {
        states[source] = MediaSyncStateEntity(source, lastSyncedAt, generation)
        lastSynced.value = states.values.maxOfOrNull { it.lastSyncedAt }
    }

    override suspend fun upsert(state: MediaSyncStateEntity) {
        states[state.source] = state
        lastSynced.value = states.values.maxOfOrNull { it.lastSyncedAt }
    }
}
