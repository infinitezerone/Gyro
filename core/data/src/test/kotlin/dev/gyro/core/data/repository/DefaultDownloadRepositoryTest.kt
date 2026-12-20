package dev.gyro.core.data.repository

import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.download.DownloadSourceResolver
import dev.gyro.core.data.download.ResolvedDownloadRequest
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.testing.fakes.FakeContext
import dev.gyro.core.testing.time.FakeGyroClock
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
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

    private lateinit var server: MockWebServer
    private lateinit var dao: FakeDownloadTaskDao
    private lateinit var filesDir: File
    private lateinit var repository: DefaultDownloadRepository
    private lateinit var client: OkHttpClient
    private var launchCount = 0

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("files")
        server = MockWebServer()
        server.start()
        dao = FakeDownloadTaskDao()
        client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        launchCount = 0
        repository = DefaultDownloadRepository(
            dao = dao,
            sourceResolver = DownloadSourceResolver { _, _, _ ->
                ResolvedDownloadRequest(
                    url = server.url("/movie.bin").toString(),
                    headers = Headers.headersOf(),
                    client = client,
                )
            },
            serviceLauncher = DownloadServiceLauncher { launchCount++ },
            context = FakeContext(filesDir),
            clock = FakeGyroClock(),
            ioDispatcher = Dispatchers.IO,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun partFile(taskId: String, name: String = "movie.bin"): File =
        File(File(File(filesDir, "offline_downloads"), taskId), "$name.part")

    private fun seedPartial(taskId: String, bytes: ByteArray, etag: String? = null) {
        val file = partFile(taskId)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        val current = dao.rows.value.first { it.id == taskId }
        dao.rows.value = dao.rows.value.map {
            if (it.id == taskId) {
                it.copy(status = DownloadStatus.PAUSED.name, downloadedBytes = bytes.size.toLong(), etag = etag)
            } else {
                it
            }
        }
        assertTrue(current.id == taskId)
    }

    @Test
    fun enqueue_thenRunPending_downloadsFileAndMarksCompleted() = runBlocking {
        val body = "hello download".toByteArray()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(body))
        )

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

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/movie.bin", request.path)
        assertNull(request.getHeader("Range"))
    }

    @Test
    fun resume_sendsRangeFromPartialFileAndCompletes() = runBlocking {
        val full = ByteArray(10) { it.toByte() }
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", full.size.toLong())
        seedPartial(queued.id, full.copyOfRange(0, 4))
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(full.copyOfRange(4, 10)))
        )

        repository.resume(queued.id)
        repository.runPending()

        val request = server.takeRequest()
        assertEquals("bytes=4-", request.getHeader("Range"))
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(full, File(done.localPath!!).readBytes())
    }

    @Test
    fun resume_whenServerIgnoresRange_restartsFromZero() = runBlocking {
        val oldPrefix = "ijkl".toByteArray()
        val newBody = "0123456789".toByteArray()
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", newBody.size.toLong())
        seedPartial(queued.id, oldPrefix)
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(newBody)))

        repository.resume(queued.id)
        repository.runPending()

        assertEquals("bytes=4-", server.takeRequest().getHeader("Range"))
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(newBody, File(done.localPath!!).readBytes())
    }

    @Test
    fun resume_whenEtagChanges_restartsWithoutRange() = runBlocking {
        val oldPrefix = "ijkl".toByteArray()
        val newBody = "new file content".toByteArray()
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", newBody.size.toLong())
        seedPartial(queued.id, oldPrefix, etag = "\"old\"")
        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 4-9/10")
                .setHeader("ETag", "\"new\"")
                .setBody(Buffer().write(ByteArray(6)))
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("ETag", "\"new\"")
                .setBody(Buffer().write(newBody))
        )

        repository.resume(queued.id)
        repository.runPending()

        val first = server.takeRequest()
        assertEquals("bytes=4-", first.getHeader("Range"))
        assertEquals("\"old\"", first.getHeader("If-Range"))
        val second = server.takeRequest()
        assertNull(second.getHeader("Range"))
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(newBody, File(done.localPath!!).readBytes())
    }

    @Test
    fun httpError_marksFailed_andResumeRetriesToCompletion() = runBlocking {
        val body = "retry succeeds".toByteArray()
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(body)))

        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", body.size.toLong())
        repository.runPending()
        val failed = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.FAILED, failed.status)
        assertTrue(failed.errorMessage.orEmpty().contains("HTTP 500"))
        assertEquals(1, launchCount)

        repository.resume(queued.id)
        assertEquals(2, launchCount)
        repository.runPending()

        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(body, File(done.localPath!!).readBytes())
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
    fun enqueue_rejectsSmb() = runBlocking {
        val thrown = runCatching {
            repository.enqueue("src-smb", RemoteSourceType.SMB, "/Movies/movie.bin", 100L)
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test
    fun pause_cancelsInFlightTransfer_andResumeContinuesFromPartialFile() = runBlocking {
        val full = ByteArray(256 * 1024) { (it % 251).toByte() }
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(full))
                .throttleBody(4096, 20, TimeUnit.MILLISECONDS)
        )
        val queued = repository.enqueue("src-1", RemoteSourceType.WEBDAV, "/Movies/movie.bin", full.size.toLong())
        val runner = launch(Dispatchers.Default) { repository.runPending() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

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

        server.enqueue(
            MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes $offset-${full.lastIndex}/${full.size}")
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(full.copyOfRange(offset.toInt(), full.size)))
        )
        repository.resume(queued.id)
        repository.runPending()

        val resumeRequest = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(resumeRequest)
        assertEquals("bytes=$offset-", resumeRequest!!.getHeader("Range"))
        val done = repository.getTask(queued.id)!!
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertArrayEquals(full, File(done.localPath!!).readBytes())
    }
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
}
