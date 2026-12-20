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
import okhttp3.Response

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
            failTask(
                task.id, null, task.totalBytes, task.etag, task.lastModified,
                "SMB offline download is not supported yet",
            )
            return
        }
        val state = prepareAttempt(task) ?: return
        try {
            while (true) {
                if (attemptOnce(task, sourceType, state) == AttemptResult.COMPLETED) return
            }
        } catch (ce: CancellationException) {
            persistPartialProgress(task, state)
            throw ce
        } catch (t: Throwable) {
            persistPartialProgress(task, state)
            // OkHttp cancellation surfaces as IOException; if our job was cancelled (pause,
            // timeout, service teardown) do not overwrite its PAUSED status with FAILED.
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                dao.setStatusWithError(task.id, DownloadStatus.FAILED.name, describeError(t), clock.nowEpochMs())
            }
        }
    }

    private suspend fun prepareAttempt(task: DownloadTaskEntity): DownloadAttempt? {
        val taskDir = File(downloadsRoot, task.id).apply { mkdirs() }
        val fileName = safeDownloadFileName(task.path)
        val partFile = File(taskDir, "$fileName.part")
        val finalFile = File(taskDir, fileName)

        // A previous run may have renamed the file just before the process died.
        if (!partFile.exists() && finalFile.exists()) {
            val length = finalFile.length()
            dao.markCompleted(task.id, length, length, finalFile.absolutePath, clock.nowEpochMs())
            return null
        }

        val state = DownloadAttempt(partFile, finalFile)
        state.downloaded = if (partFile.exists()) partFile.length() else 0L
        state.total = task.totalBytes
        state.etag = task.etag
        state.lastModified = task.lastModified
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = clock.uptimeMs()
        if (state.total > 0L && state.downloaded > state.total) {
            partFile.delete()
            state.downloaded = 0L
        }
        if (state.downloaded != task.downloadedBytes) {
            dao.updateProgress(
                task.id, state.downloaded, state.total, state.etag, state.lastModified, clock.nowEpochMs(),
            )
        }
        return state
    }

    private suspend fun attemptOnce(
        task: DownloadTaskEntity,
        sourceType: RemoteSourceType,
        state: DownloadAttempt,
    ): AttemptResult {
        currentCoroutineContext().ensureActive()
        val resolved = sourceResolver.resolve(task.sourceId, sourceType, task.path)
        val requestBuilder = okhttp3.Request.Builder()
            .url(resolved.url)
            .header("Accept-Encoding", "identity")
        resolved.headers.forEach { (name, value) -> requestBuilder.header(name, value) }
        if (state.downloaded > 0L) {
            requestBuilder.header("Range", "bytes=${state.downloaded}-")
            ifRangeValidator(state.etag, state.lastModified)?.let { requestBuilder.header("If-Range", it) }
        }
        val call = resolved.client.newCall(requestBuilder.build())
        activeCall.set(call)
        try {
            val response = call.execute()
            try {
                return handleResponse(task, state, response)
            } finally {
                response.close()
            }
        } finally {
            activeCall.compareAndSet(call, null)
        }
    }

    private suspend fun handleResponse(
        task: DownloadTaskEntity,
        state: DownloadAttempt,
        response: Response,
    ): AttemptResult {
        val code = response.code
        if (isExpiredUrlResponse(code) && !state.reResolved) {
            state.reResolved = true
            return AttemptResult.RETRY
        }
        if (code == 416) return handleRangeNotSatisfiable(task, state)
        if (code != 200 && code != 206) throw IOException("HTTP $code")

        val responseEtag = response.header("ETag")
        val responseLastModified = response.header("Last-Modified")
        if (shouldRestartForEtagChange(code, state, responseEtag)) {
            state.restartedAfterEtagChange = true
            resetPartial(state)
            state.etag = responseEtag
            state.lastModified = responseLastModified ?: state.lastModified
            return AttemptResult.RETRY
        }
        if (code == 206) applyPartialResponse(response, state) else applyFullResponse(response, state)
        state.etag = responseEtag ?: state.etag
        state.lastModified = responseLastModified ?: state.lastModified
        dao.updateProgress(
            task.id, state.downloaded, state.total, state.etag, state.lastModified, clock.nowEpochMs(),
        )
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = clock.uptimeMs()

        writeBody(task, response, state)
        if (state.total > 0L && state.downloaded != state.total) {
            throw IOException("Incomplete download: expected ${state.total} bytes, got ${state.downloaded}")
        }
        completeTask(
            task.id, state.partFile, state.finalFile,
            state.downloaded, state.total, state.etag, state.lastModified,
        )
        return AttemptResult.COMPLETED
    }

    private suspend fun handleRangeNotSatisfiable(
        task: DownloadTaskEntity,
        state: DownloadAttempt,
    ): AttemptResult {
        if (state.total > 0L && state.downloaded == state.total) {
            completeTask(
                task.id, state.partFile, state.finalFile,
                state.downloaded, state.total, state.etag, state.lastModified,
            )
            return AttemptResult.COMPLETED
        }
        if (state.restartedAfter416) throw IOException("HTTP 416 while resuming")
        state.restartedAfter416 = true
        resetPartial(state)
        return AttemptResult.RETRY
    }

    private fun shouldRestartForEtagChange(code: Int, state: DownloadAttempt, responseEtag: String?): Boolean {
        if (code != 206 || state.downloaded <= 0L || state.restartedAfterEtagChange) return false
        val storedEtag = state.etag ?: return false
        return responseEtag != null && responseEtag != storedEtag
    }

    private fun applyPartialResponse(response: Response, state: DownloadAttempt) {
        val range = parseContentRange(response.header("Content-Range"))
        if (range == null || range.first != state.downloaded) {
            throw IOException("Invalid Content-Range: ${response.header("Content-Range")}")
        }
        if (range.second > 0L) state.total = range.second
    }

    private fun applyFullResponse(response: Response, state: DownloadAttempt) {
        // First request, or the server ignored Range: start clean.
        if (state.downloaded > 0L) resetPartial(state)
        val contentLength = response.body?.contentLength() ?: -1L
        if (contentLength >= 0L) state.total = contentLength
    }

    private fun resetPartial(state: DownloadAttempt) {
        state.partFile.delete()
        state.downloaded = 0L
    }

    private suspend fun writeBody(task: DownloadTaskEntity, response: Response, state: DownloadAttempt) {
        val body = response.body ?: throw IOException("Empty download response body")
        body.byteStream().use { input ->
            FileOutputStream(state.partFile, state.downloaded > 0L).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    state.downloaded += read
                    reportProgressIfDue(task, state)
                }
                output.fd.sync()
            }
        }
    }

    private suspend fun reportProgressIfDue(task: DownloadTaskEntity, state: DownloadAttempt) {
        val uptimeNow = clock.uptimeMs()
        val byBytes = state.downloaded - state.lastPersistedBytes >= PROGRESS_BYTES
        val byTime = uptimeNow - state.lastPersistedUptime >= PROGRESS_INTERVAL_MS
        if (!byBytes && !byTime) return
        dao.updateProgress(
            task.id, state.downloaded, state.total, state.etag, state.lastModified, clock.nowEpochMs(),
        )
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = uptimeNow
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

    private fun isExpiredUrlResponse(code: Int): Boolean = code == 401 || code == 403 || code == 410

    private suspend fun persistPartialProgress(task: DownloadTaskEntity, state: DownloadAttempt) {
        withContext(NonCancellable) {
            val actual = if (state.partFile.exists()) state.partFile.length() else state.downloaded
            try {
                dao.updateProgress(task.id, actual, state.total, state.etag, state.lastModified, clock.nowEpochMs())
            } catch (_: Exception) {
                // Progress persistence is best effort on cancellation/error paths.
            }
        }
    }

    private class DownloadAttempt(
        val partFile: File,
        val finalFile: File,
    ) {
        var downloaded: Long = 0L
        var total: Long = -1L
        var etag: String? = null
        var lastModified: String? = null
        var reResolved: Boolean = false
        var restartedAfter416: Boolean = false
        var restartedAfterEtagChange: Boolean = false
        var lastPersistedBytes: Long = 0L
        var lastPersistedUptime: Long = 0L
    }

    private enum class AttemptResult {
        RETRY,
        COMPLETED,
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
