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

/** Marks the app-wide shared base [OkHttpClient]; protocol clients derive from it via `newBuilder()`. */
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
     * The app's single base client: unified timeouts and TLS spec (RESTRICTED -> MODERN -> COMPATIBLE negotiated in order;
     * COMPATIBLE covers TLS 1.0/1.1 on old NAS devices). Derived clients use `newBuilder()` and share the connection pool.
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
                // Cleartext HTTP: LAN WebDAV/cast devices (127.0.0.1, 192.168.x) depend on it;
                // without this spec OkHttp throws CLEARTEXT not enabled for every http:// call.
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
     * Retrofit builder reserved for future JSON REST sources (cloud drives): base client and serialization converter are wired,
     * with [Retrofit.Builder.baseUrl] overridden by each service before build(). No consumers yet; groundwork only.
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
