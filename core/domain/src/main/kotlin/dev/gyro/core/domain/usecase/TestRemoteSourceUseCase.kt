package dev.gyro.core.domain.usecase

import dev.gyro.core.data.remote.RemoteConnectionStatusStore
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteOperationException
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import javax.inject.Inject
import kotlinx.coroutines.CancellationException

/**
 * 测试远程来源连通性（用于保存前校验）：按来源类型选择协议浏览器并尝试列根目录。
 * 当 [preserveExistingPassword] 为 true 时由本层按需读取已存凭据，避免明文密码下发到 UI。
 */
class TestRemoteSourceUseCase @Inject constructor(
    private val remoteAccessRepository: RemoteAccessRepository,
    private val repository: RemoteSourceRepository,
    private val statusStore: RemoteConnectionStatusStore,
) {
    suspend operator fun invoke(
        source: RemoteSource,
        preserveExistingPassword: Boolean = false,
    ) {
        val resolvedSource = if (preserveExistingPassword && source.id.isNotBlank()) {
            val saved = repository.getSource(source.id)
            val resolvedPassword = if (!source.isAnonymous && saved != null) saved.password else source.password
            val sourceParams = source.params
            val savedParams = saved?.params
            val resolvedParams = if (
                sourceParams is RemoteSourceParams.WebDav &&
                sourceParams.customHeaders.isEmpty() &&
                savedParams is RemoteSourceParams.WebDav
            ) {
                sourceParams.copy(customHeaders = savedParams.customHeaders)
            } else {
                sourceParams
            }
            source.copy(password = resolvedPassword, params = resolvedParams)
        } else {
            source
        }
        try {
            remoteAccessRepository.testConnection(resolvedSource)
            if (resolvedSource.id.isNotBlank()) {
                statusStore.markConnected(resolvedSource.id)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val error = remoteAccessRepository.mapError(t)
            if (resolvedSource.id.isNotBlank()) {
                statusStore.markFailed(resolvedSource.id, error)
            }
            throw if (t is RemoteOperationException) t else RemoteOperationException(error, cause = t)
        }
    }
}
