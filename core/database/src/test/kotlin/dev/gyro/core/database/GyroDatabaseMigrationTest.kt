package dev.gyro.core.database

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.gyro.core.database.entity.BrowserBookmarkEntity
import dev.gyro.core.database.entity.BrowserHistoryEntity
import dev.gyro.core.database.entity.DanmakuBindingEntity
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.database.entity.LocalPlaylistEntity
import kotlinx.coroutines.flow.first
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
    fun migrate3To13_preservesHistoryRemoteSourcesFavoritesAndDownloads() = runTest {
        val dbFile = File(tempFolder.root, "gyro_v3_to_v13.db")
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

            assertV11AndV12BrowserTablesWritable(db)
            assertV13LocalPlaylistTableWritable(db)
        } finally {
            db.close()
        }

        assertEquals(13, readUserVersion(dbFile))
    }

    private suspend fun assertV13LocalPlaylistTableWritable(db: GyroDatabase) {
        db.localPlaylistDao().replaceAll(
            listOf(
                LocalPlaylistEntity(
                    uriString = "content://media/external/file/10",
                    displayName = "demo.m3u",
                    folderName = "Movies",
                    sizeBytes = 256L,
                    dateModified = 1700000004000L,
                    itemCount = 3,
                )
            )
        )
        assertEquals(1, db.localPlaylistDao().observeAll().first().size)
    }

    private suspend fun assertV11AndV12BrowserTablesWritable(db: GyroDatabase) {
        db.browserHistoryDao().upsert(
            BrowserHistoryEntity(
                url = "https://example.com/watch",
                title = "Example Watch",
                host = "example.com",
                visitedAtMs = 1700000002000L,
            )
        )
        assertEquals(1, db.browserHistoryDao().observeAll().first().size)

        db.browserBookmarkDao().upsert(
            BrowserBookmarkEntity(
                url = "https://example.com/",
                title = "Example",
                host = "example.com",
                createdAtMs = 1700000003000L,
            )
        )
        assertEquals(1, db.browserBookmarkDao().observeAll().first().size)
    }

    @Test
    fun migrate11To12_createsBrowserBookmarksTableAndIndex() = runTest {
        val dbFile = File(tempFolder.root, "gyro_v11_to_v12.db")
        seedSchemaFromJson(dbFile, version = 11)
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL(
                """
                INSERT INTO browser_history (url, title, host, visitedAtMs)
                VALUES ('https://kept.example/', 'Kept Page', 'kept.example', 1700000000000)
                """.trimIndent()
            )
        } finally {
            conn.close()
        }

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            assertEquals(
                listOf("https://kept.example/"),
                db.browserHistoryDao().observeAll().first().map { it.url },
            )
            val bookmarkDao = db.browserBookmarkDao()
            bookmarkDao.upsert(
                BrowserBookmarkEntity(
                    url = "https://alpha.example/",
                    title = "Alpha",
                    host = "alpha.example",
                    createdAtMs = 1_000L,
                )
            )
            bookmarkDao.upsert(
                BrowserBookmarkEntity(
                    url = "https://beta.example/",
                    title = "Beta",
                    host = "beta.example",
                    createdAtMs = 2_000L,
                )
            )
            assertEquals(
                listOf("https://beta.example/", "https://alpha.example/"),
                bookmarkDao.observeAll().first().map { it.url },
            )
            assertTrue(bookmarkDao.observeIsBookmarked("https://alpha.example/").first())
            bookmarkDao.deleteByUrl("https://alpha.example/")
            assertEquals(1, bookmarkDao.observeAll().first().size)
        } finally {
            db.close()
        }

        assertEquals(13, readUserVersion(dbFile))
        val verifyConn = driver.open(dbFile.absolutePath)
        try {
            verifyConn.prepare(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_browser_bookmarks_createdAtMs'"
            ).use { stmt ->
                assertTrue("Expected index_browser_bookmarks_createdAtMs to exist", stmt.step())
            }
        } finally {
            verifyConn.close()
        }
    }

    @Test
    fun migrate12To13_createsLocalPlaylistTable() = runTest {
        val dbFile = File(tempFolder.root, "gyro_v12_to_v13.db")
        seedSchemaFromJson(dbFile, version = 12)

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            val dao = db.localPlaylistDao()
            assertEquals(emptyList<LocalPlaylistEntity>(), dao.observeAll().first())

            val older = LocalPlaylistEntity(
                uriString = "content://media/external/file/1",
                displayName = "older.m3u",
                folderName = "Download",
                sizeBytes = 128L,
                dateModified = 1_000L,
                itemCount = 2,
            )
            val newer = LocalPlaylistEntity(
                uriString = "content://media/external/file/2",
                displayName = "newer.m3u8",
                folderName = "Movies",
                sizeBytes = 512L,
                dateModified = 2_000L,
                itemCount = 5,
            )
            dao.replaceAll(listOf(older, newer))
            assertEquals(
                listOf(newer.uriString, older.uriString),
                dao.observeAll().first().map { it.uriString },
            )

            dao.deleteByUri(older.uriString)
            assertEquals(listOf(newer.uriString), dao.observeAll().first().map { it.uriString })

            dao.replaceAll(emptyList())
            assertEquals(emptyList<LocalPlaylistEntity>(), dao.observeAll().first())
        } finally {
            db.close()
        }

        assertEquals(13, readUserVersion(dbFile))
    }

    @Test
    fun migrate10To11_createsBrowserHistoryTableAndIndex() = runTest {
        val dbFile = File(tempFolder.root, "gyro_v10_to_v11.db")
        seedSchemaFromJson(dbFile, version = 10)
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL(
                """
                INSERT INTO playback_history (
                    uriString, positionMs, durationMs, updatedAt, title,
                    videoWidth, videoHeight, isHdr, subtitleDelaySec, audioDelaySec,
                    audioTrackId, subtitleTrackId, secondarySubtitleTrackId,
                    externalSubtitlesRaw, httpHeadersRaw, identity
                ) VALUES (
                    'content://media/external/video/99', 50000, 180000, 1700000000000,
                    'Kept Video', 1920, 1080, 0, NULL, NULL, NULL, NULL, NULL, NULL, '',
                    'content://media/external/video/99'
                )
                """.trimIndent()
            )
        } finally {
            conn.close()
        }

        val db = GyroDatabase.applyMigrationPolicy(
            Room.databaseBuilder(context, GyroDatabase::class.java, dbFile.absolutePath),
            driver = driver,
        ).build()
        try {
            // Existing playback_history row survives v10 -> v11 untouched.
            assertEquals("Kept Video", db.playbackHistoryDao().getByUri("content://media/external/video/99")?.title)

            val browserDao = db.browserHistoryDao()
            browserDao.upsert(
                BrowserHistoryEntity(
                    url = "https://alpha.example/video",
                    title = "Alpha Clip",
                    host = "alpha.example",
                    visitedAtMs = 1_000L,
                )
            )
            browserDao.upsert(
                BrowserHistoryEntity(
                    url = "https://beta.example/guide?p=100%",
                    title = "Beta 100% Guide",
                    host = "beta.example",
                    visitedAtMs = 2_000L,
                )
            )
            assertEquals(
                listOf("https://beta.example/guide?p=100%", "https://alpha.example/video"),
                browserDao.observeAll().first().map { it.url },
            )
            assertEquals(
                listOf("https://beta.example/guide?p=100%"),
                browserDao.search("100\\%").first().map { it.url },
            )
            assertEquals(
                listOf("https://alpha.example/video"),
                browserDao.search("alpha.example").first().map { it.url },
            )
            browserDao.deleteByUrl("https://alpha.example/video")
            assertEquals(1, browserDao.observeAll().first().size)
            browserDao.clearAll()
            assertEquals(emptyList<BrowserHistoryEntity>(), browserDao.observeAll().first())
        } finally {
            db.close()
        }

        assertEquals(13, readUserVersion(dbFile))
        val verifyConn = driver.open(dbFile.absolutePath)
        try {
            verifyConn.prepare(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_browser_history_visitedAtMs'"
            ).use { stmt ->
                assertTrue("Expected index_browser_history_visitedAtMs to exist", stmt.step())
            }
        } finally {
            verifyConn.close()
        }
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
            fail("Expected Room to fail fast when a v3 -> v12 migration is missing")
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
    fun upgradeFromPreReleaseV1_recreatesDestructivelyToV13() = runTest {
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

        assertEquals(13, readUserVersion(dbFile))
    }

    @Test
    fun downgradeFromFutureV14_recreatesDestructivelyToV13() = runTest {
        val dbFile = File(tempFolder.root, "downgrade_v14.db")
        seedSchemaFromJson(dbFile, version = 5)
        val conn = driver.open(dbFile.absolutePath)
        try {
            conn.execSQL("PRAGMA user_version = 14")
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

        assertEquals(13, readUserVersion(dbFile))
    }
}
