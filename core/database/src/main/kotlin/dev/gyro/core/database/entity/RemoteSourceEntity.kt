package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Remote source configuration (protocol kind in [type], protocol-specific parameters in [paramsJson]).
 *
 * [passwordCipher] is Keystore AES/GCM Base64 ciphertext (iv||ciphertext) encrypted and decrypted by the repository layer
 * in `:core:data`; anonymous sources store an empty string. Plaintext passwords never touch persistent storage.
 *
 * [paramsJson] holds JSON of [dev.gyro.core.model.RemoteSourceParams] (non-sensitive fields).
 * [customHeaders] may contain tokens, so it is stored encrypted separately instead of inside the JSON.
 * New protocol fields only need a params subclass and migration policy; this table schema stays unchanged.
 */
@Entity(tableName = "remote_sources")
data class RemoteSourceEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val host: String,
    val port: Int,
    val paramsJson: String,
    val username: String,
    val passwordCipher: String,
    val isAnonymous: Boolean,
    /** WebDAV custom request headers (`encryptPrefixed` Base64 ciphertext). */
    val customHeaders: String = "",
    val createdAtEpochMs: Long,
)
