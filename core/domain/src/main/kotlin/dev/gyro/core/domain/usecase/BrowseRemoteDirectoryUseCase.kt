package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.Page
import dev.gyro.core.model.PageRequest
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/** Browses a remote directory: resolve source config -> list entries by protocol -> folders first, then same-type entries sorted by name. */
class BrowseRemoteDirectoryUseCase @Inject constructor(
    private val sourceRepository: RemoteSourceRepository,
    private val remoteAccessRepository: RemoteAccessRepository,
    private val statusStore: RemoteConnectionStatusStore,
) {
    suspend operator fun invoke(sourceId: String, path: String): List<RemoteFileEntry> {
        val source = sourceRepository.getSource(sourceId)
            ?: throw RemoteOperationException(
                error = RemoteError.NotFound,
                message = "Remote source missing: $sourceId",
            )
        return try {
            val entries = remoteAccessRepository.list(source, path)
            statusStore.markConnected(sourceId)
            entries.sortedWith(
                compareByDescending<RemoteFileEntry> { it.isDirectory }
                    .thenBy { it.name.lowercase() }
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = remoteAccessRepository.mapError(t)
            statusStore.markFailed(sourceId, error)
            throw if (t is RemoteOperationException) t else RemoteOperationException(error, cause = t)
        }
    }

        /**
     * Browses the current directory page by page. Returns the raw unsorted page: cross-page order is decided after the caller accumulates and sorts,
     * since sorting each page separately would scramble already loaded items.
     */
    suspend fun page(
        sourceId: String,
        path: String,
        offset: Int,
        limit: Int,
    ): Page<RemoteFileEntry> {
        val source = sourceRepository.getSource(sourceId)
            ?: throw RemoteOperationException(
                error = RemoteError.NotFound,
                message = "Remote source missing: $sourceId",
            )
        return try {
            val page = remoteAccessRepository.listPage(source, path, PageRequest(offset = offset, limit = limit))
            statusStore.markConnected(sourceId)
            page
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = remoteAccessRepository.mapError(t)
            statusStore.markFailed(sourceId, error)
            throw if (t is RemoteOperationException) t else RemoteOperationException(error, cause = t)
        }
    }

        /**
     * Read-only cache: returns the last browsing result (possibly stale) or null when uncached. Makes no network request,
     * for UIs that render cache first and refresh silently for an instant-open feel. Sorting matches [invoke].
     */
    suspend fun peek(sourceId: String, path: String): List<RemoteFileEntry>? {
        val source = sourceRepository.getSource(sourceId) ?: return null
        val cached = remoteAccessRepository.peekCachedListing(sourceId, source.type, path) ?: return null
        return cached.sortedWith(
            compareByDescending<RemoteFileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() }
        )
    }
}
