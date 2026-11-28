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

    /**
     * 新增或更新来源；[RemoteSource.id] 为空串时生成新 id。
     * [preserveExistingPassword] 为 true 时沿用库中既有密码密文（避免 UI 层接触或重写原密码），
     * 为 false 时严格按 [source.password] 覆盖更新（包括清空密码）。
     */
    suspend fun saveSource(
        source: RemoteSource,
        preserveExistingPassword: Boolean = false,
    ): RemoteSource

    suspend fun deleteSource(id: String)
}
