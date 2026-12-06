package dev.gyro.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.MediaItemDao
import dev.gyro.core.database.dao.MediaSyncStateDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSyncStateEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.database.entity.SkipProfileEntity

@Database(
    entities = [
        PlaybackHistoryEntity::class,
        RemoteSourceEntity::class,
        FavoriteNodeEntity::class,
        MediaItemEntity::class,
        MediaSyncStateEntity::class,
        SkipProfileEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class GyroDatabase : RoomDatabase() {
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun remoteSourceDao(): RemoteSourceDao
    abstract fun favoriteNodeDao(): FavoriteNodeDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun mediaSyncStateDao(): MediaSyncStateDao
    abstract fun skipProfileDao(): SkipProfileDao

    companion object {
        private const val DB_NAME = "gyro.db"

        fun create(context: Context): GyroDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                GyroDatabase::class.java,
                DB_NAME
            )
                .setDriver(BundledSQLiteDriver())
                // Do NOT chain fallbackToDestructiveMigrationOnDowngrade(): in room3 it overwrites
                // requireMigration=true and breaks upgrade fallback; fallbackToDestructiveMigration
                // already enables destructive downgrade fallback.
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
