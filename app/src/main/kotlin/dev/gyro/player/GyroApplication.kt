package dev.gyro.player

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.gyro.core.data.media.LocalMediaStreamProber
import dev.gyro.core.data.repository.CrashLogStore
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoader
import dev.gyro.core.data.thumbnail.ThumbnailLoaderInstaller
import dev.gyro.core.data.thumbnail.VideoThumbnailLoader
import dev.gyro.core.model.LocalMediaStreamInfo
import dev.gyro.core.ui.LocalMediaStreamProbeHost
import dev.gyro.core.ui.MediaStreamProbeCacheEntry
import dev.gyro.core.ui.MediaStreamProbeClient
import dev.gyro.core.ui.RemoteThumbnailLoaderHost
import dev.gyro.core.ui.VideoThumbnailLoaderHost
import dev.gyro.player.di.NativeFrameExtractorInstaller
import javax.inject.Inject

@HiltAndroidApp
class GyroApplication : Application() {

    @Inject
    lateinit var thumbnailLoaderInstaller: ThumbnailLoaderInstaller

    @Inject
    lateinit var nativeFrameExtractorInstaller: NativeFrameExtractorInstaller

    @Inject
    lateinit var localMediaStreamProber: LocalMediaStreamProber

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        thumbnailLoaderInstaller.install()
        VideoThumbnailLoaderHost.install(VideoThumbnailLoader::get)
        RemoteThumbnailLoaderHost.install(RemoteThumbnailLoader::get)
        nativeFrameExtractorInstaller.install()
        LocalMediaStreamProber.install(localMediaStreamProber)
        LocalMediaStreamProbeHost.install(
            object : MediaStreamProbeClient {
                override fun isLocalProbableUri(uriString: String): Boolean =
                    LocalMediaStreamProber.isLocalProbableUri(uriString)

                override fun peekCache(uriString: String): MediaStreamProbeCacheEntry? =
                    localMediaStreamProber.peekCache(uriString)?.let { MediaStreamProbeCacheEntry(it.info) }

                override suspend fun probe(uriString: String): LocalMediaStreamInfo? =
                    localMediaStreamProber.probe(uriString)
            },
        )
    }
}
