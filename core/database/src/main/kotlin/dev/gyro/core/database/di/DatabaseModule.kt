package dev.gyro.core.database.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.gyro.core.database.GyroDatabase
import dev.gyro.core.database.dao.BackupDao
import dev.gyro.core.database.dao.BrowserBookmarkDao
import dev.gyro.core.database.dao.BrowserHistoryDao
import dev.gyro.core.database.dao.DanmakuBindingDao
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.LocalPlaylistDao
import dev.gyro.core.database.dao.MediaItemDao
import dev.gyro.core.database.dao.MediaSyncStateDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.dao.SkipProfileDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideGyroDatabase(
        @ApplicationContext context: Context,
    ): GyroDatabase = GyroDatabase.create(context)

    @Provides
    fun providePlaybackHistoryDao(
        database: GyroDatabase,
    ): PlaybackHistoryDao = database.playbackHistoryDao()

    @Provides
    fun provideBrowserHistoryDao(
        database: GyroDatabase,
    ): BrowserHistoryDao = database.browserHistoryDao()

    @Provides
    fun provideBrowserBookmarkDao(
        database: GyroDatabase,
    ): BrowserBookmarkDao = database.browserBookmarkDao()

    @Provides
    fun provideLocalPlaylistDao(
        database: GyroDatabase,
    ): LocalPlaylistDao = database.localPlaylistDao()

    @Provides
    fun provideRemoteSourceDao(
        database: GyroDatabase,
    ): RemoteSourceDao = database.remoteSourceDao()

    @Provides
    fun provideFavoriteNodeDao(
        database: GyroDatabase,
    ): FavoriteNodeDao = database.favoriteNodeDao()

    @Provides
    fun provideMediaItemDao(
        database: GyroDatabase,
    ): MediaItemDao = database.mediaItemDao()

    @Provides
    fun provideMediaSyncStateDao(
        database: GyroDatabase,
    ): MediaSyncStateDao = database.mediaSyncStateDao()

    @Provides
    fun provideSkipProfileDao(
        database: GyroDatabase,
    ): SkipProfileDao = database.skipProfileDao()

    @Provides
    fun provideDanmakuBindingDao(
        database: GyroDatabase,
    ): DanmakuBindingDao = database.danmakuBindingDao()

    @Provides
    fun provideDownloadTaskDao(
        database: GyroDatabase,
    ): DownloadTaskDao = database.downloadTaskDao()

    @Provides
    fun provideBackupDao(
        database: GyroDatabase,
    ): BackupDao = database.backupDao()
}
