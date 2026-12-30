package dev.gyro.core.data.backup

import android.net.Uri
import androidx.datastore.core.DataStore
import dev.gyro.core.data.repository.DefaultSettingsRepository
import dev.gyro.core.data.repository.DefaultSubtitleFontRepository
import dev.gyro.core.data.repository.EngineCoreInfoProvider
import dev.gyro.core.data.repository.MpvConfigRepository
import dev.gyro.core.data.repository.RemoteSourceRepository
import dev.gyro.core.data.repository.SubtitleFontRepository
import dev.gyro.core.database.dao.BackupDao
import dev.gyro.core.database.dao.FavoriteNodeDao
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.dao.RemoteSourceDao
import dev.gyro.core.database.dao.SkipProfileDao
import dev.gyro.core.database.entity.FavoriteNodeEntity
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.database.entity.RemoteSourceEntity
import dev.gyro.core.database.entity.SkipProfileEntity
import dev.gyro.core.model.BACKUP_SCHEMA_VERSION
import dev.gyro.core.model.BackupExportOptions
import dev.gyro.core.model.BackupFavoriteNodeRecord
import dev.gyro.core.model.BackupInvalidArchiveException
import dev.gyro.core.model.BackupInvalidPassphraseException
import dev.gyro.core.model.BackupManifest
import dev.gyro.core.model.BackupPassphraseRequiredException
import dev.gyro.core.model.BackupPayload
import dev.gyro.core.model.CUSTOM_SHADERS_DIR_NAME
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.EXTERNAL_SUBTITLES_DIR_NAME
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceParams
import dev.gyro.core.model.RemoteSourceParamsCodec
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.SUBTITLE_FONTS_DIR_NAME
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.ThemeMode
import dev.gyro.core.model.UserSettings
import dev.gyro.core.network.RemoteCredentialsCipher
import dev.gyro.core.network.webdav.WebDavClient
import dev.gyro.core.network.webdav.WebDavClientFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher as MockDispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BackupRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Test
    fun passphraseCipher_roundtripsAndRejectsWrongPassphrase() {
        val plain = "secret-payload-123".toByteArray(Charsets.UTF_8)
        val encrypted = BackupPassphraseCipher.encrypt(plain, "correct-horse")

        assertArrayEquals(plain, BackupPassphraseCipher.decrypt(encrypted, "correct-horse"))

        val wrongPass = runCatching {
            BackupPassphraseCipher.decrypt(encrypted, "wrong-pass")
        }.exceptionOrNull()
        assertTrue(wrongPass is BackupInvalidPassphraseException)

        val badHeader = runCatching {
            BackupPassphraseCipher.decrypt(ByteArray(40), "correct-horse")
        }.exceptionOrNull()
        assertTrue(badHeader is BackupInvalidArchiveException)
    }

    @Test
    fun archiveCodec_rejectsZipSlipPaths() {
        val manifest = BackupManifest(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            createdAtEpochMs = 1_000L,
        )
        val payload = BackupPayload(settings = UserSettings())
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(BackupArchiveCodec.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("payload.json"))
            zip.write(BackupArchiveCodec.json.encodeToString(BackupPayload.serializer(), payload).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("shaders/../../evil.glsl"))
            zip.write("bad".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("shaders/valid.glsl"))
            zip.write("//!HOOK MAIN".toByteArray())
            zip.closeEntry()
        }

        val decoded = BackupArchiveCodec.decode(out.toByteArray())
        assertEquals(setOf("valid.glsl"), decoded.shaders.keys)
    }

    @Test
    fun databaseStore_ordersFavoritesParentFirstAndBreaksCycles() {
        val store = createHarness().databaseStore
        val ordered = store.orderFavoritesParentFirst(
            listOf(
                BackupFavoriteNodeRecord("child", parentId = "folder", isFolder = false, title = "Ep 1", targetUri = "http://a", createdAtEpochMs = 2L),
                BackupFavoriteNodeRecord("folder", parentId = null, isFolder = true, title = "Anime", createdAtEpochMs = 1L),
                BackupFavoriteNodeRecord("cyc1", parentId = "cyc2", isFolder = true, title = "C1", createdAtEpochMs = 3L),
                BackupFavoriteNodeRecord("cyc2", parentId = "cyc1", isFolder = true, title = "C2", createdAtEpochMs = 4L),
            ),
        )

        assertEquals(4, ordered.size)
        val indexById = ordered.withIndex().associate { it.value.id to it.index }
        assertTrue(indexById.getValue("folder") < indexById.getValue("child"))
        assertNull(ordered.first { it.id == "cyc1" }.parentId)
    }

    @Test
    fun fullBackupAndRestore_roundtripsWithPassphraseAndPreservesSecrets() = runTest(testDispatcher) {
        val source = createHarness()
        seedSampleState(source)

        val (archiveBytes, manifest) = source.repo.createArchiveBytes(
            BackupExportOptions(passphrase = "backup-pass", includeFonts = true),
        )
        assertTrue(manifest.hasEncryptedSecrets)
        assertEquals(1, manifest.historyCount)
        assertEquals(1, manifest.remoteSourceCount)
        assertEquals(2, manifest.favoriteCount)
        assertEquals(1, manifest.skipProfileCount)
        assertEquals(1, manifest.shaderCount)
        assertEquals(1, manifest.fontCount)
        assertEquals(1, manifest.externalSubtitleCount)

        val inspection = source.repo.inspectBytes(archiveBytes)
        assertTrue(inspection.requiresPassphrase)

        // Restoring on a clean target device with a different Keystore cipher key
        val target = createHarness(cipherPrefix = "TARGET_")
        val wrongErr = runCatching {
            target.repo.restoreBytes(archiveBytes, passphrase = "wrong")
        }.exceptionOrNull()
        assertTrue(wrongErr is BackupInvalidPassphraseException)
        assertTrue(target.historyDao.getAllHistory().isEmpty())

        val needPassErr = runCatching {
            target.repo.restoreBytes(archiveBytes, passphrase = "")
        }.exceptionOrNull()
        assertTrue(needPassErr is BackupPassphraseRequiredException)

        val summary = target.repo.restoreBytes(archiveBytes, passphrase = "backup-pass")
        assertTrue(summary.restoredSecrets)
        assertFalse(summary.skippedSecretsDueToMissingPassphrase)
        assertEquals(1, summary.restoredShaders)
        assertEquals(1, summary.restoredFonts)
        assertEquals(1, summary.restoredExternalSubtitles)
        assertEquals(1, target.fontRepo.refreshCount)

        val restoredSettings = target.settingsRepo.settings.first()
        assertEquals(ThemeMode.DARK, restoredSettings.themeMode)
        assertEquals("os-secret-key", restoredSettings.onlineSubtitleSources[OnlineSubtitleSourceId.OPENSUBTITLES.key]?.apiKey)
        assertEquals("custom-secret-key", restoredSettings.customOnlineSubtitleSources.first().apiKey)
        assertEquals("profile=gpu-hq\n", target.mpvRepo.loadConfig())

        val restoredRemote = target.remoteDao.getAll().single()
        assertEquals("top-secret-pw", target.cipher.decrypt(restoredRemote.passwordCipher))
        assertEquals("X-Token: abc123", target.cipher.decryptPrefixed(restoredRemote.customHeaders))

        val restoredHistory = target.historyDao.getAllHistory().single()
        assertEquals("Authorization: Bearer tok", target.cipher.decryptPrefixed(restoredHistory.httpHeadersRaw))
        assertTrue(File(target.filesDir, "$CUSTOM_SHADERS_DIR_NAME/anime.glsl").isFile)
        assertTrue(File(target.filesDir, "$SUBTITLE_FONTS_DIR_NAME/font.ttf").isFile)
        assertTrue(File(target.filesDir, "$EXTERNAL_SUBTITLES_DIR_NAME/abcd1234.ass").isFile)
    }

    private suspend fun seedSampleState(source: Harness) {
        val cipher = source.cipher
        source.settingsRepo.updateSettings {
            UserSettings(
                themeMode = ThemeMode.DARK,
                onlineSubtitleSources = mapOf(
                    OnlineSubtitleSourceId.OPENSUBTITLES.key to OnlineSubtitleSourceConfig(
                        enabled = true,
                        apiKey = "os-secret-key",
                    ),
                ),
                customOnlineSubtitleSources = listOf(
                    CustomOnlineSubtitleSource(
                        id = "custom1",
                        name = "MySub",
                        searchUrlTemplate = "https://sub.example/{query}",
                        apiKey = "custom-secret-key",
                    ),
                ),
            )
        }
        source.mpvRepo.saveConfig("profile=gpu-hq\n")
        source.remoteDao.upsert(
            RemoteSourceEntity(
                id = "dav1",
                type = RemoteSourceType.WEBDAV.name,
                name = "NAS",
                host = "nas.local",
                port = 5006,
                paramsJson = RemoteSourceParamsCodec.encode(RemoteSourceParams.WebDav(basePath = "/dav", useTls = true)),
                username = "alice",
                passwordCipher = cipher.encrypt("top-secret-pw"),
                isAnonymous = false,
                customHeaders = cipher.encryptPrefixed("X-Token: abc123"),
                createdAtEpochMs = 100L,
            ),
        )
        source.historyDao.upsert(
            PlaybackHistoryEntity(
                uriString = "https://stream.example/ep1.mkv",
                positionMs = 42_000L,
                durationMs = 120_000L,
                updatedAt = 200L,
                title = "Ep 1",
                externalSubtitlesRaw = "abcd1234.ass\tChinese",
                httpHeadersRaw = cipher.encryptPrefixed("Authorization: Bearer tok"),
            ),
        )
        source.favoriteDao.upsert(
            FavoriteNodeEntity(id = "f1", parentId = null, isFolder = true, title = "Favs", createdAtEpochMs = 10L),
        )
        source.favoriteDao.upsert(
            FavoriteNodeEntity(id = "c1", parentId = "f1", isFolder = false, title = "Ep 1", targetUri = "https://stream.example/ep1.mkv", createdAtEpochMs = 20L),
        )
        source.skipDao.upsert(
            SkipProfileEntity(scopeKey = "series:1", introStartMs = 0L, introEndMs = 90_000L, outroStartMs = null, outroEndMs = null, source = "MANUAL", updatedAt = 50L),
        )
        File(source.filesDir, "$CUSTOM_SHADERS_DIR_NAME/anime.glsl").apply {
            parentFile?.mkdirs()
            writeText("//!HOOK MAIN\n")
        }
        File(source.filesDir, "$SUBTITLE_FONTS_DIR_NAME/font.ttf").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0, 1, 0, 0, 1, 2, 3))
        }
        File(source.filesDir, "$EXTERNAL_SUBTITLES_DIR_NAME/abcd1234.ass").apply {
            parentFile?.mkdirs()
            writeText("[Script Info]\n")
        }
    }

    @Test
    fun exportWithoutPassphrase_stripsSecretsAndOmitsFontsWhenDisabled() = runTest(testDispatcher) {
        val harness = createHarness()
        harness.settingsRepo.updateSettings {
            UserSettings(
                onlineSubtitleSources = mapOf(
                    OnlineSubtitleSourceId.ASSRT.key to OnlineSubtitleSourceConfig(enabled = true, apiKey = "secret-assrt"),
                ),
            )
        }
        harness.remoteDao.upsert(
            RemoteSourceEntity(
                id = "smb1",
                type = RemoteSourceType.SMB.name,
                name = "SMB",
                host = "192.168.1.2",
                port = 445,
                paramsJson = RemoteSourceParamsCodec.encode(RemoteSourceParams.Smb(share = "media")),
                username = "bob",
                passwordCipher = harness.cipher.encrypt("smb-pw"),
                isAnonymous = false,
                customHeaders = "",
                createdAtEpochMs = 1L,
            ),
        )
        File(harness.filesDir, "$SUBTITLE_FONTS_DIR_NAME/font.ttf").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }

        val (bytes, manifest) = harness.repo.createArchiveBytes(
            BackupExportOptions(passphrase = "", includeFonts = false),
        )
        assertFalse(manifest.hasEncryptedSecrets)
        assertEquals(0, manifest.fontCount)

        val decoded = BackupArchiveCodec.decode(bytes)
        assertNull(decoded.encryptedVault)
        assertEquals("", decoded.payload.settings.onlineSubtitleSources[OnlineSubtitleSourceId.ASSRT.key]?.apiKey)

        val target = createHarness(cipherPrefix = "T2_")
        val summary = target.repo.restoreBytes(bytes)
        assertFalse(summary.restoredSecrets)
        assertEquals("", target.remoteDao.getAll().single().passwordCipher)
        assertEquals(0, target.fontRepo.refreshCount)
    }

    @Test
    fun restoreEncryptedArchive_withSkipSecrets_restoresNonSecretData() = runTest(testDispatcher) {
        val source = createHarness()
        source.remoteDao.upsert(
            RemoteSourceEntity(
                id = "dav1",
                type = RemoteSourceType.WEBDAV.name,
                name = "NAS",
                host = "nas.local",
                port = 5006,
                paramsJson = RemoteSourceParamsCodec.encode(RemoteSourceParams.WebDav()),
                username = "alice",
                passwordCipher = source.cipher.encrypt("pw123"),
                isAnonymous = false,
                customHeaders = "",
                createdAtEpochMs = 1L,
            ),
        )
        val (bytes, _) = source.repo.createArchiveBytes(BackupExportOptions(passphrase = "secret"))

        val target = createHarness()
        val summary = target.repo.restoreBytes(bytes, passphrase = "", skipSecrets = true)
        assertFalse(summary.restoredSecrets)
        assertTrue(summary.skippedSecretsDueToMissingPassphrase)
        assertEquals("NAS", target.remoteDao.getAll().single().name)
        assertEquals("", target.remoteDao.getAll().single().passwordCipher)
    }

    @Test
    fun webDavBackupUploadListInspectAndRestore_roundtrips() = runTest(testDispatcher) {
        val server = MockWebServer()
        val storedFiles = linkedMapOf<String, ByteArray>()
        server.dispatcher = object : MockDispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when (request.method) {
                    "PROPFIND" -> dispatchPropfind(request, path, storedFiles)
                    "MKCOL" -> MockResponse().setResponseCode(201)
                    "PUT" -> {
                        storedFiles[path] = request.body.readByteArray()
                        MockResponse().setResponseCode(201)
                    }
                    "GET" -> {
                        val bytes = storedFiles[path] ?: return MockResponse().setResponseCode(404)
                        MockResponse().setResponseCode(200).setBody(okio.Buffer().write(bytes))
                    }
                    else -> MockResponse().setResponseCode(405)
                }
            }
        }
        server.start()
        try {
            val source = createHarness()
            source.settingsRepo.updateSettings { it.copy(themeMode = ThemeMode.DARK) }
            source.remoteDao.upsert(
                RemoteSourceEntity(
                    id = "dav-cloud",
                    type = RemoteSourceType.WEBDAV.name,
                    name = "CloudDAV",
                    host = server.hostName,
                    port = server.port,
                    paramsJson = RemoteSourceParamsCodec.encode(RemoteSourceParams.WebDav(basePath = "/dav")),
                    username = "",
                    passwordCipher = "",
                    isAnonymous = true,
                    customHeaders = "",
                    createdAtEpochMs = 1L,
                ),
            )

            val uploaded = source.repo.uploadBackupToWebDav(
                sourceId = "dav-cloud",
                remoteDirectory = "/GyroBackups",
                options = BackupExportOptions(passphrase = "cloud-secret", includeFonts = false),
            ).getOrThrow()

            val listed = source.repo.listWebDavBackups("dav-cloud", "/GyroBackups").getOrThrow()
            assertEquals(1, listed.size)
            assertEquals(uploaded.name, listed.first().name)

            val inspection = source.repo.inspectWebDavBackup("dav-cloud", uploaded.path).getOrThrow()
            assertTrue(inspection.requiresPassphrase)

            val summary = source.repo.restoreFromWebDav(
                sourceId = "dav-cloud",
                remotePath = uploaded.path,
                passphrase = "cloud-secret",
            ).getOrThrow()
            assertTrue(summary.restoredSecrets)
            assertEquals(ThemeMode.DARK, source.settingsRepo.settings.first().themeMode)
        } finally {
            server.shutdown()
        }
    }

    private fun dispatchPropfind(
        request: RecordedRequest,
        path: String,
        storedFiles: Map<String, ByteArray>,
    ): MockResponse {
        val depth = request.getHeader("Depth") ?: "0"
        if (depth == "0") {
            return if (path == "/dav/GyroBackups" && storedFiles.isEmpty()) {
                MockResponse().setResponseCode(404)
            } else {
                MockResponse().setResponseCode(207).setBody("<D:multistatus xmlns:D=\"DAV:\"/>")
            }
        }
        val itemsXml = storedFiles.entries.joinToString("\n") { (filePath, bytes) ->
            """
            <D:response>
              <D:href>$filePath</D:href>
              <D:propstat>
                <D:prop><D:resourcetype/><D:getcontentlength>${bytes.size}</D:getcontentlength></D:prop>
                <D:status>HTTP/1.1 200 OK</D:status>
              </D:propstat>
            </D:response>
            """.trimIndent()
        }
        val xml = """
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>$path</D:href>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                  <D:status>HTTP/1.1 200 OK</D:status>
                </D:propstat>
              </D:response>
              $itemsXml
            </D:multistatus>
        """.trimIndent()
        return MockResponse().setResponseCode(207).setBody(xml)
    }

    private data class Harness(
        val filesDir: File,
        val cipher: FakeCipher,
        val settingsRepo: DefaultSettingsRepository,
        val mpvRepo: FakeMpvConfigRepository,
        val fontRepo: FakeFontRepository,
        val historyDao: InMemoryHistoryDao,
        val remoteDao: InMemoryRemoteSourceDao,
        val favoriteDao: InMemoryFavoriteDao,
        val skipDao: InMemorySkipDao,
        val databaseStore: BackupDatabaseStore,
        val repo: DefaultBackupRepository,
    )

    private fun createHarness(cipherPrefix: String = "KEY_"): Harness {
        val filesDir = tempFolder.newFolder()
        val cipher = FakeCipher(cipherPrefix)
        val settingsRepo = DefaultSettingsRepository(InMemorySettingsDataStore())
        val mpvRepo = FakeMpvConfigRepository(filesDir)
        val fontRepo = FakeFontRepository()
        val historyDao = InMemoryHistoryDao()
        val remoteDao = InMemoryRemoteSourceDao()
        val favoriteDao = InMemoryFavoriteDao()
        val skipDao = InMemorySkipDao()
        val backupDao = InMemoryBackupDao(historyDao, remoteDao, favoriteDao, skipDao)
        val dbStore = BackupDatabaseStore(historyDao, remoteDao, favoriteDao, skipDao, backupDao, cipher)
        val fileStore = BackupFileStore(filesDir, mpvRepo, fontRepo, forTest = true)
        val repo = DefaultBackupRepository(
            settingsRepository = settingsRepo,
            remoteSourceRepository = InMemoryRemoteSourceRepository(remoteDao, cipher),
            webDavClientFactory = WebDavClientFactory(OkHttpClient()),
            webDavClient = WebDavClient(),
            databaseStore = dbStore,
            fileStore = fileStore,
            engineCoreInfoProvider = object : EngineCoreInfoProvider {
                override val engineCoreInfo = MutableStateFlow(dev.gyro.core.model.EngineCoreInfo())
                override val appVersionName = "1.0.5"
            },
            ioDispatcher = testDispatcher,
        )
        return Harness(filesDir, cipher, settingsRepo, mpvRepo, fontRepo, historyDao, remoteDao, favoriteDao, skipDao, dbStore, repo)
    }

    private class FakeCipher(private val prefix: String) : RemoteCredentialsCipher {
        override fun encrypt(plainText: String): String =
            if (plainText.isEmpty()) "" else "$prefix$plainText"

        override fun decrypt(cipherText: String): String =
            if (cipherText.startsWith(prefix)) cipherText.removePrefix(prefix) else ""
    }

    private class InMemorySettingsDataStore : DataStore<UserSettings> {
        private val flow = MutableStateFlow(UserSettings())
        override val data: Flow<UserSettings> = flow.asStateFlow()
        override suspend fun updateData(transform: suspend (t: UserSettings) -> UserSettings): UserSettings {
            val next = transform(flow.value)
            flow.value = next
            return next
        }
    }

    private class FakeMpvConfigRepository(private val filesDir: File) : MpvConfigRepository {
        private val file get() = File(filesDir, "mpv.conf")
        private val parsed = MutableStateFlow<Map<String, String>>(emptyMap())
        override val parsedOptions: Flow<Map<String, String>> = parsed.asStateFlow()
        override suspend fun loadConfig(): String = if (file.isFile) file.readText() else ""
        override suspend fun saveConfig(content: String) {
            file.parentFile?.mkdirs()
            file.writeText(content)
        }
        override suspend fun resetToDefault(): String {
            if (file.exists()) file.delete()
            return ""
        }
        override suspend fun getParsedOptions(): Map<String, String> = parsed.value
    }

    private class FakeFontRepository : SubtitleFontRepository {
        var refreshCount = 0
        override val fonts: Flow<List<SubtitleFont>> = MutableStateFlow(emptyList())
        override suspend fun importFonts(uris: List<Uri>) = SubtitleFontImportResult()
        override suspend fun scanFontFolder(treeUri: Uri) = SubtitleFontFolderScan()
        override suspend fun importFontsFromFolder(treeUri: Uri) = SubtitleFontImportResult()
        override suspend fun deleteFont(fileName: String) = false
        override suspend fun clearAllFonts() = 0
        override fun refresh() {
            refreshCount++
        }
    }

    private class InMemoryHistoryDao : PlaybackHistoryDao {
        val rows = linkedMapOf<String, PlaybackHistoryEntity>()
        override fun observeRecentHistory(limit: Int) = MutableStateFlow(rows.values.take(limit))
        override fun observeRecentNetworkHistory(limit: Int) =
            MutableStateFlow(
                rows.values
                    .filter { dev.gyro.core.model.PlaybackProgress.isNetworkStreamUri(it.uriString) }
                    .take(limit),
            )
        override fun observeAllHistory() = MutableStateFlow(rows.values.toList())
        override suspend fun getByUri(uriString: String) = rows.values.firstOrNull { it.uriString == uriString }
        override suspend fun getByIdentity(identity: String) = rows[identity]
        override suspend fun getAllHistory() = rows.values.toList()
        override suspend fun upsert(history: PlaybackHistoryEntity) { rows[history.identity] = history }
        override suspend fun upsertAll(histories: List<PlaybackHistoryEntity>) {
            histories.forEach { rows[it.identity] = it }
        }
        override suspend fun deleteByUri(uriString: String) {
            rows.values.removeAll { it.uriString == uriString }
        }
        override suspend fun deleteByIdentity(identity: String) { rows.remove(identity) }
        override suspend fun clearAll() { rows.clear() }
        override suspend fun clearAllExternalSubtitles() {}
        override suspend fun trimOldHistory(keepCount: Int) {}
    }

    private class InMemoryRemoteSourceDao : RemoteSourceDao {
        val rows = linkedMapOf<String, RemoteSourceEntity>()
        override fun observeAll() = MutableStateFlow(rows.values.toList())
        override suspend fun getAll() = rows.values.toList()
        override suspend fun getById(id: String) = rows[id]
        override suspend fun upsert(entity: RemoteSourceEntity) { rows[entity.id] = entity }
        override suspend fun deleteById(id: String) { rows.remove(id) }
    }

    private class InMemoryFavoriteDao : FavoriteNodeDao {
        val rows = linkedMapOf<String, FavoriteNodeEntity>()
        override suspend fun getById(id: String) = rows[id]
        override fun observeById(id: String) = MutableStateFlow(rows[id])
        override fun observeChildren(parentId: String?) = MutableStateFlow(rows.values.filter { it.parentId == parentId })
        override suspend fun getChildren(parentId: String?) = rows.values.filter { it.parentId == parentId }
        override fun observeAll() = MutableStateFlow(rows.values.toList())
        override fun observeFolders() = MutableStateFlow(
            rows.values.filter { it.isFolder }.sortedBy { it.createdAtEpochMs },
        )
        override suspend fun getAll() = rows.values.toList()
        override suspend fun findByUri(parentId: String?, targetUri: String) =
            rows.values.firstOrNull { it.parentId == parentId && it.targetUri == targetUri }
        override suspend fun findByIdentity(parentId: String?, identity: String) =
            rows.values.firstOrNull { it.parentId == parentId && it.identity == identity }
        override suspend fun upsert(entity: FavoriteNodeEntity) { rows[entity.id] = entity }
        override suspend fun upsertAll(entities: List<FavoriteNodeEntity>) { entities.forEach { rows[it.id] = it } }
        override suspend fun deleteById(id: String) { rows.remove(id) }
    }

    private class InMemorySkipDao : SkipProfileDao {
        val rows = linkedMapOf<String, SkipProfileEntity>()
        override suspend fun get(scopeKey: String) = rows[scopeKey]
        override suspend fun getAll(scopeKeys: List<String>) = scopeKeys.mapNotNull { rows[it] }
        override suspend fun getAllProfiles() = rows.values.toList()
        override suspend fun upsert(profile: SkipProfileEntity) { rows[profile.scopeKey] = profile }
        override suspend fun delete(scopeKey: String) { rows.remove(scopeKey) }
    }

    private class InMemoryBackupDao(
        private val historyDao: InMemoryHistoryDao,
        private val remoteDao: InMemoryRemoteSourceDao,
        private val favoriteDao: InMemoryFavoriteDao,
        private val skipDao: InMemorySkipDao,
    ) : BackupDao {
        override suspend fun deleteAllHistory() = historyDao.clearAll()
        override suspend fun deleteAllRemoteSources() = remoteDao.rows.clear()
        override suspend fun deleteAllFavorites() = favoriteDao.rows.clear()
        override suspend fun deleteAllSkipProfiles() = skipDao.rows.clear()
        override suspend fun upsertHistory(entries: List<PlaybackHistoryEntity>) = historyDao.upsertAll(entries)
        override suspend fun upsertRemoteSources(entries: List<RemoteSourceEntity>) {
            entries.forEach { remoteDao.rows[it.id] = it }
        }
        override suspend fun upsertFavorites(entries: List<FavoriteNodeEntity>) {
            entries.forEach { entry ->
                val parent = entry.parentId
                check(parent == null || favoriteDao.rows.containsKey(parent)) {
                    "Foreign key violation: missing parent $parent for ${entry.id}"
                }
                favoriteDao.rows[entry.id] = entry
            }
        }
        override suspend fun upsertSkipProfiles(entries: List<SkipProfileEntity>) {
            entries.forEach { skipDao.rows[it.scopeKey] = it }
        }
    }

    private class InMemoryRemoteSourceRepository(
        private val dao: InMemoryRemoteSourceDao,
        private val cipher: FakeCipher,
    ) : RemoteSourceRepository {
        override fun observeSources(): Flow<List<RemoteSource>> =
            dao.observeAll().map { emptyList() }
        override suspend fun getSource(id: String): RemoteSource? = dao.getById(id)?.let { entity ->
            RemoteSource(
                id = entity.id,
                type = RemoteSourceType.valueOf(entity.type),
                name = entity.name,
                host = entity.host,
                port = entity.port,
                username = entity.username,
                password = cipher.decrypt(entity.passwordCipher),
                isAnonymous = entity.isAnonymous,
            )
        }
        override suspend fun saveSource(source: RemoteSource, preserveExistingPassword: Boolean) = source
        override suspend fun deleteSource(id: String) { dao.deleteById(id) }
    }
}
