package dev.gyro.core.data.repository

import dev.gyro.core.model.RemoteSource
import kotlinx.coroutines.flow.Flow

/**
 * 远程来源（SMB/WebDAV）配置的持久化仓库。明文密码只在内存模型中存在，
 * 落库前由 [RemoteCredentialsCipher][dev.gyro.core.data.remote.RemoteCredentialsCipher] 加密。
 */
interface RemoteSourceRepository {

    fun observeSources(): Flow<List<RemoteSource>>

    suspend fun getSource(id: String): RemoteSource?

    /** 新增或更新来源；[RemoteSource.id] 为空串时生成新 id。 */
    suspend fun saveSource(source: RemoteSource): RemoteSource

    suspend fun deleteSource(id: String)
}
