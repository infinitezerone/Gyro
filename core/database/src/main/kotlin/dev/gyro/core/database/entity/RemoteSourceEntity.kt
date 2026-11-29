package dev.gyro.core.database.entity

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * 远程来源配置（协议类型见 [type]，协议特有参数见 [paramsJson]）。
 *
 * [passwordCipher] 为 Keystore AES/GCM 加密后的 Base64（iv||ciphertext），由 `:core:data`
 * 的仓库层负责加解密；匿名来源存空串。明文密码不落任何持久层。
 *
 * [paramsJson] 为 [dev.gyro.core.model.RemoteSourceParams] 的 JSON（非敏感字段）。
 * [customHeaders] 因内容可能含 token，单独加密存储而不进 JSON。
 * 新增协议字段只需扩展 params 子类并调整迁移策略，本表结构无需变更。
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
    /** WebDAV 自定义请求头（`encryptPrefixed` 加密后的 Base64）。 */
    val customHeaders: String = "",
    val createdAtEpochMs: Long,
)
