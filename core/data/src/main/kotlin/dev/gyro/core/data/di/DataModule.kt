package dev.gyro.core.data.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dev.gyro.core.data.repository.AiSubtitleCloudRepository
import dev.gyro.core.data.repository.AiSubtitleModelManager
import dev.gyro.core.data.repository.CastTransportRepository
import dev.gyro.core.data.repository.DefaultAiSubtitleCloudRepository
import dev.gyro.core.data.repository.DefaultCastTransportRepository
import dev.gyro.core.data.repository.DefaultRemoteAccessRepository
import dev.gyro.core.data.repository.RemoteAccessRepository
import dev.gyro.core.data.backup.DefaultBackupRepository
import dev.gyro.core.data.repository.AppCacheRepository
import dev.gyro.core.data.repository.BackupRepository
import dev.gyro.core.data.repository.BrowserBookmarkRepository
import dev.gyro.core.data.repository.BrowserHistoryRepository
import dev.gyro.core.data.repository.BrowserSessionStore
import dev.gyro.core.data.repository.CustomFolderRepository
import dev.gyro.core.data.repository.DefaultAiSubtitleModelManager
import dev.gyro.core.data.repository.DefaultOnDeviceAiCapabilityProvider
import dev.gyro.core.data.repository.OnDeviceAiCapabilityProvider
import dev.gyro.core.data.repository.DanmakuRepository
import dev.gyro.core.data.download.DefaultDownloadRangeReaderFactory
import dev.gyro.core.data.download.DownloadRangeReaderFactory
import dev.gyro.core.data.identity.DefaultMediaIdentityResolver
import dev.gyro.core.data.identity.MediaIdentityResolver
import dev.gyro.core.data.repository.DownloadRepository
import dev.gyro.core.data.repository.DiagnosticLogRepository
import dev.gyro.core.data.repository.DefaultAppCacheRepository
import dev.gyro.core.data.repository.DefaultBrowserBookmarkRepository
import dev.gyro.core.data.repository.DefaultBrowserHistoryRepository
import dev.gyro.core.data.repository.DefaultBrowserSessionStore
import dev.gyro.core.data.repository.DefaultCustomFolderRepository
import dev.gyro.core.data.repository.DefaultDanmakuRepository
import dev.gyro.core.data.repository.DefaultDiagnosticLogRepository
import dev.gyro.core.data.repository.DefaultDownloadRepository
import dev.gyro.core.data.repository.DefaultExternalSubtitleStore
import dev.gyro.core.data.repository.DefaultFavoritesRepository
import dev.gyro.core.data.repository.DefaultM3uImportRepository
import dev.gyro.core.data.remote.DefaultCastMediaResolver
import dev.gyro.core.data.remote.DefaultRemoteMediaResolver
import dev.gyro.core.data.remote.DefaultStreamUrlProber
import dev.gyro.core.data.remote.StreamUrlProber
import dev.gyro.core.data.repository.DefaultMediaRepository
import dev.gyro.core.data.repository.DefaultMpvConfigRepository
import dev.gyro.core.data.repository.DefaultOnlineSubtitleRepository
import dev.gyro.core.data.repository.DefaultPlaybackHistoryRepository
import dev.gyro.core.data.repository.DefaultRemoteSourceRepository
import dev.gyro.core.data.repository.DefaultScreenshotRepository
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.DefaultSkipProfileRepository
import dev.gyro.core.data.repository.DefaultSubtitleFontRepository
import dev.gyro.core.data.repository.DefaultSubtitleRepository
import dev.gyro.core.data.repository.DefaultThumbnailRepository
import dev.gyro.core.data.repository.M3uImportRepository
import dev.gyro.core.data.repository.MediaRepository
import dev.gyro.core.data.repository.ExternalSubtitleStore
import dev.gyro.core.data.repository.FavoritesRepository
import dev.gyro.core.data.storage.AiSubtitleModelsBucketProvider
import dev.gyro.core.data.storage.BrowserCacheBucketProvider
import dev.gyro.core.data.storage.ExternalSubtitlesBucketProvider
import dev.gyro.core.data.storage.LocalDanmakuBucketProvider
import dev.gyro.core.data.storage.OfflineDownloadsBucketProvider
import dev.gyro.core.data.storage.ShaderCacheBucketProvider
import dev.gyro.core.data.storage.StorageBucketProvider
import dev.gyro.core.data.storage.SubtitleCacheBucketProvider
import dev.gyro.core.data.storage.ThumbnailCacheBucketProvider
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.OnlineSubtitleRepository
import dev.gyro.core.data.repository.PlaybackHistoryRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.ScreenshotRepository
import dev.gyro.core.data.repository.SettingsRepository
import dev.gyro.core.data.repository.SkipProfileRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.data.repository.SubtitleRepository
import dev.gyro.core.data.repository.ThumbnailRepository
import dev.gyro.core.data.util.ConnectivityManagerNetworkMonitor
import dev.gyro.core.data.util.NetworkMonitor
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface DataModule {

    @Binds
    @Singleton
    fun bindNetworkMonitor(
        impl: ConnectivityManagerNetworkMonitor,
    ): NetworkMonitor

    @Binds
    @Singleton
    fun bindThumbnailRepository(
        impl: DefaultThumbnailRepository,
    ): ThumbnailRepository

    @Binds
    @Singleton
    fun bindDownloadRepository(
        impl: DefaultDownloadRepository,
    ): DownloadRepository

    @Binds
    @Singleton
    fun bindDownloadRangeReaderFactory(
        impl: DefaultDownloadRangeReaderFactory,
    ): DownloadRangeReaderFactory

    @Binds
    @Singleton
    fun bindMediaIdentityResolver(
        impl: DefaultMediaIdentityResolver,
    ): MediaIdentityResolver

    @Binds
    @Singleton
    fun bindCustomFolderRepository(
        impl: DefaultCustomFolderRepository,
    ): CustomFolderRepository

    @Binds
    @Singleton
    fun bindSettingsRepository(
        impl: DefaultSettingsRepository,
    ): SettingsRepository

    @Binds
    @Singleton
    fun bindBackupRepository(
        impl: DefaultBackupRepository,
    ): BackupRepository

    @Binds
    @Singleton
    fun bindPlaybackHistoryRepository(
        impl: DefaultPlaybackHistoryRepository,
    ): PlaybackHistoryRepository

    @Binds
    @Singleton
    fun bindBrowserHistoryRepository(
        impl: DefaultBrowserHistoryRepository,
    ): BrowserHistoryRepository

    @Binds
    @Singleton
    fun bindBrowserBookmarkRepository(
        impl: DefaultBrowserBookmarkRepository,
    ): BrowserBookmarkRepository

    @Binds
    @Singleton
    fun bindBrowserSessionStore(
        impl: DefaultBrowserSessionStore,
    ): BrowserSessionStore

    @Binds
    @Singleton
    fun bindMediaRepository(
        impl: DefaultMediaRepository,
    ): MediaRepository

    @Binds
    @Singleton
    fun bindMpvConfigRepository(
        impl: DefaultMpvConfigRepository,
    ): MpvConfigRepository

    @Binds
    @Singleton
    fun bindSubtitleRepository(
        impl: DefaultSubtitleRepository,
    ): SubtitleRepository

    @Binds
    @Singleton
    fun bindDanmakuRepository(
        impl: DefaultDanmakuRepository,
    ): DanmakuRepository

    @Binds
    @Singleton
    fun bindSubtitleFontRepository(
        impl: DefaultSubtitleFontRepository,
    ): SubtitleFontRepository

    @Binds
    @Singleton
    fun bindOnlineSubtitleRepository(
        impl: DefaultOnlineSubtitleRepository,
    ): OnlineSubtitleRepository

    @Binds
    @Singleton
    fun bindScreenshotRepository(
        impl: DefaultScreenshotRepository,
    ): ScreenshotRepository

    @Binds
    @Singleton
    fun bindRemoteSourceRepository(
        impl: DefaultRemoteSourceRepository,
    ): RemoteSourceRepository

    @Binds
    @Singleton
    fun bindFavoritesRepository(
        impl: DefaultFavoritesRepository,
    ): FavoritesRepository

    @Binds
    @Singleton
    fun bindM3uImportRepository(
        impl: DefaultM3uImportRepository,
    ): M3uImportRepository

    @Binds
    @Singleton
    fun bindRemoteMediaResolver(
        impl: DefaultRemoteMediaResolver,
    ): dev.gyro.core.model.RemoteMediaResolver

    @Binds
    @Singleton
    fun bindCastMediaResolver(
        impl: DefaultCastMediaResolver,
    ): dev.gyro.core.model.CastMediaResolver

    @Binds
    @Singleton
    fun bindStreamUrlProber(
        impl: DefaultStreamUrlProber,
    ): StreamUrlProber

    @Binds
    @Singleton
    fun bindSkipProfileRepository(
        impl: DefaultSkipProfileRepository,
    ): SkipProfileRepository

    @Binds
    @Singleton
    fun bindAppCacheRepository(
        impl: DefaultAppCacheRepository,
    ): AppCacheRepository

    @Binds
    @Singleton
    fun bindDiagnosticLogRepository(
        impl: DefaultDiagnosticLogRepository,
    ): DiagnosticLogRepository

    @Binds
    @Singleton
    fun bindExternalSubtitleStore(
        impl: DefaultExternalSubtitleStore,
    ): ExternalSubtitleStore

    @Binds
    @Singleton
    fun bindAiSubtitleModelManager(
        impl: DefaultAiSubtitleModelManager,
    ): AiSubtitleModelManager

    @Binds
    @Singleton
    fun bindOnDeviceAiCapabilityProvider(
        impl: DefaultOnDeviceAiCapabilityProvider,
    ): OnDeviceAiCapabilityProvider

    @Binds
    @Singleton
    fun bindRemoteAccessRepository(
        impl: DefaultRemoteAccessRepository,
    ): RemoteAccessRepository

    @Binds
    @Singleton
    fun bindAiSubtitleCloudRepository(
        impl: DefaultAiSubtitleCloudRepository,
    ): AiSubtitleCloudRepository

    @Binds
    @Singleton
    fun bindCastTransportRepository(
        impl: DefaultCastTransportRepository,
    ): CastTransportRepository

    @Binds
    @IntoSet
    fun bindThumbnailCacheBucketProvider(
        impl: ThumbnailCacheBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindSubtitleCacheBucketProvider(
        impl: SubtitleCacheBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindShaderCacheBucketProvider(
        impl: ShaderCacheBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindBrowserCacheBucketProvider(
        impl: BrowserCacheBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindExternalSubtitlesBucketProvider(
        impl: ExternalSubtitlesBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindLocalDanmakuBucketProvider(
        impl: LocalDanmakuBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindAiSubtitleModelsBucketProvider(
        impl: AiSubtitleModelsBucketProvider,
    ): StorageBucketProvider

    @Binds
    @IntoSet
    fun bindOfflineDownloadsBucketProvider(
        impl: OfflineDownloadsBucketProvider,
    ): StorageBucketProvider
}
