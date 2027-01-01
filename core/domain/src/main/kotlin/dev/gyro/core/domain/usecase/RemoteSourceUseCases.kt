package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.model.DiscoveredSmbHost
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/**
 * mDNS (NsdManager) discovery of SMB hosts on the local network, emitting a deduplicated sorted host list as a Flow for the editor.
 * Kept as a UseCase to isolate `:feature:remote` from a direct dependency on `:core:network`.
 */
class DiscoverSmbHostsUseCase @Inject constructor(
    private val remoteAccessRepository: RemoteAccessRepository,
) {
    operator fun invoke(
        timeoutMs: Long = RemoteAccessRepository.DEFAULT_SMB_DISCOVER_TIMEOUT_MS,
    ): Flow<List<DiscoveredSmbHost>> =
        remoteAccessRepository.discoverSmbHosts(timeoutMs)
}
