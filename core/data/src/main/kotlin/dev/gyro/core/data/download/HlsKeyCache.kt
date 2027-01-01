package dev.gyro.core.data.download

import dev.gyro.core.model.HlsEncryptionKey
import java.io.IOException
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val HLS_AES_KEY_BYTES = 16

internal class HlsKeyCache(
    private val httpClient: OkHttpClient,
    private val headers: Map<String, String>,
) {
    private val mutex = Mutex()
    private val keys = mutableMapOf<String, ByteArray>()

    suspend fun get(keyUri: String): ByteArray = mutex.withLock {
        keys[keyUri]?.let { return it }
        val request = Request.Builder()
            .url(keyUri)
            .header("Accept-Encoding", "identity")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val bytes = suspendCancellableCoroutine<ByteArray> { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            try {
                                if (!resp.isSuccessful) {
                                    throw IOException("HTTP ${resp.code} fetching AES-128 key")
                                }
                                val data = resp.body?.bytes() ?: throw IOException("Empty AES-128 key response")
                                if (cont.isActive) cont.resume(data)
                            } catch (e: Exception) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }
                        }
                    }
                },
            )
        }
        if (bytes.size != HLS_AES_KEY_BYTES) {
            throw IOException("Invalid AES-128 key length: ${bytes.size} bytes")
        }
        keys[keyUri] = bytes
        bytes
    }
}

internal fun buildHlsIv(key: HlsEncryptionKey, sequence: Long): ByteArray {
    val rawHex = key.ivHex?.trim()
        ?.removePrefix("0x")
        ?.removePrefix("0X")
        ?.takeIf { it.isNotEmpty() }
    if (rawHex != null) {
        val padded = rawHex.padStart(HLS_AES_KEY_BYTES * 2, '0').takeLast(HLS_AES_KEY_BYTES * 2)
        return ByteArray(HLS_AES_KEY_BYTES) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }
    val bytes = BigInteger.valueOf(sequence).toByteArray()
    val iv = ByteArray(HLS_AES_KEY_BYTES)
    val copyLen = minOf(bytes.size, HLS_AES_KEY_BYTES)
    System.arraycopy(bytes, bytes.size - copyLen, iv, HLS_AES_KEY_BYTES - copyLen, copyLen)
    return iv
}

internal fun decryptHlsAes128Cbc(
    cipherText: ByteArray,
    keyBytes: ByteArray,
    ivBytes: ByteArray,
): ByteArray {
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(
        Cipher.DECRYPT_MODE,
        SecretKeySpec(keyBytes, "AES"),
        IvParameterSpec(ivBytes),
    )
    return cipher.doFinal(cipherText)
}
