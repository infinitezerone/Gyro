package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.RemoteSourceRepository
import javax.inject.Inject

/** 删除远程来源配置。 */
class DeleteRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
) {
    suspend operator fun invoke(sourceId: String) = repository.deleteSource(sourceId)
}
