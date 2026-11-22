package dev.gyro.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity

@Database(
    entities = [
        PlaybackHistoryEntity::class,
        RemoteSourceEntity::class,
        FavoriteNodeEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class GyroDatabase : RoomDatabase() {
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun remoteSourceDao(): RemoteSourceDao
    abstract fun favoriteNodeDao(): FavoriteNodeDao

    companion object {
        private const val DB_NAME = "gyro.db"

        /**
         * The app has not shipped, so schema changes bump the version without migration code:
         * existing dev installs are dropped and rebuilt by the destructive fallback below.
         */
        fun create(context: Context): GyroDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                GyroDatabase::class.java,
                DB_NAME
            )
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
