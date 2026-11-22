package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * 远程来源配置（SMB / WebDAV）。
 *
 * [passwordCipher] 为 Keystore AES/GCM 加密后的 Base64（iv||ciphertext），由 `:core:data`
 * 的仓库层负责加解密；匿名来源存空串。明文密码不落任何持久层。
 */
@Entity(tableName = "remote_sources")
data class RemoteSourceEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val host: String,
    val port: Int,
    val share: String,
    val basePath: String,
    val username: String,
    val passwordCipher: String,
    val domain: String,
    val isAnonymous: Boolean,
    val useTls: Boolean,
    val allowSelfSignedTls: Boolean,
    val customHeaders: String = "",
    val createdAtEpochMs: Long,
)
