package dev.gyro.core.data.repository

import dev.gyro.core.data.download.DownloadRangeReader
import dev.gyro.core.data.download.DownloadRangeReaderFactory
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.model.UserSettings
import dev.gyro.core.testing.util.TestNetworkMonitor
import io.mockk.every
import io.mockk.mockk
import dev.gyro.core.data.download.HlsDownloadEngine
import dev.gyro.core.data.download.RangeReaderSnapshot
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.network.RemoteCredentialsCipher
import dev.gyro.core.testing.fakes.FakeContext
import dev.gyro.core.testing.time.FakeGyroClock
import java.io.File
import okhttp3.OkHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefaultDownloadRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dao: FakeDownloadTaskDao
    private lateinit var filesDir: File
    private lateinit var factory: FakeRangeReaderFactory
    private lateinit var hlsEngine: HlsDownloadEngine
    private lateinit var cipher: FakeRemoteCredentialsCipher
    private lateinit var settingsFlow: MutableStateFlow<UserSettings>
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var networkMonitor: TestNetworkMonitor
    private lateinit var repository: DefaultDownloadRepository
    private var launchCount = 0

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("files")
        dao = FakeDownloadTaskDao()
        factory = FakeRangeReaderFactory()
        hlsEngine = HlsDownloadEngine(OkHttpClient.Builder().build(), Dispatchers.IO)
        cipher = FakeRemoteCredentialsCipher()
        settingsFlow = MutableStateFlow(UserSettings())
        settingsRepository = mockk(relaxed = true) {
            every { settings } returns settingsFlow
            every { currentSettings } answers { settingsFlow.value }
        }
        networkMonitor = TestNetworkMonitor()
        launchCount = 0
        repository = DefaultDownloadRepository(
            dao = dao,
            readerFactory = factory,
            hlsEngine = hlsEngine,
            serviceLauncher = DownloadServiceLauncher { launchCount++ },
            credentialsCipher = cipher,
            settingsRepository = settingsRepository,
            networkMonitor = networkMonitor,
            context = FakeContext(filesDir),
            clock = FakeGyroClock(),
            ioDispatcher = Dispatchers.IO,
        )
    }

    private fun partFile(taskId: String, name: String = "movie.bin"): File =
        File(File(File(filesDir, "offline_downloads"), taskId), "$name.part")

    private fun seedPartial(taskId: String, bytes: ByteArray, version: String? = null) {
        val file = partFile(taskId)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        dao.rows.value = dao.rows.value.map {
            if (it.id == taskId) {
                it.copy(
                    status = DownloadStatus.PAUSED.name,
                    downloadedBytes = bytes.size.toLong(),
                    etag = version,
                )
            } else {
                it
            }
        }
    }

    @Test
    fun enqueue_thenRunPending_downloadsFileAndMarksCompleted() = runBlocking {
        val body = "hello download".toByteArray()
        factory.content = body
        factory.version = "v1"

        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", body.size.toLong())
        assertEquals(DownloadStatus.QUEUED, queued.status)
        assertEquals(1, launchCount)

        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(body.size.toLong(), done.downloadedBytes)
        assertEquals(body.size.toLong(), done.totalBytes)
        assertNotNull(done.localPath)
        assertArrayEquals(body, File(done.localPath!!).readBytes())
        assertFalse(partFile(queued.id).exists())
        assertEquals(1, factory.openCalls)
        assertEquals(listOf(0L to body.size.toLong()), factory.ranges)
    }

    @Test
    fun resume_startsAtPartialOffsetAndCompletes() = runBlocking {
        val full = ByteArray(10) { it.toByte() }
        factory.content = full
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", full.size.toLong())
        seedPartial(queued.id, full.copyOfRange(0, 4))

        repository.resume(queued.id)
        repository.runPending()

        assertEquals(4L to 6L, factory.ranges.single())
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(full, File(done.localPath!!).readBytes())
    }

    @Test
    fun resume_whenRevisionChanges_restartsFromZero() = runBlocking {
        val oldPrefix = "ijkl".toByteArray()
        val newBody = "new file content".toByteArray()
        factory.content = newBody
        factory.version = "v2"
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 16L)
        seedPartial(queued.id, oldPrefix, version = "v1")

        repository.resume(queued.id)
        repository.runPending()

        assertEquals(0L to newBody.size.toLong(), factory.ranges.single())
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(newBody, File(done.localPath!!).readBytes())
    }

    @Test
    fun readFailure_marksFailed_andResumeRetriesToCompletion() = runBlocking {
        val body = "retry succeeds".toByteArray()
        factory.content = body
        factory.failWith = java.io.IOException("HTTP 500")
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", body.size.toLong())
        repository.runPending()

        val failed = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.FAILED, failed.status)
        assertTrue(failed.errorMessage.orEmpty().contains("HTTP 500"))
        assertEquals(1, launchCount)

        factory.failWith = null
        repository.resume(queued.id)
        assertEquals(2, launchCount)
        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(body, File(done.localPath!!).readBytes())
        // 1 initial + 3 transient HTTP 500 retries + 1 manual resume attempt.
        assertEquals(5, factory.openCalls)
    }

    @Test
    fun enqueue_sameRemoteTwice_returnsExistingWithoutAnotherLaunch() = runBlocking {
        val first = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 100L)
        val second = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 100L)
        assertEquals(first.id, second.id)
        assertEquals(1, launchCount)
        assertEquals(1, dao.rows.value.size)
    }

    @Test
    fun recoverInterrupted_requeuesDownloadingTaskAndSchedules() = runBlocking {
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 100L)
        dao.rows.value = dao.rows.value.map { it.copy(status = DownloadStatus.DOWNLOADING.name) }

        val recovered = repository.recoverInterrupted()

        assertEquals(1, recovered)
        assertEquals(DownloadStatus.QUEUED.name, dao.rows.value.single().status)
        assertEquals(2, launchCount)
    }

    @Test
    fun requeueInterrupted_requeuesWithoutSchedulingAnotherRunner() = runBlocking {
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 100L)
        dao.rows.value = dao.rows.value.map { it.copy(status = DownloadStatus.DOWNLOADING.name) }

        val recovered = repository.requeueInterrupted()

        assertEquals(1, recovered)
        assertEquals(DownloadStatus.QUEUED.name, dao.rows.value.single().status)
        assertEquals(1, launchCount)
    }

    @Test
    fun remove_deletesRowAndTaskDirectory() = runBlocking {
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", 100L)
        val dir = File(filesDir, "offline_downloads/" + queued.id)
        seedPartial(queued.id, "partial".toByteArray())

        repository.remove(queued.id)

        assertNull(repository.getTask(queued.id))
        assertFalse(dir.exists())
    }

    @Test
    fun enqueue_supportsSmbSourcesThroughTheSameRangeReaderPath() = runBlocking {
        val body = "smb bytes".toByteArray()
        factory.content = body
        val queued = repository.enqueue("src-smb", RemoteSourceType.SMB, "/Movies/movie.bin", body.size.toLong())
        repository.runPending()
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(body, File(done.localPath!!).readBytes())
    }

    @Test
    fun pause_cancelsInFlightTransfer_andResumeContinuesFromPartialFile() = runBlocking {
        val full = ByteArray(256 * 1024) { (it % 251).toByte() }
        factory.content = full
        factory.chunkSize = 4096
        factory.chunkDelayMs = 20
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", full.size.toLong())
        val runner = launch(Dispatchers.Default) { repository.runPending() }

        withTimeout(5_000) {
            while (partFile(queued.id).let { !it.exists() || it.length() == 0L }) {
                delay(10)
            }
        }
        repository.pause(queued.id)
        withTimeout(5_000) { runner.join() }

        val paused = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.PAUSED, paused.status)
        val offset = partFile(queued.id).length()
        assertTrue(offset > 0L && offset < full.size.toLong())

        factory.chunkDelayMs = 0
        factory.ranges.clear()
        repository.resume(queued.id)
        repository.runPending()

        assertEquals(offset to (full.size - offset), factory.ranges.single())
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(full, File(done.localPath!!).readBytes())
    }

    @Test
    fun enqueueUrl_storesPlainAndEncryptedHeadersSeparately_andDownloads() = runBlocking {
        val body = "m3u entry bytes".toByteArray()
        factory.content = body
        val queued = repository.enqueueUrl(
            url = "https://example.test/video.mp4",
            displayName = "Demo Entry",
            totalBytes = body.size.toLong(),
            headers = mapOf(
                "User-Agent" to "GyroTest/1.0",
                "Referer" to "https://example.test/list.m3u",
                "Cookie" to "session=secret",
                "Authorization" to "Bearer token",
            ),
        )

        assertEquals(DownloadSourceKind.HTTP_URL, queued.sourceKind)
        assertEquals("Demo Entry", queued.fileName)
        val row = dao.rows.value.single()
        assertTrue(row.requestHeadersJson.orEmpty().contains("User-Agent"))
        assertTrue(row.requestHeadersJson.orEmpty().contains("Referer"))
        assertFalse(row.requestHeadersJson.orEmpty().contains("secret"))
        assertFalse(row.requestHeadersJson.orEmpty().contains("Bearer"))
        assertNotNull(row.credentialHeadersCipher)
        assertFalse(row.credentialHeadersCipher.orEmpty().contains("secret"))
        assertTrue(cipher.decryptPrefixed(row.credentialHeadersCipher!!).contains("session=secret"))

        repository.runPending()

        assertEquals(1, factory.urlOpenCalls)
        assertEquals("GyroTest/1.0", factory.lastUrlHeaders["User-Agent"])
        assertEquals("session=secret", factory.lastUrlHeaders["Cookie"])
        assertEquals("Bearer token", factory.lastUrlHeaders["Authorization"])
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(body, File(done.localPath!!).readBytes())
    }

    @Test
    fun enqueueUrl_usesHeaderHintsForFileNameAndDisplayName() = runBlocking {
        val body = "video bytes".toByteArray()
        factory.content = body
        factory.suggestedFileName = "电影.mkv"
        factory.suggestedExtension = "mkv"
        val queued = repository.enqueueUrl(
            url = "https://example.test/?fid=abc&sign=xyz",
            displayName = "",
            totalBytes = body.size.toLong(),
        )
        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals("电影.mkv", done.fileName)
        assertTrue(done.localPath!!.endsWith("电影.mkv"))
        assertArrayEquals(body, File(done.localPath!!).readBytes())
    }

    @Test
    fun enqueueUrl_withoutHeaderName_usesContentTypeExtensionAndGenericName() = runBlocking {
        val body = "video bytes".toByteArray()
        factory.content = body
        factory.suggestedExtension = "mp4"
        val queued = repository.enqueueUrl(
            url = "https://example.test/?fid=abc&sign=xyz",
            displayName = "",
            totalBytes = body.size.toLong(),
        )
        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals("video.mp4", done.fileName)
        assertTrue(done.localPath!!.endsWith("video.mp4"))
    }

    @Test
    fun enqueueUrl_withoutHeaderHints_sniffsExtensionFromFileMagic() = runBlocking {
        val body = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray() + ByteArray(32)
        factory.content = body
        val queued = repository.enqueueUrl(
            url = "https://example.test/?fid=abc",
            displayName = "",
            totalBytes = body.size.toLong(),
        )
        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals("video.mp4", done.fileName)
        assertTrue(done.localPath!!.endsWith("video.mp4"))
    }

    @Test
    fun findCompletedLocalPath_returnsFileOnlyWhenCompletedAndExists() = runBlocking {
        val taskDir = File(filesDir, "offline_downloads/task-offline").apply { mkdirs() }
        val localFile = File(taskDir, "ep1.mkv").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        dao.rows.value = listOf(
            DownloadTaskEntity(
                id = "task-offline",
                sourceId = "nas-1",
                sourceType = DownloadSourceKind.WEBDAV.name,
                path = "/anime/ep1.mkv",
                totalBytes = 4L,
                downloadedBytes = 4L,
                status = DownloadStatus.COMPLETED.name,
                localPath = localFile.absolutePath,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1L,
                updatedAtMs = 2L,
                completedAtMs = 2L,
            ),
            DownloadTaskEntity(
                id = "task-direct",
                sourceId = "",
                sourceType = DownloadSourceKind.HTTP_URL.name,
                path = "https://example.test/ep2.mp4",
                totalBytes = 4L,
                downloadedBytes = 4L,
                status = DownloadStatus.COMPLETED.name,
                localPath = localFile.absolutePath,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1L,
                updatedAtMs = 2L,
                completedAtMs = 2L,
            ),
        )

        val remoteUri = dev.gyro.core.model.RemoteUri.build(RemoteSourceType.WEBDAV, "nas-1", "/anime/ep1.mkv")
        assertEquals(localFile.absolutePath, repository.findCompletedLocalPath(remoteUri))
        assertEquals(localFile.absolutePath, repository.findCompletedLocalPath("https://example.test/ep2.mp4"))

        // Missing file returns null.
        localFile.delete()
        assertNull(repository.findCompletedLocalPath(remoteUri))
    }

    @Test
    fun recoverInterrupted_repairsExtensionlessCompletedFile() = runBlocking {
        val taskDir = File(filesDir, "offline_downloads/task-1").apply { mkdirs() }
        val legacy = File(taskDir, "download")
        legacy.writeBytes(byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray() + ByteArray(32))
        dao.rows.value = listOf(
            DownloadTaskEntity(
                id = "task-1",
                sourceId = "",
                sourceType = DownloadSourceKind.HTTP_URL.name,
                path = "https://example.test/?fid=abc",
                totalBytes = legacy.length(),
                downloadedBytes = legacy.length(),
                status = DownloadStatus.COMPLETED.name,
                localPath = legacy.absolutePath,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1000L,
                updatedAtMs = 1000L,
                completedAtMs = 1000L,
                displayName = "?fid=abc&sign=xyz",
            )
        )

        repository.recoverInterrupted()

        val repaired = dao.rows.value.single()
        val renamed = File(taskDir, "download.mp4")
        assertTrue(renamed.exists())
        assertFalse(legacy.exists())
        assertEquals(renamed.absolutePath, repaired.localPath)
        assertEquals("download.mp4", repaired.displayName)
    }

    @Test
    fun recoverAndRequeueInterrupted_pausesTasksWhenAutoResumeDisabled() = runBlocking {
        dao.rows.value = listOf(
            DownloadTaskEntity(
                id = "task-downloading",
                sourceId = "",
                sourceType = DownloadSourceKind.HTTP_URL.name,
                path = "https://example.test/video.mp4",
                totalBytes = 1000L,
                downloadedBytes = 200L,
                status = DownloadStatus.DOWNLOADING.name,
                localPath = null,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1000L,
                updatedAtMs = 1000L,
                completedAtMs = null,
                displayName = "video.mp4",
            )
        )
        settingsFlow.value = UserSettings(downloadAutoResume = false)

        assertEquals(0, repository.recoverInterrupted())
        assertEquals(DownloadStatus.PAUSED.name, dao.rows.value.single().status)
        assertEquals(0, launchCount)

        dao.rows.value = dao.rows.value.map { it.copy(status = DownloadStatus.DOWNLOADING.name) }
        assertEquals(0, repository.requeueInterrupted())
        assertEquals(DownloadStatus.PAUSED.name, dao.rows.value.single().status)
    }

    @Test
    fun enqueueHlsUrl_keepsCanonicalPlaylistPathAndSavesVariantSidecar() = runBlocking {
        val masterUrl = "https://cdn.example.test/video/master.m3u8?token=abc"
        val variantUrl = "https://cdn.example.test/video/1080p/index.m3u8"
        val task = repository.enqueueHlsUrl(
            url = masterUrl,
            variantUrl = variantUrl,
            displayName = "Demo HLS",
            estimatedBytes = 123_456L,
            headers = mapOf("Referer" to "https://example.test/"),
        )

        assertEquals(masterUrl, task.path)
        assertEquals(123_456L, task.totalBytes)
        val taskDir = File(File(filesDir, "offline_downloads"), task.id)
        assertEquals(variantUrl, hlsEngine.readSelectedVariant(taskDir))
        assertEquals(1, launchCount)
    }

    @Test
    fun enqueueHlsUrl_acceptsM3uAndExtensionlessHttpUrls() = runBlocking {
        val m3uUrl = "https://cdn.example.test/video/playlist.m3u?token=1"
        val m3uTask = repository.enqueueHlsUrl(
            url = m3uUrl,
            variantUrl = null,
            displayName = "M3U HLS",
            estimatedBytes = 10_000L,
        )
        val m3uTaskDir = File(File(filesDir, "offline_downloads"), m3uTask.id)
        assertEquals(m3uUrl, m3uTask.path)
        assertTrue(File(m3uTaskDir, "hls").isDirectory)

        val extensionlessUrl = "https://cdn.example.test/api/stream?id=42"
        val extTask = repository.enqueueHlsUrl(
            url = extensionlessUrl,
            variantUrl = "https://cdn.example.test/api/stream?id=42&q=1080p",
            displayName = "Extless HLS",
            estimatedBytes = 20_000L,
        )
        val extTaskDir = File(File(filesDir, "offline_downloads"), extTask.id)
        assertEquals(extensionlessUrl, extTask.path)
        assertEquals(
            "https://cdn.example.test/api/stream?id=42&q=1080p",
            hlsEngine.readSelectedVariant(extTaskDir),
        )
    }

    @Test
    fun enqueueHlsUrl_rejectsNonHttpScheme() = runBlocking {
        val result = runCatching {
            repository.enqueueHlsUrl(
                url = "file:///sdcard/master.m3u8",
                variantUrl = null,
                displayName = "Local",
                estimatedBytes = 100L,
            )
        }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun exportToPublicDownloads_rejectsMultiFileHlsManifest() = runBlocking {
        val taskDir = File(File(filesDir, "offline_downloads"), "hls-task").apply { mkdirs() }
        val manifestFile = File(taskDir, "index.m3u8").apply { writeText("#EXTM3U\n#EXT-X-ENDLIST\n") }
        dao.upsert(
            DownloadTaskEntity(
                id = "hls-task",
                sourceId = "",
                sourceType = DownloadSourceKind.HTTP_URL.name,
                path = "https://cdn.example.test/fmp4/master.m3u8",
                totalBytes = manifestFile.length(),
                downloadedBytes = manifestFile.length(),
                status = DownloadStatus.COMPLETED.name,
                localPath = manifestFile.absolutePath,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1L,
                updatedAtMs = 1L,
                completedAtMs = 1L,
                displayName = "FMP4 Movie",
            ),
        )

        val result = repository.exportToPublicDownloads("hls-task")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("Multi-file HLS") == true)
    }

    @Test
    fun enqueueHlsUrl_replaceExistingDeletesOldCompletedTaskAndQueuesNewVariant() = runBlocking {
        val masterUrl = "https://cdn.example.test/video/master.m3u8"
        val oldDir = File(File(filesDir, "offline_downloads"), "old-hls").apply { mkdirs() }
        val oldFile = File(oldDir, "old.ts").apply { writeText("old-data") }
        dao.upsert(
            DownloadTaskEntity(
                id = "old-hls",
                sourceId = "",
                sourceType = DownloadSourceKind.HTTP_URL.name,
                path = masterUrl,
                totalBytes = oldFile.length(),
                downloadedBytes = oldFile.length(),
                status = DownloadStatus.COMPLETED.name,
                localPath = oldFile.absolutePath,
                errorMessage = null,
                etag = null,
                lastModified = null,
                createdAtMs = 1L,
                updatedAtMs = 1L,
                completedAtMs = 1L,
                displayName = "Demo HLS",
            ),
        )

        val newVariant = "https://cdn.example.test/video/720p/index.m3u8"
        val replaced = repository.enqueueHlsUrl(
            url = masterUrl,
            variantUrl = newVariant,
            displayName = "Demo HLS",
            estimatedBytes = 50_000L,
            replaceExisting = true,
        )

        assertFalse(oldFile.exists())
        assertNull(dao.getById("old-hls"))
        assertEquals(DownloadStatus.QUEUED, replaced.status)
        assertEquals(masterUrl, replaced.path)
        assertEquals(newVariant, hlsEngine.readSelectedVariant(File(File(filesDir, "offline_downloads"), replaced.id)))
    }

    @Test
    fun runPending_executesUpToThreeTasksConcurrentlyAndRespectsLimit() = runBlocking {
        val current = java.util.concurrent.atomic.AtomicInteger(0)
        val peak = java.util.concurrent.atomic.AtomicInteger(0)
        val payload = ByteArray(1024) { (it % 127).toByte() }
        val concurrentFactory = object : DownloadRangeReaderFactory {
            override suspend fun open(sourceId: String, path: String): DownloadRangeReader = reader()
            override suspend fun openUrl(url: String, headers: Map<String, String>): DownloadRangeReader = reader()
            private fun reader() = object : DownloadRangeReader {
                override suspend fun snapshot() = RangeReaderSnapshot(totalBytes = payload.size.toLong())
                override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
                    val active = current.incrementAndGet()
                    peak.accumulateAndGet(active, ::maxOf)
                    try {
                        delay(120)
                        emit(payload.copyOfRange(offset.toInt(), (offset + minOf(length, payload.size - offset)).toInt()))
                    } finally {
                        current.decrementAndGet()
                    }
                }
            }
        }
        val repo = DefaultDownloadRepository(
            dao = dao,
            readerFactory = concurrentFactory,
            hlsEngine = hlsEngine,
            serviceLauncher = DownloadServiceLauncher { },
            credentialsCipher = cipher,
            settingsRepository = settingsRepository,
            networkMonitor = networkMonitor,
            context = FakeContext(filesDir),
            clock = FakeGyroClock(),
            ioDispatcher = Dispatchers.IO,
        )
        val tasks = (1..5).map { idx ->
            repo.enqueue("src-$idx", RemoteSourceType.WEBDAV, "/Movies/video_$idx.bin", payload.size.toLong())
        }

        repo.runPending()

        assertEquals(3, peak.get())
        tasks.forEach { task ->
            val done = repo.getTask(task.id)!!
            assertEquals(DownloadStatus.COMPLETED, done.status)
            assertArrayEquals(payload, File(done.localPath!!).readBytes())
        }
    }

    @Test
    fun wifiOnlyOnMeteredNetwork_keepsTaskQueued() = runBlocking {
        settingsFlow.value = UserSettings(downloadWifiOnly = true)
        networkMonitor.setMetered(true)
        factory.content = ByteArray(1024) { 1 }
        val task = repository.enqueue("src", RemoteSourceType.WEBDAV, "/Movies/a.bin", 1024L)

        repository.runPending()

        val after = repository.getTask(task.id)!!
        assertEquals(DownloadStatus.QUEUED, after.status)
        assertEquals(0, factory.openCalls)
    }

    @Test
    fun insufficientStorage_failsBeforeTransferring() = runBlocking {
        factory.content = ByteArray(4096) { 2 }
        repository.availableBytesOverride = { 1024L }
        repository.freeSpaceMarginBytes = 0L
        val task = repository.enqueue("src", RemoteSourceType.WEBDAV, "/Movies/big.bin", 4096L)

        repository.runPending()

        val after = repository.getTask(task.id)!!
        assertEquals(DownloadStatus.FAILED, after.status)
        assertTrue(after.errorMessage.orEmpty().contains("Insufficient storage"))
    }

    @Test
    fun transientIoError_retriesAndCompletes() = runBlocking {
        val payload = ByteArray(2048) { (it % 127).toByte() }
        factory.content = payload
        var failuresLeft = 2
        val retryingFactory = object : DownloadRangeReaderFactory {
            override suspend fun open(sourceId: String, path: String): DownloadRangeReader =
                object : DownloadRangeReader {
                    override suspend fun snapshot() = RangeReaderSnapshot(
                        totalBytes = payload.size.toLong(),
                        version = "v1",
                    )

                    override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
                        if (failuresLeft > 0) {
                            failuresLeft--
                            throw java.io.IOException("Connection reset")
                        }
                        emit(payload.copyOfRange(offset.toInt(), (offset + length).toInt()))
                    }
                }

            override suspend fun openUrl(url: String, headers: Map<String, String>) =
                open("", url)
        }
        val repo = DefaultDownloadRepository(
            dao = dao,
            readerFactory = retryingFactory,
            hlsEngine = hlsEngine,
            serviceLauncher = DownloadServiceLauncher { },
            credentialsCipher = cipher,
            settingsRepository = settingsRepository,
            networkMonitor = TestNetworkMonitor(),
            context = FakeContext(filesDir),
            clock = FakeGyroClock(),
            ioDispatcher = Dispatchers.IO,
        )
        val task = repo.enqueue("src", RemoteSourceType.WEBDAV, "/Movies/flaky.bin", payload.size.toLong())

        repo.runPending()

        val done = repo.getTask(task.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(0, failuresLeft)
        assertArrayEquals(payload, File(done.localPath!!).readBytes())
    }
}

private class FakeRangeReaderFactory : DownloadRangeReaderFactory {
    var content: ByteArray = ByteArray(0)
    var version: String? = null
    var suggestedFileName: String? = null
    var suggestedExtension: String? = null
    var failWith: Throwable? = null
    var chunkSize: Int = 64 * 1024
    var chunkDelayMs: Long = 0
    var openCalls: Int = 0
    var urlOpenCalls: Int = 0
    var lastUrlHeaders: Map<String, String> = emptyMap()
    val ranges = mutableListOf<Pair<Long, Long>>()

    override suspend fun open(sourceId: String, path: String): DownloadRangeReader {
        openCalls += 1
        return newReader()
    }

    override suspend fun openUrl(url: String, headers: Map<String, String>): DownloadRangeReader {
        urlOpenCalls += 1
        lastUrlHeaders = headers
        return newReader()
    }

    private fun newReader(): DownloadRangeReader =
        object : DownloadRangeReader {
            override suspend fun snapshot(): RangeReaderSnapshot =
                RangeReaderSnapshot(
                    totalBytes = content.size.toLong(),
                    version = version,
                    suggestedFileName = suggestedFileName,
                    suggestedExtension = suggestedExtension,
                )

            override fun read(offset: Long, length: Long): Flow<ByteArray> = flow {
                failWith?.let { throw it }
                ranges += offset to length
                var position = offset
                var remaining = minOf(length, (content.size - offset).coerceAtLeast(0L))
                while (remaining > 0L) {
                    if (chunkDelayMs > 0L) delay(chunkDelayMs)
                    val count = minOf(remaining, chunkSize.toLong()).toInt()
                    emit(content.copyOfRange(position.toInt(), position.toInt() + count))
                    position += count
                    remaining -= count
                }
            }
        }
}

private class FakeRemoteCredentialsCipher : RemoteCredentialsCipher {
    override fun encrypt(plainText: String): String = "encrypted:" + plainText.reversed()

    override fun decrypt(cipherText: String): String = cipherText.removePrefix("encrypted:").reversed()
}

private class FakeDownloadTaskDao : DownloadTaskDao {
    val rows = MutableStateFlow<List<DownloadTaskEntity>>(emptyList())
    private val lock = Any()

    private fun mutate(transform: (List<DownloadTaskEntity>) -> List<DownloadTaskEntity>): List<DownloadTaskEntity> =
        synchronized(lock) {
            val next = transform(rows.value)
            rows.value = next
            next
        }

    override fun observeAll(): Flow<List<DownloadTaskEntity>> =
        rows.map { list -> list.sortedByDescending { it.createdAtMs } }

    override suspend fun getById(id: String): DownloadTaskEntity? = rows.value.firstOrNull { it.id == id }

    override suspend fun findByRemote(sourceId: String, path: String): DownloadTaskEntity? =
        rows.value.firstOrNull { it.sourceId == sourceId && it.path == path }

    override suspend fun findByLocalPath(localPath: String): DownloadTaskEntity? =
        rows.value.firstOrNull { it.localPath == localPath }

    override suspend fun getCompleted(): List<DownloadTaskEntity> =
        rows.value.filter { it.status == DownloadStatus.COMPLETED.name }

    override suspend fun nextByStatus(status: String): DownloadTaskEntity? =
        rows.value.filter { it.status == status }.minByOrNull { it.createdAtMs }

    override suspend fun claimQueued(id: String, now: Long): Int {
        var claimed = 0
        mutate { list ->
            list.map {
                if (it.id == id && it.status == DownloadStatus.QUEUED.name) {
                    claimed = 1
                    it.copy(status = DownloadStatus.DOWNLOADING.name, errorMessage = null, updatedAtMs = now)
                } else {
                    it
                }
            }
        }
        return claimed
    }

    override suspend fun activeCount(): Int =
        rows.value.count { it.status == DownloadStatus.QUEUED.name || it.status == DownloadStatus.DOWNLOADING.name }

    override suspend fun upsert(task: DownloadTaskEntity) {
        mutate { list ->
            if (list.any { it.id == task.id }) list.map { if (it.id == task.id) task else it } else list + task
        }
    }

    override suspend fun setStatus(id: String, status: String, now: Long) {
        mutate { list ->
            list.map { if (it.id == id) it.copy(status = status, errorMessage = null, updatedAtMs = now) else it }
        }
    }

    override suspend fun setStatusWithError(id: String, status: String, message: String?, now: Long) {
        mutate { list ->
            list.map {
                if (it.id == id) it.copy(status = status, errorMessage = message, updatedAtMs = now) else it
            }
        }
    }

    override suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        totalBytes: Long,
        etag: String?,
        lastModified: String?,
        now: Long,
    ) {
        mutate { list ->
            list.map {
                if (it.id == id) {
                    it.copy(
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                        etag = etag,
                        lastModified = lastModified,
                        updatedAtMs = now,
                    )
                } else {
                    it
                }
            }
        }
    }

    override suspend fun markCompleted(
        id: String,
        totalBytes: Long,
        downloadedBytes: Long,
        localPath: String,
        now: Long,
    ) {
        mutate { list ->
            list.map {
                if (it.id == id) {
                    it.copy(
                        status = DownloadStatus.COMPLETED.name,
                        totalBytes = totalBytes,
                        downloadedBytes = downloadedBytes,
                        localPath = localPath,
                        errorMessage = null,
                        completedAtMs = now,
                        updatedAtMs = now,
                    )
                } else {
                    it
                }
            }
        }
    }

    override suspend fun requeue(id: String, now: Long) {
        mutate { list ->
            list.map {
                if (it.id == id) {
                    it.copy(
                        status = DownloadStatus.QUEUED.name,
                        errorMessage = null,
                        completedAtMs = null,
                        updatedAtMs = now,
                    )
                } else {
                    it
                }
            }
        }
    }

    override suspend fun recoverInterrupted(now: Long): Int {
        var count = 0
        mutate { list ->
            list.map {
                if (it.status == DownloadStatus.DOWNLOADING.name) {
                    count += 1
                    it.copy(status = DownloadStatus.QUEUED.name, updatedAtMs = now)
                } else {
                    it
                }
            }
        }
        return count
    }

    override suspend fun pauseInterrupted(now: Long): Int {
        var count = 0
        mutate { list ->
            list.map {
                if (it.status == DownloadStatus.DOWNLOADING.name) {
                    count += 1
                    it.copy(status = DownloadStatus.PAUSED.name, updatedAtMs = now)
                } else {
                    it
                }
            }
        }
        return count
    }

    override suspend fun deleteById(id: String) {
        mutate { list -> list.filterNot { it.id == id } }
    }

    override suspend fun deleteCompleted() {
        mutate { list -> list.filterNot { it.status == DownloadStatus.COMPLETED.name } }
    }

    override suspend fun updateDownloadedBytes(id: String, downloadedBytes: Long, now: Long) {
        mutate { list ->
            list.map {
                if (it.id == id) it.copy(downloadedBytes = downloadedBytes, updatedAtMs = now) else it
            }
        }
    }

    override suspend fun fillDisplayName(id: String, displayName: String, now: Long) {
        mutate { list ->
            list.map {
                if (it.id == id && it.displayName.isNullOrBlank()) {
                    it.copy(displayName = displayName, updatedAtMs = now)
                } else {
                    it
                }
            }
        }
    }

    override suspend fun updateCompletedFile(id: String, localPath: String, displayName: String, now: Long) {
        mutate { list ->
            list.map {
                if (it.id == id) {
                    it.copy(localPath = localPath, displayName = displayName, updatedAtMs = now)
                } else {
                    it
                }
            }
        }
    }
}
