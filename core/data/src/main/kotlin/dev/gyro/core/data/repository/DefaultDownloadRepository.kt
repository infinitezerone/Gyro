package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.download.DownloadRangeReader
import dev.gyro.core.data.download.DownloadRangeReaderFactory
import dev.gyro.core.data.download.DownloadHeaderCodec
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.download.RangeReaderSnapshot
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.toDownloadSourceKind
import dev.gyro.core.network.RemoteCredentialsCipher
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

/**
 * Durable, resumable offline-download queue.
 *
 * The engine speaks only [dev.gyro.core.data.download.DownloadRangeReader]: offset + length in,
 * a cold flow of byte chunks out. HTTP (WebDAV/OpenList) and SMB live behind adapters; this class
 * holds no OkHttp types and never needs a protocol-specific cancellation handle.
 *
 * - Remote-source rows store only sourceId + path and the reader factory resolves a fresh URL for
 *   every attempt (signed OpenList links stay valid after a pause). M3U entries use the HTTP_URL
 *   kind where the persisted path IS the entry URL; expiration fails the task and the user retries.
 * - The partial file is the source of truth for the resume offset; downloadedBytes mirrors it.
 * - A fresh snapshot (size + optional revision token) is compared with the task state before
 *   resuming; a changed remote file restarts from zero instead of appending mismatched bytes.
 * - Pausing cancels only the active transfer's child coroutine, so later queued tasks keep running.
 */
@Singleton
class DefaultDownloadRepository @Inject constructor(
    private val dao: DownloadTaskDao,
    private val readerFactory: DownloadRangeReaderFactory,
    private val serviceLauncher: DownloadServiceLauncher,
    private val credentialsCipher: RemoteCredentialsCipher,
    @ApplicationContext private val context: Context,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadRepository {

    private val queueMutex = Mutex()
    private val activeTaskId = AtomicReference<String?>(null)
    private val activeJob = AtomicReference<Job?>(null)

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
    ): DownloadTask = enqueueTask(
        sourceId = sourceId,
        sourceKind = sourceType.toDownloadSourceKind(),
        path = path,
        displayName = null,
        totalBytes = totalBytes,
        requestHeadersJson = null,
        credentialHeadersCipher = null,
    )

    override suspend fun enqueueUrl(
        url: String,
        displayName: String,
        totalBytes: Long,
        headers: Map<String, String>,
    ): DownloadTask {
        val trimmedUrl = url.trim()
        require(trimmedUrl.startsWith("http://", ignoreCase = true) ||
            trimmedUrl.startsWith("https://", ignoreCase = true)
        ) { "Only HTTP(S) URL downloads are supported" }
        val sanitized = DownloadHeaderCodec.sanitize(headers)
        val plain = sanitized.filterKeys { !DownloadHeaderCodec.isSensitive(it) }
        val sensitive = sanitized.filterKeys { DownloadHeaderCodec.isSensitive(it) }
        val credentialCipher = if (sensitive.isEmpty()) {
            null
        } else {
            credentialsCipher.encryptPrefixed(DownloadHeaderCodec.encode(sensitive).orEmpty())
        }
        return enqueueTask(
            sourceId = "",
            sourceKind = DownloadSourceKind.HTTP_URL,
            path = trimmedUrl,
            displayName = displayName.trim().takeIf { isMeaningfulDisplayName(it) },
            totalBytes = totalBytes,
            requestHeadersJson = DownloadHeaderCodec.encode(plain),
            credentialHeadersCipher = credentialCipher,
        )
    }

    private suspend fun enqueueTask(
        sourceId: String,
        sourceKind: DownloadSourceKind,
        path: String,
        displayName: String?,
        totalBytes: Long,
        requestHeadersJson: String?,
        credentialHeadersCipher: String?,
    ): DownloadTask = withContext(ioDispatcher) {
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
            sourceType = sourceKind.name,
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
            displayName = displayName,
            requestHeadersJson = requestHeadersJson,
            credentialHeadersCipher = credentialHeadersCipher,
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
        // bails out; if it is already transferring this cancels its child coroutine.
        if (activeTaskId.get() == id) {
            activeJob.get()?.cancel()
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
        }
        dao.deleteById(id)
        File(downloadsRoot, id).deleteRecursively()
    }

    override suspend fun recoverInterrupted(): Int = withContext(ioDispatcher) {
        repairCompletedFileNames()
        if (queueRunning) return@withContext 0
        val count = dao.recoverInterrupted(clock.nowEpochMs())
        if (count > 0) serviceLauncher.start()
        count
    }

    /** Backfills the container extension for completed files saved before header-based naming. */
    private suspend fun repairCompletedFileNames() {
        for (task in dao.getCompleted()) {
            val localPath = task.localPath ?: continue
            var file = File(localPath)
            if (!file.isFile) continue
            if (!hasVideoExtension(file.name)) {
                val extension = inferVideoExtension(file) ?: continue
                val renamed = File(file.parentFile, "${file.name}.$extension")
                if (renamed.exists() || !file.renameTo(renamed)) continue
                file = renamed
            }
            val displayName = task.displayName?.takeIf { isMeaningfulDisplayName(it) } ?: file.name
            if (file.absolutePath != localPath || displayName != task.displayName) {
                dao.updateCompletedFile(
                    id = task.id,
                    localPath = file.absolutePath,
                    displayName = displayName,
                    now = clock.nowEpochMs(),
                )
            }
        }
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
            }
        }
    }

    private suspend fun execute(taskId: String) {
        val task = dao.getById(taskId) ?: return
        if (task.status != DownloadStatus.DOWNLOADING.name) return
        if (DownloadSourceKind.entries.none { it.name == task.sourceType }) {
            failTask(task.id, "Unknown source type: ${task.sourceType}")
            return
        }
        var state: DownloadAttempt? = null
        try {
            val reader = openReader(task)
            val snapshot = reader.snapshot()
            val attempt = prepareAttempt(task, snapshot) ?: return
            state = attempt
            runRemote(task, attempt, reader, snapshot)
        } catch (ce: CancellationException) {
            state?.let { persistPartialProgress(task, it) }
            throw ce
        } catch (t: Throwable) {
            state?.let { persistPartialProgress(task, it) }
            // The reader adapter turns cancellation into CancellationException at the chunk
            // boundary; if an underlying transport throws something else while our job is
            // already cancelled (pause/timeout), do not overwrite PAUSED with FAILED.
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                dao.setStatusWithError(task.id, DownloadStatus.FAILED.name, describeError(t), clock.nowEpochMs())
            }
        }
    }

    private suspend fun openReader(task: DownloadTaskEntity): DownloadRangeReader =
        if (task.sourceType == DownloadSourceKind.HTTP_URL.name) {
            readerFactory.openUrl(task.path, loadTaskHeaders(task))
        } else {
            readerFactory.open(task.sourceId, task.path)
        }

    private suspend fun prepareAttempt(
        task: DownloadTaskEntity,
        snapshot: RangeReaderSnapshot,
    ): DownloadAttempt? {
        val taskDir = File(downloadsRoot, task.id).apply { mkdirs() }
        val legacyName = safeDownloadFileName(task.path)
        val fileName = resolveLocalFileName(task.sourceType, task.path, task.displayName, snapshot)
        val partFile = File(taskDir, "$fileName.part")
        val finalFile = File(taskDir, fileName)
        migrateLegacyFileName(taskDir, legacyName, fileName)
        if (task.displayName.isNullOrBlank() && hasVideoExtension(fileName)) {
            dao.fillDisplayName(task.id, fileName, clock.nowEpochMs())
        }

        // A previous run may have renamed the file just before the process died.
        if (!partFile.exists() && finalFile.exists()) {
            val length = finalFile.length()
            dao.markCompleted(task.id, length, length, finalFile.absolutePath, clock.nowEpochMs())
            return null
        }

        val state = DownloadAttempt(partFile, finalFile)
        state.downloaded = if (partFile.exists()) partFile.length() else 0L
        state.total = task.totalBytes
        state.version = task.etag
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = clock.uptimeMs()
        if (state.total > 0L && state.downloaded > state.total) {
            partFile.delete()
            state.downloaded = 0L
            state.lastPersistedBytes = 0L
        }
        if (state.downloaded != task.downloadedBytes) {
            dao.updateProgress(
                task.id, state.downloaded, state.total, state.version, null, clock.nowEpochMs(),
            )
        }
        return state
    }

    private fun migrateLegacyFileName(taskDir: File, legacyName: String, fileName: String) {
        if (legacyName == fileName) return
        val legacyPart = File(taskDir, "$legacyName.part")
        val newPart = File(taskDir, "$fileName.part")
        if (legacyPart.exists() && !newPart.exists()) legacyPart.renameTo(newPart)
        val legacyFinal = File(taskDir, legacyName)
        val newFinal = File(taskDir, fileName)
        if (legacyFinal.exists() && !newFinal.exists()) legacyFinal.renameTo(newFinal)
    }

    private suspend fun runRemote(
        task: DownloadTaskEntity,
        state: DownloadAttempt,
        reader: DownloadRangeReader,
        snapshot: RangeReaderSnapshot,
    ) {
        if (snapshotChanged(snapshot, state)) resetPartial(state)
        if (snapshot.totalBytes > 0L) state.total = snapshot.totalBytes
        if (snapshot.version != null) state.version = snapshot.version
        if (state.total > 0L && state.downloaded >= state.total) {
            state.downloaded = state.total
            completeTask(task.id, state, clock.nowEpochMs())
            return
        }
        dao.updateProgress(
            task.id, state.downloaded, state.total, state.version, null, clock.nowEpochMs(),
        )
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = clock.uptimeMs()

        val length = if (state.total > 0L) state.total - state.downloaded else Long.MAX_VALUE
        FileOutputStream(state.partFile, state.downloaded > 0L).use { output ->
            reader.read(state.downloaded, length).collect { chunk ->
                output.write(chunk)
                state.downloaded += chunk.size
                reportProgressIfDue(task, state)
            }
            output.fd.sync()
        }
        if (state.total <= 0L) state.total = state.downloaded
        if (state.downloaded != state.total) {
            throw IOException("Incomplete download: expected ${state.total} bytes, got ${state.downloaded}")
        }
        completeTask(task.id, state, clock.nowEpochMs())
    }

    private fun loadTaskHeaders(task: DownloadTaskEntity): Map<String, String> {
        val plain = DownloadHeaderCodec.decode(task.requestHeadersJson)
        val encrypted = task.credentialHeadersCipher
        if (encrypted.isNullOrBlank()) return plain
        val credentialJson = runCatching { credentialsCipher.decryptPrefixed(encrypted) }.getOrNull().orEmpty()
        return plain + DownloadHeaderCodec.decode(credentialJson)
    }

    private fun snapshotChanged(snapshot: RangeReaderSnapshot, state: DownloadAttempt): Boolean {
        if (state.downloaded <= 0L) return false
        if (snapshot.totalBytes > 0L && state.total > 0L && snapshot.totalBytes != state.total) return true
        val version = snapshot.version ?: return false
        val previous = state.version ?: return false
        return version != previous
    }

    private suspend fun completeTask(taskId: String, state: DownloadAttempt, now: Long) {
        dao.updateProgress(taskId, state.downloaded, state.total, state.version, null, now)
        var targetFile = state.finalFile
        if (!hasVideoExtension(targetFile.name)) {
            inferVideoExtension(state.partFile)?.let { extension ->
                targetFile = File(targetFile.parentFile, "${targetFile.name}.$extension")
            }
        }
        if (targetFile.exists()) targetFile.delete()
        if (!state.partFile.renameTo(targetFile)) throw IOException("Failed to finalize download file")
        dao.fillDisplayName(taskId, targetFile.name, now)
        dao.markCompleted(
            id = taskId,
            totalBytes = if (state.total > 0L) state.total else state.downloaded,
            downloadedBytes = state.downloaded,
            localPath = targetFile.absolutePath,
            now = now,
        )
    }

    private fun resetPartial(state: DownloadAttempt) {
        state.partFile.delete()
        state.downloaded = 0L
    }

    private suspend fun reportProgressIfDue(task: DownloadTaskEntity, state: DownloadAttempt) {
        val uptimeNow = clock.uptimeMs()
        val byBytes = state.downloaded - state.lastPersistedBytes >= PROGRESS_BYTES
        val byTime = uptimeNow - state.lastPersistedUptime >= PROGRESS_INTERVAL_MS
        if (!byBytes && !byTime) return
        dao.updateProgress(
            task.id, state.downloaded, state.total, state.version, null, clock.nowEpochMs(),
        )
        state.lastPersistedBytes = state.downloaded
        state.lastPersistedUptime = uptimeNow
    }

    private suspend fun persistPartialProgress(task: DownloadTaskEntity, state: DownloadAttempt) {
        withContext(NonCancellable) {
            val actual = if (state.partFile.exists()) state.partFile.length() else state.downloaded
            try {
                dao.updateProgress(task.id, actual, state.total, state.version, null, clock.nowEpochMs())
            } catch (_: Exception) {
                // Progress persistence is best effort on cancellation/error paths.
            }
        }
    }

    private suspend fun failTask(taskId: String, message: String) {
        withContext(NonCancellable) {
            dao.setStatusWithError(taskId, DownloadStatus.FAILED.name, message, clock.nowEpochMs())
        }
    }

    private class DownloadAttempt(
        val partFile: File,
        val finalFile: File,
    ) {
        var downloaded: Long = 0L
        var total: Long = -1L
        /** Opaque revision token from the range reader; persisted in the legacy etag column. */
        var version: String? = null
        var lastPersistedBytes: Long = 0L
        var lastPersistedUptime: Long = 0L
    }

    private fun partFile(task: DownloadTaskEntity): File {
        val dir = File(downloadsRoot, task.id)
        val preferred = File(dir, "${safeDownloadFileName(task.path)}.part")
        if (preferred.exists()) return preferred
        return dir.listFiles { file -> file.isFile && file.name.endsWith(".part") }
            ?.firstOrNull()
            ?: preferred
    }

    private fun DownloadTaskEntity.toModel(): DownloadTask = DownloadTask(
        id = id,
        sourceId = sourceId,
        sourceKind = DownloadSourceKind.entries.firstOrNull { it.name == sourceType } ?: DownloadSourceKind.WEBDAV,
        path = path,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.FAILED,
        localPath = localPath,
        errorMessage = errorMessage,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
        completedAtMs = completedAtMs,
        displayName = displayName,
    )

    private companion object {
        const val DOWNLOADS_DIR = "offline_downloads"
        const val UNKNOWN_TOTAL = -1L
        const val PROGRESS_BYTES = 1024L * 1024L
        const val PROGRESS_INTERVAL_MS = 500L
    }
}

/** Turns the remote file name into one safe local path segment (never a path traversal). */
internal fun safeDownloadFileName(path: String): String {
    val pathOnly = if (path.startsWith("http://", ignoreCase = true) ||
        path.startsWith("https://", ignoreCase = true)
    ) {
        path.substringBefore('#').substringBefore('?')
    } else {
        path
    }
    val raw = pathOnly.substringAfterLast('/').ifBlank { "download" }
    val cleaned = buildString(raw.length) {
        for (ch in raw) {
            append(if (ch.isISOControl() || ch in "\\/:*?\"<>|") '_' else ch)
        }
    }.trim().trimEnd('.').take(180)
    return cleaned.ifBlank { "download" }
}

/**
 * Picks the local file name for a download attempt. Remote sources keep using their path;
 * direct HTTP links use response-header hints (Content-Disposition / Content-Type) before falling
 * back to the URL path, display name, or a generic `video` base, and always keep a video extension
 * when one can be determined.
 */
internal fun resolveLocalFileName(
    sourceType: String,
    path: String,
    displayName: String?,
    snapshot: RangeReaderSnapshot,
): String {
    if (sourceType != DownloadSourceKind.HTTP_URL.name) return safeDownloadFileName(path)
    val extension = normalizeExtension(snapshot.suggestedExtension)
    val headerName = snapshot.suggestedFileName
        ?.takeIf { it.isNotBlank() }
        ?.let { safeDownloadFileName(it) }
    val urlName = urlPathFileName(path)
    val display = displayName?.takeIf { it.isNotBlank() }?.let { safeDownloadFileName(it) }
    val base = headerName ?: urlName ?: display ?: DEFAULT_DIRECT_FILE_NAME
    return ensureVideoExtension(base, extension)
}

private fun urlPathFileName(path: String): String? {
    val clean = path.substringBefore('#').substringBefore('?')
    val name = clean.substringAfterLast('/')
    return name.takeIf { it.isNotBlank() && !it.equals("download", ignoreCase = true) }
}

internal fun ensureVideoExtension(name: String, extension: String?): String {
    if (hasVideoExtension(name)) return name
    val ext = normalizeExtension(extension) ?: return name
    return "$name.$ext"
}

internal fun hasVideoExtension(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in KNOWN_VIDEO_EXTENSIONS

/** Rejects query-string fragments and raw URLs that some direct-link entries carry as titles. */
internal fun isMeaningfulDisplayName(name: String?): Boolean {
    val value = name?.trim().orEmpty()
    if (value.isEmpty()) return false
    if (value.startsWith("?")) return false
    if (value.contains("://")) return false
    if (value.length > 160) return false
    if (value.length > 20 && value.contains('&') && value.contains('=')) return false
    return true
}

private fun normalizeExtension(extension: String?): String? =
    extension?.trim()?.trimStart('.')?.lowercase()?.takeIf { ext ->
        ext.isNotEmpty() && ext.length <= 5 && ext.all { it.isLetterOrDigit() }
    }

private val KNOWN_VIDEO_EXTENSIONS = setOf(
    "mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "ts", "m2ts",
    "3gp", "wmv", "mpg", "mpeg", "ogv", "rmvb", "rm", "vob", "mts", "asf",
)

private const val DEFAULT_DIRECT_FILE_NAME = "video"

/** Sniffs common video container signatures so an extensionless file can still be named. */
internal fun inferVideoExtension(file: File): String? {
    if (!file.isFile) return null
    val header = ByteArray(512)
    val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(-1)
    if (read < 4) return null
    if (read >= 12 &&
        header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
        header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
    ) {
        val brand = String(header, 8, (read - 8).coerceAtMost(4), Charsets.ISO_8859_1)
        return if (brand.startsWith("3gp", ignoreCase = true) || brand.startsWith("3g2", ignoreCase = true)) {
            "3gp"
        } else {
            "mp4"
        }
    }
    if (header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
        header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
    ) {
        return "mkv"
    }
    if (read >= 12 &&
        header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
        header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
        header[8] == 'A'.code.toByte() && header[9] == 'V'.code.toByte() &&
        header[10] == 'I'.code.toByte()
    ) {
        return "avi"
    }
    if (read >= 3 &&
        header[0] == 'F'.code.toByte() && header[1] == 'L'.code.toByte() &&
        header[2] == 'V'.code.toByte()
    ) {
        return "flv"
    }
    if (header[0] == 0x47.toByte() && (read < 189 || header[188] == 0x47.toByte())) {
        return "ts"
    }
    return null
}

private fun describeError(t: Throwable): String =
    t.message?.takeIf { it.isNotBlank() }?.take(500) ?: t.javaClass.simpleName
