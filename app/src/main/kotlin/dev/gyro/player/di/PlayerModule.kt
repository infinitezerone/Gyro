package dev.gyro.player.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.domain.service.PlaybackServiceLauncher
import dev.gyro.core.model.EngineCoreInfo
import dev.gyro.engine.GyroPlayerEngine
import dev.gyro.engine.api.PlayerEngine
import dev.gyro.core.model.RemoteMediaResolver
import dev.gyro.player.BuildConfig
import dev.gyro.player.service.PlaybackServiceLauncherImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PlayerModule {

    @Provides
    @Singleton
    fun provideGyroPlayerEngine(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        @Dispatcher(GyroDispatchers.Default) defaultDispatcher: CoroutineDispatcher,
        remoteMediaResolver: RemoteMediaResolver,
    ): GyroPlayerEngine = GyroPlayerEngine(
        context = context,
        ioDispatcher = ioDispatcher,
        defaultDispatcher = defaultDispatcher,
        remoteResolver = remoteMediaResolver,
    )

    @Provides
    @Singleton
    fun providePlayerEngine(engine: GyroPlayerEngine): PlayerEngine = engine

    @Provides
    @Singleton
    fun providePlaybackServiceLauncher(impl: PlaybackServiceLauncherImpl): PlaybackServiceLauncher = impl

    @Provides
    @Singleton
    fun provideEngineCoreInfoProvider(
        engine: PlayerEngine,
        @ApplicationScope appScope: CoroutineScope,
    ): EngineCoreInfoProvider {
        val buildMpvVersion = BuildConfig.MPV_VERSION
        val initial = EngineCoreInfo(mpvVersion = buildMpvVersion)
        val infoFlow = engine.engineCoreInfo
            .map { runtime ->
                if (runtime.mpvVersion.isBlank() && buildMpvVersion.isNotBlank()) {
                    runtime.copy(mpvVersion = buildMpvVersion)
                } else {
                    runtime
                }
            }
            .stateIn(appScope, SharingStarted.Eagerly, initial)
        return object : EngineCoreInfoProvider {
            override val engineCoreInfo: StateFlow<EngineCoreInfo> = infoFlow
            override val appVersionName: String = BuildConfig.VERSION_NAME
        }
    }
}
