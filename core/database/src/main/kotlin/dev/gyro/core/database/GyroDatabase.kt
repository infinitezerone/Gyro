package dev.gyro.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.MediaItemDao
import dev.gyro.core.database.dao.MediaSyncStateDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSyncStateEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity

@Database(
    entities = [
        PlaybackHistoryEntity::class,
        RemoteSourceEntity::class,
        FavoriteNodeEntity::class,
        MediaItemEntity::class,
        MediaSyncStateEntity::class,
    ],
    version = 10,
    exportSchema = false,
)
abstract class GyroDatabase : RoomDatabase() {
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun remoteSourceDao(): RemoteSourceDao
    abstract fun favoriteNodeDao(): FavoriteNodeDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun mediaSyncStateDao(): MediaSyncStateDao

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
         * Introduces the persisted media library. Until v9 the scan result lived only in memory, so
         * every cold start re-queried MediaStore and re-walked every granted SAF folder.
         */
        private val MIGRATION_8_9: Migration = Migration(8, 9) { connection ->
            connection.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_item` (
                    `uri` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `mediaId` INTEGER NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `sizeBytes` INTEGER NOT NULL,
                    `width` INTEGER NOT NULL,
                    `height` INTEGER NOT NULL,
                    `dateModified` INTEGER NOT NULL,
                    `folderName` TEXT NOT NULL,
                    `mimeType` TEXT,
                    `isVisible` INTEGER NOT NULL,
                    `metadataUpdatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`uri`)
                )
                """.trimIndent()
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_media_item_source` ON `media_item` (`source`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_media_item_isVisible` ON `media_item` (`isVisible`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_media_item_dateModified` ON `media_item` (`dateModified`)")
            connection.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_sync_state` (
                    `source` TEXT NOT NULL,
                    `lastSyncedAt` INTEGER NOT NULL,
                    `lastGeneration` INTEGER NOT NULL,
                    PRIMARY KEY(`source`)
                )
                """.trimIndent()
            )
        }

        private val MIGRATION_9_10: Migration = Migration(9, 10) { connection ->
            connection.execSQL(
                "ALTER TABLE playback_history ADD COLUMN httpHeadersRaw TEXT NOT NULL DEFAULT ''"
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
                .addMigrations(MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
