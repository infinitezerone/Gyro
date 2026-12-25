package dev.gyro.player

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.gyro.core.data.media.LocalMediaStreamProber
import dev.gyro.core.data.repository.CrashLogStore
import dev.gyro.core.data.thumbnail.ThumbnailLoaderInstaller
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
        nativeFrameExtractorInstaller.install()
        LocalMediaStreamProber.install(localMediaStreamProber)
    }
}
