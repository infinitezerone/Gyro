package dev.gyro.core.network

import dev.gyro.core.model.RemoteSource
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

/**
 * Configures a TLS context trusting self-signed certificates for HTTPS remote sources with `allowSelfSignedTls`,
 * shared by OpenList, WebDAV and other remote clients so trust manager logic is not duplicated.
 */
internal fun OkHttpClient.Builder.applyTrustAllTlsIfNeeded(source: RemoteSource): OkHttpClient.Builder {
    if (!source.useTls || !source.allowSelfSignedTls) return this
    return applyTrustAllTls()
}

/** Configures a TLS context trusting all certificates and hostnames; only for remote sources where the user explicitly enabled 'allow self-signed certificates'. */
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
