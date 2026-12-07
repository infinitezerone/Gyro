package dev.gyro.core.common.time.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.common.time.SystemGyroClock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ClockModule {

    @Binds
    @Singleton
    abstract fun bindsGyroClock(impl: SystemGyroClock): GyroClock
}
