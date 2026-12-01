package dev.gyro.core.domain.usecase

import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.network.smb.SmbDiscovery
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/**
 * mDNS (NsdManager) 搜索局域网中的 SMB 主机，以 Flow 实时发射去重排序后的主机列表供编辑页展示。
 * 保留此 UseCase 以隔离 `:feature:remote` 与 `:core:network` 的直接依赖。
 */
class DiscoverSmbHostsUseCase @Inject constructor(
    private val discovery: SmbDiscovery,
) {
    operator fun invoke(timeoutMs: Long = SmbDiscovery.DEFAULT_DISCOVER_TIMEOUT_MS): Flow<List<DiscoveredSmbHost>> =
        discovery.discoverHosts(timeoutMs)
}
