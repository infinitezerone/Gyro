package dev.gyro.core.data.repository

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.network.RemoteCredentialsCipher
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class DefaultRemoteSourceRepository @Inject constructor(
    private val dao: RemoteSourceDao,
    private val cipher: RemoteCredentialsCipher,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : RemoteSourceRepository {

    override fun observeSources(): Flow<List<RemoteSource>> = dao.observeAll().map { entities ->
        entities.mapNotNull { it.toModel() }
    }

    override suspend fun getSource(id: String): RemoteSource? = withContext(ioDispatcher) {
        dao.getById(id)?.toModel()
    }

    override suspend fun saveSource(
        source: RemoteSource,
        preserveExistingPassword: Boolean,
    ): RemoteSource = withContext(ioDispatcher) {
        val existing = if (source.id.isNotBlank()) dao.getById(source.id) else null
        val normalized: RemoteSource = if (source.id.isBlank()) {
            source.copy(
                id = UUID.randomUUID().toString(),
                createdAtEpochMs = if (source.createdAtEpochMs == 0L) System.currentTimeMillis() else source.createdAtEpochMs,
            )
        } else {
            source.copy(
                createdAtEpochMs = if (source.createdAtEpochMs == 0L && existing != null) {
                    existing.createdAtEpochMs
                } else {
                    source.createdAtEpochMs
                },
            )
        }
        val entity = normalized.toEntity().let { candidate ->
            if (preserveExistingPassword &&
                !normalized.isAnonymous &&
                existing != null &&
                existing.passwordCipher.isNotEmpty()
            ) {
                candidate.copy(passwordCipher = existing.passwordCipher)
            } else {
                candidate
            }
        }
        dao.upsert(entity)
        normalized.copy(hasPassword = entity.passwordCipher.isNotEmpty())
    }

    override suspend fun deleteSource(id: String) = withContext(ioDispatcher) {
        dao.deleteById(id)
    }

    private fun RemoteSourceEntity.toModel(): RemoteSource? {
        val parsedType = runCatching { RemoteSourceType.valueOf(type) }.getOrNull() ?: return null
        val storedHasPassword = !isAnonymous && passwordCipher.isNotEmpty()
        return RemoteSource(
            id = id,
            type = parsedType,
            name = name,
            host = host,
            port = port,
            share = share,
            basePath = basePath,
            customHeaders = cipher.decryptPrefixed(customHeaders),
            username = username,
            password = if (storedHasPassword) cipher.decrypt(passwordCipher) else "",
            domain = domain,
            isAnonymous = isAnonymous,
            useTls = useTls,
            allowSelfSignedTls = allowSelfSignedTls,
            createdAtEpochMs = createdAtEpochMs,
            hasPassword = storedHasPassword,
        )
    }

    private fun RemoteSource.toEntity(): RemoteSourceEntity = RemoteSourceEntity(
        id = id,
        type = type.name,
        name = name,
        host = host,
        port = port,
        share = share,
        basePath = basePath,
        customHeaders = cipher.encryptPrefixed(customHeaders),
        username = username,
        passwordCipher = if (isAnonymous || password.isEmpty()) "" else cipher.encrypt(password),
        domain = domain,
        isAnonymous = isAnonymous,
        useTls = useTls,
        allowSelfSignedTls = allowSelfSignedTls,
        createdAtEpochMs = createdAtEpochMs,
    )
}
