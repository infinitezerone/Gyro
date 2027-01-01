package dev.gyro.core.data.repository

import dev.gyro.core.model.RemoteSource
import kotlinx.coroutines.flow.Flow

/**
 * Persistence repository for remote source (SMB/WebDAV) configurations. Plaintext passwords live only in the in-memory model
 * and are encrypted by [RemoteCredentialsCipher][dev.gyro.core.data.remote.RemoteCredentialsCipher] before writing.
 */
interface RemoteSourceRepository {

    fun observeSources(): Flow<List<RemoteSource>>

    suspend fun getSource(id: String): RemoteSource?

        /**
     * Adds or updates a source; an empty [RemoteSource.id] generates a new id.
     * [preserveExistingPassword] true keeps the stored password ciphertext (so the UI never touches or rewrites the original password);
     * false overwrites strictly from [source.password] (including clearing the password).
     */
    suspend fun saveSource(
        source: RemoteSource,
        preserveExistingPassword: Boolean = false,
    ): RemoteSource

    suspend fun deleteSource(id: String)
}
