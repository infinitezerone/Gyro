package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.connectionKey
import javax.inject.Inject

/** 新增或更新远程来源；id 为空时生成并返回带 id 的完整配置，同时清理旧缓存、连接池与活跃中继。 */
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
        // 只有连接参数真的变了才中断正在进行的播放；改名、排序等纯展示改动不该让用户重新缓冲。
        if (previous?.connectionKey != saved.connectionKey) {
            remoteAccessRepository.stopRelayIfSource(saved.id)
        }
        return saved
    }
}
