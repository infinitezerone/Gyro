package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.connectionKey
import javax.inject.Inject

/** Adds or updates a remote source; an empty id is generated, the full config with id is returned, and old caches, connection pools and active relays are cleaned up. */
class SaveRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
    private val statusStore: RemoteConnectionStatusStore,
    private val remoteAccessRepository: RemoteAccessRepository,
) {
    suspend operator fun invoke(
        source: RemoteSource,
        preserveExistingPassword: Boolean = false,
    ): RemoteSource {
        val previous = source.id.takeIf { it.isNotBlank() }?.let { repository.getSource(it) }
        val saved = repository.saveSource(source, preserveExistingPassword)
        statusStore.clear(saved.id)
        remoteAccessRepository.invalidateSource(saved.id)
        // Only interrupt ongoing playback when connection parameters really change; renaming or reordering is presentation-only and should not force a rebuffer.
        if (previous?.connectionKey != saved.connectionKey) {
            remoteAccessRepository.stopRelayIfSource(saved.id)
        }
        return saved
    }
}
