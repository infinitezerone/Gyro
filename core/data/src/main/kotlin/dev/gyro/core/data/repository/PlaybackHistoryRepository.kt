package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import kotlinx.coroutines.flow.Flow

/**
 * Interface contract for tracking playback progress and resume points.
 *
 * Data is backed by Room as the Single Source of Truth (SSOT).
 */
interface PlaybackHistoryRepository {
    /**
     * Cold view of persisted history keyed by both the last playback URI and its media identity
     * alias. Collecting is the caller's decision, not ours.
     */
    val progressMap: Flow<Map<String, PlaybackProgress>>

    /** Cold view of the persisted history ordered by updatedAt descending. */
    val recentHistory: Flow<List<PlaybackProgress>>

    /**
     * Cold view of persisted network-stream history ordered by updatedAt descending, bounded to
     * [limit] rows so callers such as the Network tab avoid decrypting unrelated local history.
     */
    fun observeRecentNetworkHistory(limit: Int): Flow<List<PlaybackProgress>> =
        recentHistory.let { flow ->
            kotlinx.coroutines.flow.flow {
                flow.collect { entries ->
                    emit(
                        entries
                            .filter { PlaybackProgress.isNetworkStreamUri(it.uriString) }
                            .take(limit),
                    )
                }
            }
        }

    /**
     * Persists a resume point asynchronously on the application scope so teardown callers do not
     * need an active UI coroutine scope. [perFileState] carries the file's A/V sync, speed and
     * A-B loop adjustments alongside the position; pass null when there is nothing to remember.
     */
    fun saveProgress(
        uri: Uri,
        positionMs: Long,
        durationMs: Long,
        title: String = "",
        perFileState: PerFilePlaybackState? = null,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
        isHdr: Boolean = false,
        httpHeaders: Map<String, String>? = null,
    )

    suspend fun getProgress(uri: Uri): PlaybackProgress?

    suspend fun deleteProgress(uri: Uri)

    suspend fun clearAll() {}

    suspend fun clearAllExternalSubtitles() {}
}
