package dev.gyro.core.domain.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.gyro.core.data.storage.StorageBucketProvider
import dev.gyro.core.domain.cast.CastController
import dev.gyro.core.domain.cast.DefaultCastController
import dev.gyro.core.domain.session.DefaultPlaybackSession
import dev.gyro.core.domain.session.PlaybackSession
import dev.gyro.core.domain.storage.CustomShadersBucketProvider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DomainModule {

    @Binds
    @Singleton
    abstract fun bindPlaybackSession(impl: DefaultPlaybackSession): PlaybackSession

    @Binds
    @Singleton
    abstract fun bindCastController(impl: DefaultCastController): CastController

    @Binds
    @IntoSet
    abstract fun bindCustomShadersBucketProvider(
        impl: CustomShadersBucketProvider,
    ): StorageBucketProvider
}
