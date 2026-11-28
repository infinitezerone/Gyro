package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.network.di.BaseHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

/**
 * 按来源派生 WebDAV 客户端：从共享基座（@BaseHttpClient）`newBuilder()` 出发，
 * 连接池复用；按认证/TLS/请求头配置摘要缓存客户端，避免每次 Range 请求重建 `SSLContext`。
 */
@Singleton
class WebDavClientFactory @Inject constructor(
    @BaseHttpClient private val base: OkHttpClient,
) {
    private data class ClientKey(
        val username: String,
        val password: String,
        val useTls: Boolean,
        val allowSelfSignedTls: Boolean,
        val customHeaders: String,
    )

    private val lock = Any()
    private val clientCache = object : LinkedHashMap<ClientKey, OkHttpClient>(MAX_CACHED_CLIENTS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ClientKey, OkHttpClient>): Boolean =
            size > MAX_CACHED_CLIENTS
    }

    /** 构造或复用 [source] 的客户端：双层认证（预置 Basic + Digest 401 重试）+ 可选信任自签 TLS。 */
    fun create(source: RemoteSource): OkHttpClient {
        val key = ClientKey(
            username = source.username,
            password = source.password,
            useTls = source.useTls,
            allowSelfSignedTls = source.allowSelfSignedTls,
            customHeaders = source.customHeaders,
        )
        synchronized(lock) {
            clientCache[key]?.let { return it }
        }
        val built = buildClient(source)
        synchronized(lock) {
            return clientCache.getOrPut(key) { built }
        }
    }

    private fun buildClient(source: RemoteSource): OkHttpClient = base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .apply {
            val parsedHeaders = RemoteSourceHeaders.parse(source.customHeaders)
            if (parsedHeaders.isNotEmpty()) {
                // 使用 header() 覆盖基座的同名头（例如自定义 User-Agent 覆盖默认 Gyro-android）。
                addInterceptor { chain ->
                    val builder = chain.request().newBuilder()
                    for ((name, value) in parsedHeaders) {
                        builder.header(name, value)
                    }
                    chain.proceed(builder.build())
                }
            }
            if (source.username.isNotEmpty()) {
                // 双层认证：拦截器预置 Basic（多数服务器一次通过）；对要求 Digest 的
                // 服务器（部分 NAS），401 挑战后由 authenticator 按 RFC2617 重试。
                val token = java.util.Base64.getEncoder().encodeToString(
                    "${source.username}:${source.password}".toByteArray(Charsets.UTF_8)
                )
                addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder().header("Authorization", "Basic $token").build()
                    )
                }
                authenticator(
                    com.burgstaller.okhttp.digest.DigestAuthenticator(
                        com.burgstaller.okhttp.digest.Credentials(source.username, source.password)
                    )
                )
            }
            if (source.useTls && source.allowSelfSignedTls) {
                val trustAll = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val sslContext = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(trustAll), SecureRandom())
                }
                sslSocketFactory(sslContext.socketFactory, trustAll)
                hostnameVerifier { _, _ -> true }
            }
        }
        .build()

    private companion object {
        const val MAX_CACHED_CLIENTS = 16
    }
}
