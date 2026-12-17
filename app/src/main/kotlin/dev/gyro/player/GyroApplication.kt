package dev.gyro.player

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.data.repository.CrashLogStore
import dev.gyro.player.playback.WedgedCoreGuard
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

@HiltAndroidApp
class GyroApplication : Application() {

    @Inject lateinit var wedgedCoreGuard: WedgedCoreGuard
    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        // Watch EngineUnrecoverable for the entire process lifetime so a wedged native core is
        // still caught even if PlaybackService was destroyed by the OS while paused.
        wedgedCoreGuard.start(applicationScope)
    }
}
