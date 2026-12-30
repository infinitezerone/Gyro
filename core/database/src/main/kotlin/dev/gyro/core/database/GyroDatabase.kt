package dev.gyro.core.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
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
import dev.gyro.core.database.entity.BrowserBookmarkEntity
import dev.gyro.core.database.entity.BrowserHistoryEntity
import dev.gyro.core.database.entity.DanmakuBindingEntity
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.LocalPlaylistEntity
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
        DanmakuBindingEntity::class,
        DownloadTaskEntity::class,
        BrowserHistoryEntity::class,
        BrowserBookmarkEntity::class,
        LocalPlaylistEntity::class,
    ],
    version = 13,
    exportSchema = true,
)
abstract class GyroDatabase : RoomDatabase() {
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun browserHistoryDao(): BrowserHistoryDao
    abstract fun browserBookmarkDao(): BrowserBookmarkDao
    abstract fun localPlaylistDao(): LocalPlaylistDao
    abstract fun remoteSourceDao(): RemoteSourceDao
    abstract fun favoriteNodeDao(): FavoriteNodeDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun mediaSyncStateDao(): MediaSyncStateDao
    abstract fun skipProfileDao(): SkipProfileDao
    abstract fun danmakuBindingDao(): DanmakuBindingDao
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun backupDao(): BackupDao

    companion object {
        private const val DB_NAME = "gyro.db"

        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE playback_history ADD COLUMN secondarySubtitleTrackId INTEGER DEFAULT NULL"
                )
            }
        }

        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE playback_history ADD COLUMN externalSubtitlesRaw TEXT DEFAULT NULL"
                )
            }
        }

        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `danmaku_binding` (
                        `mediaUri` TEXT NOT NULL,
                        `dandanAnimeId` INTEGER,
                        `dandanAnimeTitle` TEXT,
                        `dandanEpisodeId` INTEGER,
                        `dandanEpisodeTitle` TEXT,
                        `localXmlUri` TEXT,
                        `timeOffsetMs` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mediaUri`)
                    )
                    """.trimIndent()
                )
            }
        }

        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `download_tasks` (
                        `id` TEXT NOT NULL,
                        `sourceId` TEXT NOT NULL,
                        `sourceType` TEXT NOT NULL,
                        `path` TEXT NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `localPath` TEXT,
                        `errorMessage` TEXT,
                        `etag` TEXT,
                        `lastModified` TEXT,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        `completedAtMs` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE download_tasks ADD COLUMN displayName TEXT DEFAULT NULL")
                connection.execSQL("ALTER TABLE download_tasks ADD COLUMN requestHeadersJson TEXT DEFAULT NULL")
                connection.execSQL("ALTER TABLE download_tasks ADD COLUMN credentialHeadersCipher TEXT DEFAULT NULL")
            }
        }

        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_history_new` (
                        `uriString` TEXT NOT NULL,
                        `positionMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `videoWidth` INTEGER NOT NULL,
                        `videoHeight` INTEGER NOT NULL,
                        `isHdr` INTEGER NOT NULL,
                        `subtitleDelaySec` REAL,
                        `audioDelaySec` REAL,
                        `audioTrackId` INTEGER,
                        `subtitleTrackId` INTEGER,
                        `secondarySubtitleTrackId` INTEGER,
                        `externalSubtitlesRaw` TEXT,
                        `httpHeadersRaw` TEXT NOT NULL,
                        `identity` TEXT NOT NULL,
                        PRIMARY KEY(`identity`)
                    )
                    """.trimIndent()
                )
                connection.execSQL(
                    """
                    INSERT INTO `playback_history_new` (
                        `uriString`, `positionMs`, `durationMs`, `updatedAt`, `title`, `videoWidth`,
                        `videoHeight`, `isHdr`, `subtitleDelaySec`, `audioDelaySec`, `audioTrackId`,
                        `subtitleTrackId`, `secondarySubtitleTrackId`, `externalSubtitlesRaw`,
                        `httpHeadersRaw`, `identity`
                    ) SELECT
                        `uriString`, `positionMs`, `durationMs`, `updatedAt`, `title`, `videoWidth`,
                        `videoHeight`, `isHdr`, `subtitleDelaySec`, `audioDelaySec`, `audioTrackId`,
                        `subtitleTrackId`, `secondarySubtitleTrackId`, `externalSubtitlesRaw`,
                        `httpHeadersRaw`, `uriString`
                    FROM `playback_history`
                    """.trimIndent()
                )
                connection.execSQL("DROP TABLE `playback_history`")
                connection.execSQL("ALTER TABLE `playback_history_new` RENAME TO `playback_history`")
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_playback_history_updatedAt` " +
                        "ON `playback_history` (`updatedAt`)"
                )
            }
        }

        internal val MIGRATION_9_10 = object : Migration(9, 10) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE favorite_nodes ADD COLUMN identity TEXT NOT NULL DEFAULT ''"
                )
                // Legacy shortcut rows stay keyed by the old target URI until their first
                // identity-aware write promotes them; folders intentionally stay empty.
                connection.execSQL(
                    "UPDATE favorite_nodes SET identity = targetUri WHERE isFolder = 0"
                )
            }
        }

        internal val MIGRATION_10_11 = object : Migration(10, 11) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `browser_history` (
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `host` TEXT NOT NULL,
                        `visitedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`url`)
                    )
                    """.trimIndent()
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_browser_history_visitedAtMs` " +
                        "ON `browser_history` (`visitedAtMs`)"
                )
            }
        }

        internal val MIGRATION_11_12 = object : Migration(11, 12) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `browser_bookmarks` (
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `host` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`url`)
                    )
                    """.trimIndent()
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_browser_bookmarks_createdAtMs` " +
                        "ON `browser_bookmarks` (`createdAtMs`)"
                )
            }
        }

        internal val MIGRATION_12_13 = object : Migration(12, 13) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_playlist` (
                        `uriString` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `folderName` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `dateModified` INTEGER NOT NULL,
                        `itemCount` INTEGER NOT NULL,
                        PRIMARY KEY(`uriString`)
                    )
                    """.trimIndent()
                )
            }
        }

        internal fun applyMigrationPolicy(
            builder: Builder<GyroDatabase>,
            migrations: List<Migration> = listOf(
                MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
            ),
            driver: SQLiteDriver = BundledSQLiteDriver(),
        ): Builder<GyroDatabase> = builder
            .setDriver(driver)
            .addMigrations(*migrations.toTypedArray())
            // Shipped builds (v1.0.0+) start at schema v3 and must migrate without dropping user tables.
            // Only pre-release schemas (v1..v2) and explicit downgrades may recreate destructively.
            .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1, 2)
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)

        fun create(context: Context): GyroDatabase =
            applyMigrationPolicy(
                Room.databaseBuilder(
                    context.applicationContext,
                    GyroDatabase::class.java,
                    DB_NAME
                )
            ).build()
    }
}
