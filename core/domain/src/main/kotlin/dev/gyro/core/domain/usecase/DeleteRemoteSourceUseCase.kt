package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.remote.RemoteSubtitleFetcher
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import javax.inject.Inject

/** 删除远程来源配置，并同步清理该来源的目录缓存、长连接池、活跃中继与离线字幕缓存。 */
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
