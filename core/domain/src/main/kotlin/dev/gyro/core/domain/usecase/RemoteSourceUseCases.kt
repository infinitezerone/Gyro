package dev.gyro.core.domain.usecase

import dev.gyro.core.network.smb.SmbDiscovery
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSource
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/** 观察全部远程来源（按创建时间升序）。 */
class ObserveRemoteSourcesUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
) {
    operator fun invoke(): Flow<List<RemoteSource>> = repository.observeSources()
}

/** 按 id 取单个远程来源；不存在时返回 null。 */
class GetRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
) {
    suspend operator fun invoke(id: String): RemoteSource? = repository.getSource(id)
}

/** mDNS (NsdManager) 搜索局域网中的 SMB 主机，以 Flow 实时发射去重排序后的主机列表供编辑页展示。 */
class DiscoverSmbHostsUseCase @Inject constructor(
    private val discovery: SmbDiscovery,
) {
    operator fun invoke(timeoutMs: Long = SmbDiscovery.DEFAULT_DISCOVER_TIMEOUT_MS): Flow<List<DiscoveredSmbHost>> =
        discovery.discoverHosts(timeoutMs)
}
