package dev.gyro.player

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.gyro.core.data.repository.CrashLogStore
import dev.gyro.core.data.thumbnail.ThumbnailLoaderInstaller
import javax.inject.Inject

@HiltAndroidApp
class GyroApplication : Application() {

    @Inject
    lateinit var thumbnailLoaderInstaller: ThumbnailLoaderInstaller

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        thumbnailLoaderInstaller.install()
    }
}
