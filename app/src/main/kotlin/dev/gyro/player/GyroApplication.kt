package dev.gyro.player

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.gyro.core.data.repository.CrashLogStore

@HiltAndroidApp
class GyroApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
    }
}
