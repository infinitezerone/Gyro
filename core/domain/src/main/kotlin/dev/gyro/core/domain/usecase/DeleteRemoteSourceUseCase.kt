package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.RemoteSubtitleFetcher
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import javax.inject.Inject

/** Deletes a remote source config and cleans up its directory cache, connection pool, active relays and offline subtitle cache. */
class DeleteRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
    private val statusStore: RemoteConnectionStatusStore,
    private val remoteAccessRepository: RemoteAccessRepository,
    private val subtitleFetcher: RemoteSubtitleFetcher,
) {
    suspend operator fun invoke(sourceId: String) {
        repository.deleteSource(sourceId)
        statusStore.clear(sourceId)
        remoteAccessRepository.invalidateSource(sourceId)
        remoteAccessRepository.stopRelayIfSource(sourceId)
        subtitleFetcher.clearSourceCache(sourceId)
    }
}
