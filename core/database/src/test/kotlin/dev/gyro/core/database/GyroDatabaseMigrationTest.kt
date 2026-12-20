package dev.gyro.core.database

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.database.entity.DanmakuBindingEntity
import dev.gyro.core.database.entity.DownloadTaskEntity
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class GyroDatabaseMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val driver = AndroidSQLiteDriver()

    private fun seedSchemaFromJson(dbFile: File, version: Int) {
        val schemaFile = File("schemas/dev.gyro.core.database.GyroDatabase/$version.json")
        assertTrue("Missing exported schema file: ${schemaFile.path}", schemaFile.isFile)
        val root = JSONObject(schemaFile.readText(Charsets.UTF_8)).getJSONObject("database")
        val entities = root.getJSONArray("entities")
        val conn = driver.open(dbFile.absolutePath)
        try {
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val tableName = entity.getString("tableName")
                val createSql = entity.getString("createSql").replace("\${TABLE_NAME}", tableName)
                conn.execSQL(createSql)
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    val indexSql = indices.getJSONObject(j)
                        .getString("createSql")
                        .replace("\${TABLE_NAME}", tableName)
                    conn.execSQL(indexSql)
                }
            }
            val setupQueries = root.getJSONArray("setupQueries")
            for (i in 0 until setupQueries.length()) {
                conn.execSQL(setupQueries.getString(i))
            }
            conn.execSQL("PRAGMA user_version = $version")
        } finally {
            conn.close()
        }
    }

    private fun seedV3SampleRows(dbFile: File) {
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL(
                """
                INSERT INTO playback_history (
                    uriString, positionMs, durationMs, updatedAt, title,
                    videoWidth, videoHeight, isHdr, subtitleDelaySec, audioDelaySec,
                    audioTrackId, subtitleTrackId, httpHeadersRaw
                ) VALUES (
                    'content://media/external/video/42', 120000, 3600000, 1700000000000,
                    'Demo Movie', 1920, 1080, 1, 0.5, -0.2, 2, 4, '{}'
                )
                """.trimIndent()
            )
            conn.execSQL(
                """
                INSERT INTO remote_sources (
                    id, type, name, host, port, paramsJson, username,
                    passwordCipher, isAnonymous, customHeaders, createdAtEpochMs
                ) VALUES (
                    'nas-1', 'SMB', 'Home NAS', '192.168.1.10', 445, '{}', 'guest',
                    '', 1, '', 1700000000000
                )
                """.trimIndent()
            )
            conn.execSQL(
                """
                INSERT INTO favorite_nodes (
                    id, parentId, isFolder, title, targetUri, createdAtEpochMs
                ) VALUES (
                    'fav-1', NULL, 0, 'Demo Favorite', 'content://media/external/video/42', 1700000000000
                )
                """.trimIndent()
            )
        } finally {
            conn.close()
        }
    }

    private fun readUserVersion(dbFile: File): Int {
        val conn = driver.open(dbFile.absolutePath)
        return try {
            conn.prepare("PRAGMA user_version").use { stmt ->
                check(stmt.step())
                stmt.getLong(0).toInt()
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun migrate3To10_preservesHistoryRemoteSourcesFavoritesAndDownloads() = runTest {
        val dbFile = File(tempFolder.root, "gyro_v3_to_v10.db")
        seedSchemaFromJson(dbFile, version = 3)
        seedV3SampleRows(dbFile)

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            val history = db.playbackHistoryDao().getByUri("content://media/external/video/42")
            assertNotNull(history)
            assertEquals("Demo Movie", history!!.title)
            assertEquals(120000L, history.positionMs)
            assertNull(history.secondarySubtitleTrackId)
            assertNull(history.externalSubtitlesRaw)
            // v8 -> v9 backfilled identity from the legacy uriString primary key.
            assertEquals("content://media/external/video/42", history.identity)
            assertEquals(history, db.playbackHistoryDao().getByIdentity(history.identity))

            val remoteSources = db.remoteSourceDao().getAll()
            assertEquals(1, remoteSources.size)
            assertEquals("Home NAS", remoteSources.first().name)

            val favorites = db.favoriteNodeDao().getAll()
            assertEquals(1, favorites.size)
            assertEquals("Demo Favorite", favorites.first().title)
            // v9 -> v10 backfills favorite identity from its legacy targetUri.
            assertEquals("content://media/external/video/42", favorites.first().identity)

            // Verify new v4/v5 columns are writable after migration.
            db.playbackHistoryDao().upsert(
                history.copy(
                    secondarySubtitleTrackId = 7,
                    externalSubtitlesRaw = """[{"uri":"file:///sub.ass"}]""",
                )
            )
            val updated = db.playbackHistoryDao().getByUri("content://media/external/video/42")
            assertEquals(7, updated?.secondarySubtitleTrackId)
            assertEquals("""[{"uri":"file:///sub.ass"}]""", updated?.externalSubtitlesRaw)

            // Verify v6 danmaku_binding table is created and writable.
            db.danmakuBindingDao().upsert(
                DanmakuBindingEntity(
                    mediaUri = "content://media/external/video/42",
                    dandanAnimeId = 101L,
                    dandanAnimeTitle = "Frieren",
                    dandanEpisodeId = 10104L,
                    dandanEpisodeTitle = "EP04",
                    localXmlUri = null,
                    timeOffsetMs = -500L,
                    updatedAt = 1700000000000L,
                )
            )
            val binding = db.danmakuBindingDao().get("content://media/external/video/42")
            assertEquals(10104L, binding?.dandanEpisodeId)
            assertEquals(-500L, binding?.timeOffsetMs)

            // Verify v7+ download_tasks table and v8 columns are writable after migration.
            db.downloadTaskDao().upsert(
                DownloadTaskEntity(
                    id = "download-1",
                    sourceId = "nas-1",
                    sourceType = "WEBDAV",
                    path = "/Movies/Demo.mkv",
                    totalBytes = 1024L,
                    downloadedBytes = 512L,
                    status = "PAUSED",
                    localPath = null,
                    errorMessage = null,
                    etag = "\"etag-1\"",
                    lastModified = null,
                    createdAtMs = 1700000000000L,
                    updatedAtMs = 1700000001000L,
                    completedAtMs = null,
                )
            )
            val download = db.downloadTaskDao().getById("download-1")
            assertEquals(512L, download?.downloadedBytes)
            assertEquals("PAUSED", download?.status)

            // Verify v8 columns are readable and writable on both migrated and new rows.
            db.downloadTaskDao().upsert(
                download!!.copy(
                    displayName = "Demo",
                    requestHeadersJson = "{\"User-Agent\":\"Gyro\"}",
                    credentialHeadersCipher = "ENC_V1:cipher",
                )
            )
            val enriched = db.downloadTaskDao().getById("download-1")
            assertEquals("Demo", enriched?.displayName)
            assertEquals("{\"User-Agent\":\"Gyro\"}", enriched?.requestHeadersJson)
            assertEquals("ENC_V1:cipher", enriched?.credentialHeadersCipher)
        } finally {
            db.close()
        }

        assertEquals(10, readUserVersion(dbFile))
    }

    @Test
    fun upgradeFromShippedV3_withoutMigration_failsInsteadOfDroppingTables() = runTest {
        val dbFile = File(tempFolder.root, "missing_migration.db")
        seedSchemaFromJson(dbFile, version = 3)
        seedV3SampleRows(dbFile)

        val dbWithoutMigrations = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            migrations = emptyList(),
            driver = driver,
        ).build()

        try {
            dbWithoutMigrations.playbackHistoryDao().getAllHistory()
            fail("Expected Room to fail fast when a v3 -> v10 migration is missing")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("migration", ignoreCase = true))
        } finally {
            dbWithoutMigrations.close()
        }

        // Verify user data was NOT wiped when migration failed.
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.prepare("SELECT COUNT(*) FROM playback_history").use { stmt ->
                assertTrue(stmt.step())
                assertEquals(1L, stmt.getLong(0))
            }
        } finally {
            conn.close()
        }
    }

    @Test
    fun upgradeFromPreReleaseV1_recreatesDestructivelyToV10() = runTest {
        val dbFile = File(tempFolder.root, "prerelease_v1.db")
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL("CREATE TABLE legacy_table (id INTEGER PRIMARY KEY)")
            conn.execSQL("PRAGMA user_version = 1")
        } finally {
            conn.close()
        }

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            assertEquals(emptyList<Any>(), db.playbackHistoryDao().getAllHistory())
        } finally {
            db.close()
        }

        assertEquals(10, readUserVersion(dbFile))
    }

    @Test
    fun downgradeFromFutureV11_recreatesDestructivelyToV10() = runTest {
        val dbFile = File(tempFolder.root, "downgrade_v11.db")
        seedSchemaFromJson(dbFile, version = 5)
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL("PRAGMA user_version = 11")
        } finally {
            conn.close()
        }

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            assertEquals(emptyList<Any>(), db.playbackHistoryDao().getAllHistory())
        } finally {
            db.close()
        }

        assertEquals(10, readUserVersion(dbFile))
    }
}
