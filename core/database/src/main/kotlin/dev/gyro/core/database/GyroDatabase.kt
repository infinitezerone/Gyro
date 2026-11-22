package dev.gyro.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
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
    version = 8,
    exportSchema = false,
)
abstract class GyroDatabase : RoomDatabase() {
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun remoteSourceDao(): RemoteSourceDao
    abstract fun favoriteNodeDao(): FavoriteNodeDao

    companion object {
        private const val DB_NAME = "gyro.db"

        private val MIGRATION_6_7: Migration = Migration(6, 7) { connection ->
            connection.execSQL(
                "ALTER TABLE playback_history ADD COLUMN videoWidth INTEGER NOT NULL DEFAULT 0"
            )
            connection.execSQL(
                "ALTER TABLE playback_history ADD COLUMN videoHeight INTEGER NOT NULL DEFAULT 0"
            )
        }

        private val MIGRATION_7_8: Migration = Migration(7, 8) { connection ->
            connection.execSQL(
                "ALTER TABLE playback_history ADD COLUMN isHdr INTEGER NOT NULL DEFAULT 0"
            )
        }

        /**
         * Preserves v6/v7 user data across video metadata additions while falling back
         * cleanly for older un-shipped dev schemas.
         */
        fun create(context: Context): GyroDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                GyroDatabase::class.java,
                DB_NAME
            )
                .addMigrations(MIGRATION_6_7, MIGRATION_7_8)
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
