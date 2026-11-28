package dev.gyro.core.network

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keystore AES/GCM 凭据加解密。密文格式 `Base64(iv || ciphertext)`，密钥常驻 AndroidKeyStore，
 * 不可导出；数据库只存密文，来源编辑与播放解析时才解密为明文。
 */
interface RemoteCredentialsCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherText: String): String

    /** 供需兼容历史明文记录的敏感字段（如请求头）使用：新数据带前缀加密，旧明文透明读回。 */
    fun encryptPrefixed(plainText: String): String =
        if (plainText.isEmpty()) "" else "$ENC_V1_PREFIX${encrypt(plainText)}"

    fun decryptPrefixed(stored: String): String =
        if (stored.startsWith(ENC_V1_PREFIX)) decrypt(stored.removePrefix(ENC_V1_PREFIX)) else stored

    private companion object {
        const val ENC_V1_PREFIX = "ENC_V1:"
    }
}

@Singleton
class KeystoreRemoteCredentialsCipher @Inject constructor() : RemoteCredentialsCipher {

    private val key: SecretKey by lazy {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            existing
        } else {
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore"
            )
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
    }

    override fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
    }

    override fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        return runCatching {
            val data = Base64.decode(cipherText, Base64.NO_WRAP)
            if (data.size <= 12) return ""
            val iv = data.copyOfRange(0, 12)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data.copyOfRange(12, data.size)), Charsets.UTF_8)
        }.onFailure { t ->
            Log.w(TAG, "Failed to decrypt stored credential; returning empty string", t)
        }.getOrDefault("")
    }

    private companion object {
        const val TAG = "Gyro/CredCipher"
        const val KEY_ALIAS = "gyro_remote_credentials"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
