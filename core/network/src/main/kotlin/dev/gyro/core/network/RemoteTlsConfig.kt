package dev.gyro.core.network

import dev.gyro.core.model.RemoteSource
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

/**
 * 为启用 `allowSelfSignedTls` 的 HTTPS 远程源配置信任自签名证书的 TLS 上下文，
 * 由 OpenList 与 WebDAV 等多个远程客户端共享，避免重复实现信任管理器逻辑。
 */
internal fun OkHttpClient.Builder.applyTrustAllTlsIfNeeded(source: RemoteSource): OkHttpClient.Builder {
    if (!source.useTls || !source.allowSelfSignedTls) return this
    return applyTrustAllTls()
}

/**
 * 配置信任所有证书与主机名的 TLS 上下文，仅限用户显式开启「允许自签名证书」的远程源调用。
 */
fun OkHttpClient.Builder.applyTrustAllTls(): OkHttpClient.Builder {
    val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    val sslContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustAll), SecureRandom())
    }
    return sslSocketFactory(sslContext.socketFactory, trustAll)
        .hostnameVerifier { _, _ -> true }
}
