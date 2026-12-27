package dev.gyro.core.data.thumbnail

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient

/**
 * Installs Hilt-managed thumbnail loaders into the process-level registries used by non-injected
 * Compose helpers, keeping [OkHttpClient] encapsulated inside `:core:data`.
 */
@Singleton
class ThumbnailLoaderInstaller @Inject constructor(
    @LocalThumbnailLoader private val localLoader: ImageLoader,
    @RemoteThumbnailLoaderQualifier private val remoteLoader: ImageLoader,
    @RemoteThumbnailHttpClient private val remoteHttpClient: OkHttpClient,
) {
    fun install() {
        VideoThumbnailLoader.install(localLoader)
        RemoteThumbnailLoader.install(remoteLoader, remoteHttpClient)
    }
}

/** Qualifier for the local-only video thumbnail Coil [ImageLoader]. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class LocalThumbnailLoader

/** Qualifier for the network-enabled remote thumbnail Coil [ImageLoader]. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RemoteThumbnailLoaderQualifier

/** Qualifier for the dedicated disk cache backing player filmstrip/gallery scrub thumbnails. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class FilmstripDiskCache

/** Qualifier for the shared [OkHttpClient] backing remote thumbnail requests. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class RemoteThumbnailHttpClient

@Module
@InstallIn(SingletonComponent::class)
object ThumbnailModule {

    @Provides
    @Singleton
    @RemoteThumbnailHttpClient
    fun provideRemoteThumbnailHttpClient(): OkHttpClient =
        RemoteThumbnailLoader.newDefaultHttpClient()

    @Provides
    @Singleton
    @LocalThumbnailLoader
    fun provideLocalThumbnailLoader(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ): ImageLoader = VideoThumbnailLoader.build(context, ioDispatcher)

    @Provides
    @Singleton
    @FilmstripDiskCache
    fun provideFilmstripDiskCache(
        @ApplicationContext context: Context,
    ): DiskCache = ThumbnailDiskCache.buildFilmstripDiskCache(context)

    @Provides
    @Singleton
    @RemoteThumbnailLoaderQualifier
    fun provideRemoteThumbnailLoader(
        @ApplicationContext context: Context,
        @RemoteThumbnailHttpClient client: OkHttpClient,
    ): ImageLoader = RemoteThumbnailLoader.build(context, client, useDiskCache = true)
}
