package dev.gyro.player.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.model.AppEdition
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object EditionModule {

    @Provides
    @Singleton
    fun provideAppEdition(): AppEdition = AppEdition(aiSubtitlesEnabled = false)
}
