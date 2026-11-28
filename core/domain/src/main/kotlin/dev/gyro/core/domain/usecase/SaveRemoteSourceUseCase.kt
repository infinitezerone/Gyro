package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.RemoteRelayServer
import javax.inject.Inject

/** 新增或更新远程来源；id 为空时生成并返回带 id 的完整配置，同时清理旧缓存、连接池与活跃中继。 */
class SaveRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
    private val statusStore: RemoteConnectionStatusStore,
    private val browserDispatcher: RemoteBrowserDispatcher,
    private val relayServer: RemoteRelayServer,
) {
    suspend operator fun invoke(
        source: RemoteSource,
        preserveExistingPassword: Boolean = false,
    ): RemoteSource {
        val saved = repository.saveSource(source, preserveExistingPassword)
        statusStore.clear(saved.id)
        browserDispatcher.invalidateSource(saved.id)
        relayServer.stopIfSource(saved.id)
        return saved
    }
}
