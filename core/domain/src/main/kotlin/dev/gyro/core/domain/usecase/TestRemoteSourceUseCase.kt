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
 * Tests remote source connectivity (pre-save validation): picks the protocol browser for the source type and lists the root directory.
 * When [preserveExistingPassword] is true this layer reads stored credentials on demand, so plaintext passwords never reach the UI.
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
