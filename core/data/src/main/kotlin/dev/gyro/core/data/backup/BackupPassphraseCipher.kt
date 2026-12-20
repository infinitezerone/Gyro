package dev.gyro.core.data.backup

import dev.gyro.core.model.BackupInvalidArchiveException
import dev.gyro.core.model.BackupInvalidPassphraseException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable passphrase-based AES-256-GCM cipher for encrypting backup credential vaults across
 * devices (unlike Android Keystore, which is hardware-bound to the local device).
 *
 * Wire format: `MAGIC (8 bytes) || SALT (16 bytes) || IV (12 bytes) || AES-GCM ciphertext+tag`.
 */
internal object BackupPassphraseCipher {

    private val MAGIC = "GYROSEC1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"

    private val random = SecureRandom()

    fun encrypt(plainBytes: ByteArray, passphrase: String): ByteArray {
        require(passphrase.isNotEmpty()) { "Backup passphrase must not be empty" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)

        return ByteArray(MAGIC.size + SALT_BYTES + IV_BYTES + encrypted.size).apply {
            System.arraycopy(MAGIC, 0, this, 0, MAGIC.size)
            System.arraycopy(salt, 0, this, MAGIC.size, SALT_BYTES)
            System.arraycopy(iv, 0, this, MAGIC.size + SALT_BYTES, IV_BYTES)
            System.arraycopy(encrypted, 0, this, MAGIC.size + SALT_BYTES + IV_BYTES, encrypted.size)
        }
    }

    fun decrypt(blob: ByteArray, passphrase: String): ByteArray {
        val headerSize = MAGIC.size + SALT_BYTES + IV_BYTES
        if (blob.size <= headerSize) {
            throw BackupInvalidArchiveException("Encrypted backup vault is truncated")
        }
        val header = blob.copyOfRange(0, MAGIC.size)
        if (!header.contentEquals(MAGIC)) {
            throw BackupInvalidArchiveException("Unsupported encrypted vault header")
        }
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        val iv = blob.copyOfRange(MAGIC.size + SALT_BYTES, headerSize)
        val ciphertext = blob.copyOfRange(headerSize, blob.size)
        val key = deriveKey(passphrase, salt)

        return try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (badTag: AEADBadTagException) {
            throw BackupInvalidPassphraseException(badTag)
        } catch (err: GeneralSecurityException) {
            throw BackupInvalidArchiveException("Failed to decrypt backup vault", err)
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
