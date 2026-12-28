package dev.gyro.player.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.download.ModelDownloadServiceLauncher
import dev.gyro.player.service.DownloadServiceLauncherImpl
import dev.gyro.player.service.ModelDownloadServiceLauncherImpl
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloadModule {

    @Binds
    @Singleton
    abstract fun bindDownloadServiceLauncher(impl: DownloadServiceLauncherImpl): DownloadServiceLauncher

    @Binds
    @Singleton
    abstract fun bindModelDownloadServiceLauncher(
        impl: ModelDownloadServiceLauncherImpl,
    ): ModelDownloadServiceLauncher
}

