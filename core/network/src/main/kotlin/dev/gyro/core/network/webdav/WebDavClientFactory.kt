package dev.gyro.core.network.webdav

import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.network.applyTrustAllTlsIfNeeded
import dev.gyro.core.network.di.BaseHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * Derives a WebDAV client per source: starts from `newBuilder()` on the shared base (@BaseHttpClient),
 * reusing the connection pool; caches clients by a digest of auth/TLS/header config so `SSLContext` is not rebuilt on every Range request.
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

    /** Builds or reuses the client for [source]: dual-layer auth (preemptive Basic + Digest 401 retry) + optional trust of self-signed TLS. */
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
                // header() overrides same-named headers on the base (e.g. a custom User-Agent overriding the default Gyro-android).
                addInterceptor { chain ->
                    val builder = chain.request().newBuilder()
                    for ((name, value) in parsedHeaders) {
                        builder.header(name, value)
                    }
                    chain.proceed(builder.build())
                }
            }
            if (source.username.isNotEmpty()) {
                // Dual-layer auth: the interceptor preemptively sets Basic (passes on most servers); for servers requiring Digest
                // (some NAS devices), the authenticator retries per RFC2617 after a 401 challenge.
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
            applyTrustAllTlsIfNeeded(source)
        }
        .build()

    private companion object {
        const val MAX_CACHED_CLIENTS = 16
    }
}
