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
import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSyncStateEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.database.entity.SkipProfileEntity
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceParamsCodec

@Database(
    entities = [
        PlaybackHistoryEntity::class,
        RemoteSourceEntity::class,
        FavoriteNodeEntity::class,
        MediaItemEntity::class,
        MediaSyncStateEntity::class,
        SkipProfileEntity::class,
    ],
    version = 15,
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
         * 远程来源协议特有字段收敛为单列 JSON（`paramsJson`），新增协议字段不再需要表结构迁移。
         * 逐行回填旧列值（kotlinx.serialization 保证转义正确），随后删除已收敛的列。
         * `customHeaders` 因敏感继续独立加密存储，不在收敛范围。
         */
        private val MIGRATION_10_11: Migration = Migration(10, 11) { connection ->
            connection.execSQL(
                "ALTER TABLE remote_sources ADD COLUMN paramsJson TEXT NOT NULL DEFAULT ''"
            )
            val select = connection.prepare(
                "SELECT id, type, share, basePath, domain, useTls, allowSelfSignedTls FROM remote_sources WHERE paramsJson = ''"
            )
            val update = connection.prepare("UPDATE remote_sources SET paramsJson = ? WHERE id = ?")
            try {
                while (select.step()) {
                    val params = when (select.getText(1)) {
                        // 列序：0=id, 1=type, 2=share, 3=basePath, 4=domain, 5=useTls, 6=allowSelfSignedTls
                        "WEBDAV" -> RemoteSourceParams.WebDav(
                            basePath = select.getText(3),
                            useTls = select.getLong(5) != 0L,
                            allowSelfSignedTls = select.getLong(6) != 0L,
                        )
                        else -> RemoteSourceParams.Smb(
                            share = select.getText(2),
                            domain = select.getText(4),
                        )
                    }
                    update.bindText(1, RemoteSourceParamsCodec.encode(params))
                    update.bindText(2, select.getText(0))
                    update.step()
                    update.reset()
                }
            } finally {
                select.close()
                update.close()
            }
            connection.execSQL("ALTER TABLE remote_sources DROP COLUMN share")
            connection.execSQL("ALTER TABLE remote_sources DROP COLUMN basePath")
            connection.execSQL("ALTER TABLE remote_sources DROP COLUMN domain")
            connection.execSQL("ALTER TABLE remote_sources DROP COLUMN useTls")
            connection.execSQL("ALTER TABLE remote_sources DROP COLUMN allowSelfSignedTls")
        }

        /**
         * 跳过片头/片尾的标定按作用域独立成表：旧的一对全局秒数留作默认值，标定记录则可按剧、
         * 按集分层，互不覆盖。区间以双端点存储，片头不必从 0 开始，片尾不必到结尾。
         */
        private val MIGRATION_11_12: Migration = Migration(11, 12) { connection ->
            connection.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `skip_profile` (
                    `scopeKey` TEXT NOT NULL,
                    `scopeLevel` TEXT NOT NULL,
                    `introStartMs` INTEGER,
                    `introEndMs` INTEGER,
                    `outroStartMs` INTEGER,
                    `outroEndMs` INTEGER,
                    `source` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`scopeKey`)
                )
                """.trimIndent()
            )
        }

        /**
         * 逐集标定被移除：文件夹就是唯一作用域，`scopeLevel` 列随之消失。
         * 该功能尚未发布，直接重建表最省事，不存在需要保留的单集记录。
         */
        private val MIGRATION_12_13: Migration = Migration(12, 13) { connection ->
            connection.execSQL("DROP TABLE IF EXISTS `skip_profile`")
            connection.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `skip_profile` (
                    `scopeKey` TEXT NOT NULL,
                    `introStartMs` INTEGER,
                    `introEndMs` INTEGER,
                    `outroStartMs` INTEGER,
                    `outroEndMs` INTEGER,
                    `source` TEXT NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`scopeKey`)
                )
                """.trimIndent()
            )
        }

        /** 媒体条目新增文件夹稳定标识。尚未发布，没有历史行需要回填。 */
        private val MIGRATION_13_14: Migration = Migration(13, 14) { connection ->
            connection.execSQL("ALTER TABLE media_item ADD COLUMN folderKey TEXT")
        }

        /** 历史记录新增单文件音轨与字幕轨选择。尚未发布，历史行按未设置（NULL）处理。 */
        private val MIGRATION_14_15: Migration = Migration(14, 15) { connection ->
            connection.execSQL("ALTER TABLE playback_history ADD COLUMN audioTrackId INTEGER")
            connection.execSQL("ALTER TABLE playback_history ADD COLUMN subtitleTrackId INTEGER")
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
                .addMigrations(
                    MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                    MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14,
                    MIGRATION_14_15,
                )
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
