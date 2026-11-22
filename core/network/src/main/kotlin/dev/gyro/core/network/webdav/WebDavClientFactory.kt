package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.network.di.BaseHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * 按来源派生 WebDAV 客户端：从共享基座（@BaseHttpClient）`newBuilder()` 出发，
 * 连接池复用；认证与 TLS 豁免按来源叠加。
 */
@Singleton
class WebDavClientFactory @Inject constructor(
    @BaseHttpClient private val base: OkHttpClient,
) {

    /** 构造 [source] 的客户端：双层认证（预置 Basic + Digest 401 重试）+ 可选信任自签 TLS。 */
    fun create(source: RemoteSource): OkHttpClient = base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .apply {
            // 来源级自定义请求头：浏览/字幕下载的每个请求都携带（播放侧经 mpv per-file
            // 选项另行注入，见 resolver）。
            RemoteSourceHeaders.parse(source.customHeaders).forEach { (name, value) ->
                addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder().addHeader(name, value).build()
                    )
                }
            }
            if (source.username.isNotEmpty()) {
                // 双层认证：拦截器预置 Basic（多数服务器一次通过）；对要求 Digest 的
                // 服务器（部分 NAS），401 挑战后由 authenticator 按 RFC2617 重试。
                addInterceptor { chain ->
                    val token = java.util.Base64.getEncoder().encodeToString(
                        "${source.username}:${source.password}".toByteArray(Charsets.UTF_8)
                    )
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
                val trustAll = object : javax.net.ssl.X509TrustManager {
                    override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
                    override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {}
                    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
                }
                val sslContext = javax.net.ssl.SSLContext.getInstance("TLS")
                sslContext.init(null, arrayOf(trustAll), java.security.SecureRandom())
                sslSocketFactory(sslContext.socketFactory, trustAll)
                hostnameVerifier { _, _ -> true }
            }
        }
        .build()
}
