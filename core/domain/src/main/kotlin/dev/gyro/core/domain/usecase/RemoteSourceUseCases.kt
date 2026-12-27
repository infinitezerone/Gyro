package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.model.DiscoveredSmbHost
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/**
 * mDNS (NsdManager) 搜索局域网中的 SMB 主机，以 Flow 实时发射去重排序后的主机列表供编辑页展示。
 * 保留此 UseCase 以隔离 `:feature:remote` 与 `:core:network` 的直接依赖。
 */
class DiscoverSmbHostsUseCase @Inject constructor(
    private val remoteAccessRepository: RemoteAccessRepository,
) {
    operator fun invoke(
        timeoutMs: Long = RemoteAccessRepository.DEFAULT_SMB_DISCOVER_TIMEOUT_MS,
    ): Flow<List<DiscoveredSmbHost>> =
        remoteAccessRepository.discoverSmbHosts(timeoutMs)
}
