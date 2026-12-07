package dev.gyro.core.network.di

import retrofit2.converter.kotlinx.serialization.asConverterFactory
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.gyro.core.network.DefaultRemoteBrowserDispatcher
import dev.gyro.core.network.KeystoreRemoteCredentialsCipher
import dev.gyro.core.network.RemoteBrowserDispatcher
import dev.gyro.core.network.RemoteCredentialsCipher
import dev.gyro.core.network.subtitle.AssrtSubtitleProvider
import dev.gyro.core.network.subtitle.OnlineSubtitleProvider
import dev.gyro.core.network.subtitle.OpenSubtitlesSubtitleProvider
import dev.gyro.core.network.subtitle.ThunderSubtitleProvider
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/** 标记全 app 共享的基座 [OkHttpClient]；各协议 client 用 `newBuilder()` 从它派生。 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class BaseHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkBindings {

    @Binds
    @Singleton
    abstract fun bindRemoteBrowserDispatcher(
        impl: DefaultRemoteBrowserDispatcher,
    ): RemoteBrowserDispatcher

    @Binds
    @Singleton
    abstract fun bindRemoteCredentialsCipher(
        impl: KeystoreRemoteCredentialsCipher,
    ): RemoteCredentialsCipher

    @Binds
    @IntoSet
    @Singleton
    abstract fun bindOpenSubtitlesSubtitleProvider(
        impl: OpenSubtitlesSubtitleProvider,
    ): OnlineSubtitleProvider

    @Binds
    @IntoSet
    @Singleton
    abstract fun bindAssrtSubtitleProvider(
        impl: AssrtSubtitleProvider,
    ): OnlineSubtitleProvider

    @Binds
    @IntoSet
    @Singleton
    abstract fun bindThunderSubtitleProvider(
        impl: ThunderSubtitleProvider,
    ): OnlineSubtitleProvider
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkProviders {

    /**
     * 全 app 唯一的基座 client：统一超时与 TLS 规格（RESTRICTED → MODERN → COMPATIBLE 依次
     * 协商，COMPATIBLE 覆盖老 NAS 的 TLS 1.0/1.1）。派生 client 用 `newBuilder()`，连接池共享。
     */
    @Provides
    @Singleton
    @BaseHttpClient
    fun provideBaseHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .connectionSpecs(
            listOf(
                ConnectionSpec.RESTRICTED_TLS,
                ConnectionSpec.MODERN_TLS,
                ConnectionSpec.COMPATIBLE_TLS,
                // 明文 HTTP：LAN 上的 WebDAV/投屏设备（127.0.0.1、192.168.x）离不开它；
                // 不加入此规格，OkHttp 会对所有 http:// 直接抛 CLEARTEXT not enabled。
                ConnectionSpec.CLEARTEXT,
            )
        )
        .addInterceptor { chain ->
            val request = chain.request()
            val updated = if (request.header("User-Agent") == null) {
                request.newBuilder().header("User-Agent", "Gyro-android").build()
            } else {
                request
            }
            chain.proceed(updated)
        }
        .build()

    /**
     * 预留给未来 JSON REST 源（云盘类）的 Retrofit 构建器：已挂基座 client 与序列化转换器，
     * [Retrofit.Builder.baseUrl] 由具体服务在 build() 前覆盖。当前无消费者，属地基预留。
     */
    @Provides
    @Singleton
    fun provideRetrofitBuilder(@BaseHttpClient client: OkHttpClient): Retrofit.Builder =
        Retrofit.Builder()
            .client(client)
            .addConverterFactory(
                Json.asConverterFactory("application/json".toMediaType())
            )
}
