package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.download.DownloadSourceResolver
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.RemoteSourceType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call

/**
 * Durable, resumable offline-download queue.
 *
 * - The task row stores only sourceId + path, never a resolved URL; [DownloadSourceResolver] is
 *   called for every attempt so signed links (OpenList) are fresh after a pause or app restart.
 * - The partial file is the source of truth for the resume offset; downloadedBytes mirrors it for UI.
 * - HTTP validators (ETag / Last-Modified) are kept in the row and sent with If-Range. A server
 *   that ignores If-Range and answers 206 with a different ETag forces a clean restart from zero.
 * - A single queue runner drains QUEUED tasks FIFO. Pausing cancels only the active transfer's
 *   child coroutine so later queued tasks keep running.
 */
@Singleton
class DefaultDownloadRepository @Inject constructor(
    private val dao: DownloadTaskDao,
    private val sourceResolver: DownloadSourceResolver,
    private val serviceLauncher: DownloadServiceLauncher,
    @ApplicationContext private val context: Context,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadRepository {

    private val queueMutex = Mutex()
    private val activeTaskId = AtomicReference<String?>(null)
    private val activeJob = AtomicReference<Job?>(null)
    private val activeCall = AtomicReference<Call?>(null)

    @Volatile
    private var queueRunning = false

    private val downloadsRoot: File
        get() = File(context.filesDir, DOWNLOADS_DIR)

    override fun observeTasks(): Flow<List<DownloadTask>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    override suspend fun getTask(id: String): DownloadTask? = withContext(ioDispatcher) {
        dao.getById(id)?.toModel()
    }

    override suspend fun enqueue(
        sourceId: String,
        sourceType: RemoteSourceType,
        path: String,
        totalBytes: Long,
    ): DownloadTask = withContext(ioDispatcher) {
        require(sourceType != RemoteSourceType.SMB) { "SMB offline download is not supported yet" }
        require(path.isNotBlank()) { "Download path must not be blank" }
        val existing = dao.findByRemote(sourceId, path)
        if (existing != null) {
            if (existing.status == DownloadStatus.FAILED.name) {
                dao.requeue(existing.id, clock.nowEpochMs())
                serviceLauncher.start()
                return@withContext dao.getById(existing.id)?.toModel() ?: existing.toModel()
            }
            return@withContext existing.toModel()
        }
        val now = clock.nowEpochMs()
        val entity = DownloadTaskEntity(
            id = UUID.randomUUID().toString(),
            sourceId = sourceId,
            sourceType = sourceType.name,
            path = path,
            totalBytes = totalBytes.takeIf { it > 0L } ?: UNKNOWN_TOTAL,
            downloadedBytes = 0L,
            status = DownloadStatus.QUEUED.name,
            localPath = null,
            errorMessage = null,
            etag = null,
            lastModified = null,
            createdAtMs = now,
            updatedAtMs = now,
            completedAtMs = null,
        )
        dao.upsert(entity)
        serviceLauncher.start()
        entity.toModel()
    }

    override suspend fun pause(id: String) = withContext(ioDispatcher) {
        val task = dao.getById(id) ?: return@withContext
        if (task.status != DownloadStatus.QUEUED.name && task.status != DownloadStatus.DOWNLOADING.name) {
            return@withContext
        }
        dao.setStatus(id, DownloadStatus.PAUSED.name, clock.nowEpochMs())
        // Cancel even if the row we read was still QUEUED: the queue runner may have claimed it
        // concurrently after our read. If execute() has not started yet it re-checks the row and
        // bails out; if it is already transferring this cancels the OkHttp call.
        if (activeTaskId.get() == id) {
            activeJob.get()?.cancel()
            activeCall.get()?.cancel()
        }
        val part = partFile(task)
        if (part.exists()) {
            dao.updateDownloadedBytes(id, part.length(), clock.nowEpochMs())
        }
    }

    override suspend fun resume(id: String) = withContext(ioDispatcher) {
        val task = dao.getById(id) ?: return@withContext
        val now = clock.nowEpochMs()
        when (task.status) {
            DownloadStatus.PAUSED.name, DownloadStatus.FAILED.name -> {
                dao.requeue(id, now)
                serviceLauncher.start()
            }
            DownloadStatus.QUEUED.name -> serviceLauncher.start()
            else -> Unit
        }
    }

    override suspend fun remove(id: String): Unit = withContext(ioDispatcher) {
        if (activeTaskId.get() == id) {
            activeJob.get()?.cancel()
            activeCall.get()?.cancel()
        }
        dao.deleteById(id)
        File(downloadsRoot, id).deleteRecursively()
    }

    override suspend fun recoverInterrupted(): Int = withContext(ioDispatcher) {
        if (queueRunning) return@withContext 0
        val count = dao.recoverInterrupted(clock.nowEpochMs())
        if (count > 0) serviceLauncher.start()
        count
    }

    override suspend fun requeueInterrupted(): Int = withContext(ioDispatcher) {
        if (queueRunning) return@withContext 0
        dao.recoverInterrupted(clock.nowEpochMs())
    }

    override suspend fun hasActiveDownloads(): Boolean = withContext(ioDispatcher) {
        dao.activeCount() > 0
    }

    override fun abortActive() {
        activeJob.get()?.cancel()
        activeCall.get()?.cancel()
    }

    override suspend fun runPending() = withContext(ioDispatcher) {
        queueMutex.withLock {
            queueRunning = true
            try {
                while (currentCoroutineContext().isActive) {
                    val next = dao.nextByStatus(DownloadStatus.QUEUED.name) ?: break
                    if (dao.claimQueued(next.id, clock.nowEpochMs()) == 0) continue
                    runClaimed(next.id)
                }
            } finally {
                queueRunning = false
            }
        }
    }

    private suspend fun runClaimed(taskId: String) {
        coroutineScope {
            val child = launch(start = CoroutineStart.LAZY) { execute(taskId) }
            activeTaskId.set(taskId)
            activeJob.set(child)
            try {
                child.start()
                child.join()
            } finally {
                activeTaskId.compareAndSet(taskId, null)
                activeJob.compareAndSet(child, null)
                activeCall.set(null)
            }
        }
    }

    private suspend fun execute(taskId: String) {
        val task = dao.getById(taskId) ?: return
        if (task.status != DownloadStatus.DOWNLOADING.name) return
        val sourceType = RemoteSourceType.entries.firstOrNull { it.name == task.sourceType }
        if (sourceType == null) {
            failTask(task.id, null, -1L, null, null, "Unknown source type: ${task.sourceType}")
            return
        }
        if (sourceType == RemoteSourceType.SMB) {
            failTask(task.id, null, task.totalBytes, task.etag, task.lastModified, "SMB offline download is not supported yet")
            return
        }

        val taskDir = File(downloadsRoot, task.id).apply { mkdirs() }
        val fileName = safeDownloadFileName(task.path)
        val partFile = File(taskDir, "$fileName.part")
        val finalFile = File(taskDir, fileName)

        // A previous run may have renamed the file just before the process died.
        if (!partFile.exists() && finalFile.exists()) {
            val length = finalFile.length()
            dao.markCompleted(task.id, length, length, finalFile.absolutePath, clock.nowEpochMs())
            return
        }

        var downloaded = if (partFile.exists()) partFile.length() else 0L
        var total = task.totalBytes
        var etag = task.etag
        var lastModified = task.lastModified
        if (total > 0L && downloaded > total) {
            partFile.delete()
            downloaded = 0L
        }
        if (downloaded != task.downloadedBytes) {
            dao.updateProgress(task.id, downloaded, total, etag, lastModified, clock.nowEpochMs())
        }

        var reResolved = false
        var restartedAfter416 = false
        var restartedAfterEtagChange = false
        var lastPersistedBytes = downloaded
        var lastPersistedUptime = clock.uptimeMs()

        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val resolved = sourceResolver.resolve(task.sourceId, sourceType, task.path)
                val requestBuilder = okhttp3.Request.Builder()
                    .url(resolved.url)
                    .header("Accept-Encoding", "identity")
                resolved.headers.forEach { (name, value) -> requestBuilder.header(name, value) }
                if (downloaded > 0L) {
                    requestBuilder.header("Range", "bytes=$downloaded-")
                    ifRangeValidator(etag, lastModified)?.let { requestBuilder.header("If-Range", it) }
                }
                val call = resolved.client.newCall(requestBuilder.build())
                activeCall.set(call)
                val response = call.execute()
                try {
                    val code = response.code
                    if ((code == 401 || code == 403 || code == 410) && !reResolved) {
                        reResolved = true
                        continue
                    }
                    if (code == 416) {
                        if (total > 0L && downloaded == total) {
                            completeTask(task.id, partFile, finalFile, downloaded, total, etag, lastModified)
                            return
                        }
                        if (!restartedAfter416) {
                            restartedAfter416 = true
                            partFile.delete()
                            downloaded = 0L
                            continue
                        }
                        throw IOException("HTTP 416 while resuming")
                    }
                    if (code != 200 && code != 206) throw IOException("HTTP $code")

                    val responseEtag = response.header("ETag")
                    val responseLastModified = response.header("Last-Modified")
                    if (code == 206 && downloaded > 0L && etag != null &&
                        responseEtag != null && responseEtag != etag && !restartedAfterEtagChange
                    ) {
                        restartedAfterEtagChange = true
                        partFile.delete()
                        downloaded = 0L
                        etag = responseEtag
                        lastModified = responseLastModified ?: lastModified
                        continue
                    }
                    if (code == 206) {
                        val range = parseContentRange(response.header("Content-Range"))
                        if (range == null || range.first != downloaded) {
                            throw IOException("Invalid Content-Range: ${response.header("Content-Range")}")
                        }
                        if (range.second > 0L) total = range.second
                    } else {
                        // First request, or the server ignored Range: start clean.
                        if (downloaded > 0L) {
                            partFile.delete()
                            downloaded = 0L
                        }
                        val contentLength = response.body?.contentLength() ?: -1L
                        if (contentLength >= 0L) total = contentLength
                    }
                    etag = responseEtag ?: etag
                    lastModified = responseLastModified ?: lastModified
                    dao.updateProgress(task.id, downloaded, total, etag, lastModified, clock.nowEpochMs())
                    lastPersistedBytes = downloaded
                    lastPersistedUptime = clock.uptimeMs()

                    val body = response.body ?: throw IOException("Empty download response body")
                    body.byteStream().use { input ->
                        FileOutputStream(partFile, downloaded > 0L).use { output ->
                            val buffer = ByteArray(COPY_BUFFER_BYTES)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                output.write(buffer, 0, read)
                                downloaded += read
                                val uptimeNow = clock.uptimeMs()
                                if (downloaded - lastPersistedBytes >= PROGRESS_BYTES ||
                                    uptimeNow - lastPersistedUptime >= PROGRESS_INTERVAL_MS
                                ) {
                                    dao.updateProgress(
                                        task.id, downloaded, total, etag, lastModified, clock.nowEpochMs(),
                                    )
                                    lastPersistedBytes = downloaded
                                    lastPersistedUptime = uptimeNow
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    if (total > 0L && downloaded != total) {
                        throw IOException("Incomplete download: expected $total bytes, got $downloaded")
                    }
                    completeTask(task.id, partFile, finalFile, downloaded, total, etag, lastModified)
                    return
                } finally {
                    response.close()
                    activeCall.compareAndSet(call, null)
                }
            }
        } catch (ce: CancellationException) {
            persistPartialProgress(task, partFile, downloaded, total, etag, lastModified)
            throw ce
        } catch (t: Throwable) {
            persistPartialProgress(task, partFile, downloaded, total, etag, lastModified)
            // OkHttp cancellation surfaces as IOException; if our job was cancelled (pause,
            // timeout, service teardown) do not overwrite its PAUSED status with FAILED.
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                dao.setStatusWithError(task.id, DownloadStatus.FAILED.name, describeError(t), clock.nowEpochMs())
            }
        }
    }

    private suspend fun completeTask(
        taskId: String,
        partFile: File,
        finalFile: File,
        downloaded: Long,
        total: Long,
        etag: String?,
        lastModified: String?,
    ) {
        dao.updateProgress(taskId, downloaded, total, etag, lastModified, clock.nowEpochMs())
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) throw IOException("Failed to finalize download file")
        dao.markCompleted(
            id = taskId,
            totalBytes = if (total > 0L) total else downloaded,
            downloadedBytes = downloaded,
            localPath = finalFile.absolutePath,
            now = clock.nowEpochMs(),
        )
    }

    private suspend fun failTask(
        taskId: String,
        partFile: File?,
        total: Long,
        etag: String?,
        lastModified: String?,
        message: String,
    ) {
        if (partFile != null && partFile.exists()) {
            runCatching { dao.updateProgress(taskId, partFile.length(), total, etag, lastModified, clock.nowEpochMs()) }
        }
        withContext(NonCancellable) {
            dao.setStatusWithError(taskId, DownloadStatus.FAILED.name, message, clock.nowEpochMs())
        }
    }

    private suspend fun persistPartialProgress(
        task: DownloadTaskEntity,
        partFile: File,
        downloaded: Long,
        total: Long,
        etag: String?,
        lastModified: String?,
    ) {
        withContext(NonCancellable) {
            val actual = if (partFile.exists()) partFile.length() else downloaded
            try {
                dao.updateProgress(task.id, actual, total, etag, lastModified, clock.nowEpochMs())
            } catch (_: Exception) {
                // Progress persistence is best effort on cancellation/error paths.
            }
        }
    }

    private fun partFile(task: DownloadTaskEntity): File =
        File(File(downloadsRoot, task.id), "${safeDownloadFileName(task.path)}.part")

    private fun DownloadTaskEntity.toModel(): DownloadTask = DownloadTask(
        id = id,
        sourceId = sourceId,
        sourceType = RemoteSourceType.entries.firstOrNull { it.name == sourceType } ?: RemoteSourceType.WEBDAV,
        path = path,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.FAILED,
        localPath = localPath,
        errorMessage = errorMessage,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
        completedAtMs = completedAtMs,
    )

    private companion object {
        const val DOWNLOADS_DIR = "offline_downloads"
        const val UNKNOWN_TOTAL = -1L
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val PROGRESS_BYTES = 1024L * 1024L
        const val PROGRESS_INTERVAL_MS = 500L
    }
}

/** Turns the remote file name into one safe local path segment (never a path traversal). */
internal fun safeDownloadFileName(path: String): String {
    val raw = path.substringAfterLast('/').ifBlank { "download" }
    val cleaned = buildString(raw.length) {
        for (ch in raw) {
            append(if (ch.isISOControl() || ch in "\\/:*?\"<>|") '_' else ch)
        }
    }.trim().trimEnd('.').take(180)
    return cleaned.ifBlank { "download" }
}

/** Parses `Content-Range: bytes start-end/total` into start and total (total=-1 when unknown). */
internal fun parseContentRange(header: String?): Pair<Long, Long>? {
    val value = header?.trim().orEmpty()
    if (!value.startsWith("bytes ", ignoreCase = true)) return null
    val spec = value.substringAfter(' ').trim()
    val start = spec.substringBefore('/').substringBefore('-').trim().toLongOrNull() ?: return null
    val total = spec.substringAfter('/', missingDelimiterValue = "").trim().toLongOrNull() ?: -1L
    return start to total
}

/** Only a strong ETag is a valid If-Range validator; otherwise fall back to Last-Modified. */
internal fun ifRangeValidator(etag: String?, lastModified: String?): String? {
    val strongEtag = etag?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("W/", ignoreCase = true) }
    return strongEtag ?: lastModified?.trim()?.takeIf { it.isNotEmpty() }
}

private fun describeError(t: Throwable): String =
    t.message?.takeIf { it.isNotBlank() }?.take(500) ?: t.javaClass.simpleName
