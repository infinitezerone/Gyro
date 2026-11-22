package dev.gyro.core.domain.usecase

import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.model.RemoteSource
import javax.inject.Inject

/** 新增或更新远程来源；id 为空时生成并返回带 id 的完整配置。 */
class SaveRemoteSourceUseCase @Inject constructor(
    private val repository: RemoteSourceRepository,
) {
    suspend operator fun invoke(source: RemoteSource): RemoteSource = repository.saveSource(source)
}
