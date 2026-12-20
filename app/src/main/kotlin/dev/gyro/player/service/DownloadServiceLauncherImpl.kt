package dev.gyro.player.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.gyro.core.data.download.DownloadServiceLauncher
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadServiceLauncherImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DownloadServiceLauncher {

    override fun start() {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }
}

