package dev.gyro.core.domain.usecase

import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.model.RemoteSource
import javax.inject.Inject

/**
 * 测试远程来源连通性（用于保存前校验）：按来源类型选择协议浏览器并尝试列根目录。
 * 失败时抛出协议层异常，由 UI 呈现错误信息。
 */
class TestRemoteSourceUseCase @Inject constructor(
    private val browserDispatcher: RemoteBrowserDispatcher,
) {
    suspend operator fun invoke(source: RemoteSource) {
        browserDispatcher.browserFor(source.type).testConnection(source)
    }
}
