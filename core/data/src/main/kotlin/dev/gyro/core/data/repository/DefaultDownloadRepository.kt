package dev.gyro.core.data.repository

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.download.DownloadRangeReader
import dev.gyro.core.data.download.DownloadRangeReaderFactory
import dev.gyro.core.data.download.DownloadHeaderCodec
import dev.gyro.core.data.download.DownloadRateLimiter
import dev.gyro.core.data.download.DownloadRetryPolicy
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.data.download.HlsDownloadEngine
import dev.gyro.core.data.download.InsufficientStorageException
import dev.gyro.core.data.download.MultiPartDownloadRunner
import dev.gyro.core.data.download.RangeReaderSnapshot
import dev.gyro.core.data.storage.measureDirectoryUsage
import dev.gyro.core.data.util.NetworkMonitor
import dev.gyro.core.database.dao.DownloadTaskDao
import dev.gyro.core.database.entity.DownloadTaskEntity
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadSourceKind
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.StreamUrlParser
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.toDownloadSourceKind
import dev.gyro.core.network.RemoteCredentialsCipher
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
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
    private val hlsEngine: HlsDownloadEngine,
    private val serviceLauncher: DownloadServiceLauncher,
    private val credentialsCipher: RemoteCredentialsCipher,
    private val settingsRepository: SettingsRepository,
    private val networkMonitor: NetworkMonitor,
    @ApplicationContext private val context: Context,
    private val clock: GyroClock,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : DownloadRepository {

    internal var availableBytesOverride: (() -> Long)? = null
    internal var freeSpaceMarginBytes: Long = FREE_SPACE_MARGIN_BYTES

    private val rateLimiter = DownloadRateLimiter(
        limitKbpsProvider = { settingsRepository.currentSettings?.downloadSpeedLimitKbps ?: 0 },
    )

    override val scheduleFailures: Flow<Unit>
        get() = serviceLauncher.scheduleFailures

    override fun isNetworkMetered(): Boolean = networkMonitor.currentState().isMetered

    override fun onDownloadPolicyChanged() {
        serviceLauncher.onPolicyChanged()
        if (shouldPauseForMetered()) {
            abortActive()
        } else {
            taskSignal.trySend(Unit)
            serviceLauncher.start()
        }
    }

    private fun shouldPauseForMetered(): Boolean =
        (settingsRepository.currentSettings?.downloadWifiOnly ?: false) &&
            networkMonitor.currentState().isMetered

    private val dispatchMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val taskSignal = Channel<Unit>(Channel.CONFLATED)
    private val drainingCount = AtomicInteger(0)

    private val isQueueActive: Boolean
        get() = drainingCount.get() > 0 || activeJobs.isNotEmpty()

    private val downloadsRoot: File
        get() = File(context.filesDir, DOWNLOADS_DIR)

    override fun observeTasks(): Flow<List<DownloadTask>> =
        dao.observeAll()
            .map { rows -> rows.map { it.toModel() } }
            .flowOn(ioDispatcher)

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

    override suspend fun probeHlsUrl(
        url: String,
        headers: Map<String, String>,
    ): HlsProbeResult = hlsEngine.probe(url.trim(), DownloadHeaderCodec.sanitize(headers))

    override suspend fun enqueueHlsUrl(
        url: String,
        variantUrl: String?,
        displayName: String,
        estimatedBytes: Long,
        headers: Map<String, String>,
        replaceExisting: Boolean,
    ): DownloadTask {
        val trimmedUrl = url.trim()
        require(
            trimmedUrl.startsWith("http://", ignoreCase = true) ||
                trimmedUrl.startsWith("https://", ignoreCase = true)
        ) {
            "Only HTTP(S) HLS URLs are supported"
        }
        val sanitized = DownloadHeaderCodec.sanitize(headers)
        val plain = sanitized.filterKeys { !DownloadHeaderCodec.isSensitive(it) }
        val sensitive = sanitized.filterKeys { DownloadHeaderCodec.isSensitive(it) }
        val credentialCipher = if (sensitive.isEmpty()) {
            null
        } else {
            credentialsCipher.encryptPrefixed(DownloadHeaderCodec.encode(sensitive).orEmpty())
        }
        val sidecarVariant = variantUrl?.trim()?.takeIf { it.isNotEmpty() && it != trimmedUrl }
        return enqueueTask(
            sourceId = "",
            sourceKind = DownloadSourceKind.HTTP_URL,
            path = trimmedUrl,
            displayName = displayName.trim().takeIf { isMeaningfulDisplayName(it) },
            totalBytes = estimatedBytes,
            requestHeadersJson = DownloadHeaderCodec.encode(plain),
            credentialHeadersCipher = credentialCipher,
            hlsVariantUrl = sidecarVariant,
            forceHls = true,
            replaceExisting = replaceExisting,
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
        hlsVariantUrl: String? = null,
        forceHls: Boolean = false,
        replaceExisting: Boolean = false,
    ): DownloadTask = withContext(ioDispatcher) {
        require(path.isNotBlank()) { "Download path must not be blank" }
        val existing = dao.findByRemote(sourceId, path)
        if (existing != null) {
            if (replaceExisting) {
                activeJobs[existing.id]?.cancel()
                dao.deleteById(existing.id)
                File(downloadsRoot, existing.id).deleteRecursively()
            } else {
                if (existing.status == DownloadStatus.FAILED.name) {
                    val existingDir = File(downloadsRoot, existing.id)
                    if (hlsVariantUrl != null) {
                        hlsEngine.saveSelectedVariant(existingDir, hlsVariantUrl)
                    } else if (forceHls) {
                        File(existingDir, "hls").mkdirs()
                    }
                    dao.requeue(existing.id, clock.nowEpochMs())
                    taskSignal.trySend(Unit)
                    serviceLauncher.start()
                    return@withContext dao.getById(existing.id)?.toModel() ?: existing.toModel()
                }
                return@withContext existing.toModel()
            }
        }
        val now = clock.nowEpochMs()
        val id = UUID.randomUUID().toString()
        val taskDir = File(downloadsRoot, id)
        if (hlsVariantUrl != null) {
            hlsEngine.saveSelectedVariant(taskDir, hlsVariantUrl)
        } else if (forceHls) {
            File(taskDir, "hls").mkdirs()
        }
        val entity = DownloadTaskEntity(
            id = id,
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
        taskSignal.trySend(Unit)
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
        activeJobs[id]?.cancel()
        val part = partFile(task)
        val taskDir = File(downloadsRoot, task.id)
        if (part.exists()) {
            dao.updateDownloadedBytes(id, part.length(), clock.nowEpochMs())
        } else if (MultiPartDownloadRunner.hasChunks(taskDir)) {
            dao.updateDownloadedBytes(id, MultiPartDownloadRunner.measureDownloadedBytes(taskDir), clock.nowEpochMs())
        } else if (isHlsTask(task)) {
            val hlsBytes = hlsEngine.measureDownloadedBytes(taskDir)
            if (hlsBytes > 0L) {
                dao.updateDownloadedBytes(id, hlsBytes, clock.nowEpochMs())
            }
        }
    }

    override suspend fun resume(id: String) = withContext(ioDispatcher) {
        val task = dao.getById(id) ?: return@withContext
        val now = clock.nowEpochMs()
        when (task.status) {
            DownloadStatus.PAUSED.name, DownloadStatus.FAILED.name -> {
                dao.requeue(id, now)
                taskSignal.trySend(Unit)
                serviceLauncher.start()
            }
            DownloadStatus.QUEUED.name -> {
                taskSignal.trySend(Unit)
                serviceLauncher.start()
            }
            else -> Unit
        }
    }

    override suspend fun remove(id: String): Unit = withContext(ioDispatcher) {
        activeJobs[id]?.cancel()
        dao.deleteById(id)
        File(downloadsRoot, id).deleteRecursively()
    }

    override suspend fun recoverInterrupted(): Int = withContext(ioDispatcher) {
        repairCompletedFileNames()
        if (isQueueActive) return@withContext 0
        if (!settingsRepository.settings.first().downloadAutoResume) {
            dao.pauseInterrupted(clock.nowEpochMs())
            return@withContext 0
        }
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
            if (file.name.endsWith(".m3u8", ignoreCase = true)) {
                repairLegacyHlsSegmentExtensions(file.parentFile ?: continue)
                continue
            }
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

    /**
     * Migrates legacy `.seg` segment references in completed HLS directories to standard multimedia
     * extensions (`.m4s` / `.vtt` / `.ts`) accepted by FFmpeg's HLS demuxer allowlist.
     */
    private fun repairLegacyHlsSegmentExtensions(taskDir: File) {
        val hlsDir = File(taskDir, HlsDownloadEngine.HLS_DIR)
        if (!hlsDir.isDirectory) return
        val manifests = listOf("video.m3u8", "audio.m3u8", "subs.m3u8")
        for (manifestName in manifests) {
            val manifest = File(taskDir, manifestName)
            if (!manifest.isFile) continue
            val text = runCatching { manifest.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            if (!text.contains(".seg")) continue
            val targetExt = when {
                manifestName.startsWith("subs") -> "vtt"
                text.contains("#EXT-X-MAP:") -> "m4s"
                else -> "ts"
            }
            val updated = buildString(text.length) {
                for (line in text.lines()) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("${HlsDownloadEngine.HLS_DIR}/") && trimmed.endsWith(".seg")) {
                        val oldFile = File(taskDir, trimmed)
                        val newRel = trimmed.removeSuffix(".seg") + ".$targetExt"
                        val newFile = File(taskDir, newRel)
                        if (oldFile.isFile && !newFile.exists()) {
                            oldFile.renameTo(newFile)
                        }
                        appendLine(if (newFile.isFile) newRel else line)
                    } else {
                        appendLine(line)
                    }
                }
            }.trimEnd() + "\n"
            runCatching { manifest.writeText(updated, Charsets.UTF_8) }
        }
    }

    override suspend fun requeueInterrupted(): Int = withContext(ioDispatcher) {
        if (isQueueActive) return@withContext 0
        if (!settingsRepository.settings.first().downloadAutoResume) {
            dao.pauseInterrupted(clock.nowEpochMs())
            return@withContext 0
        }
        dao.recoverInterrupted(clock.nowEpochMs())
    }

    override suspend fun hasActiveDownloads(): Boolean = withContext(ioDispatcher) {
        dao.activeCount() > 0
    }

    override suspend fun findCompletedLocalPath(uriString: String): String? = withContext(ioDispatcher) {
        val trimmed = uriString.trim()
        if (trimmed.isEmpty()) return@withContext null
        val (sourceId, path) = when {
            RemoteUri.isRemoteUri(trimmed) -> {
                val sid = RemoteUri.sourceId(trimmed) ?: return@withContext null
                val remotePath = RemoteUri.path(trimmed) ?: return@withContext null
                sid to remotePath
            }
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> "" to trimmed
            else -> return@withContext null
        }
        val task = dao.findByRemote(sourceId, path) ?: return@withContext null
        val localPath = task.localPath ?: return@withContext null
        if (task.status == DownloadStatus.COMPLETED.name && localPath.isNotBlank() && File(localPath).isFile) {
            localPath
        } else {
            null
        }
    }

    override suspend fun exportToPublicDownloads(id: String): Result<String> = withContext(ioDispatcher) {
        runCatching {
            val task = dao.getById(id) ?: throw IOException("Download task not found")
            if (task.status != DownloadStatus.COMPLETED.name) {
                throw IOException("Download task is not completed")
            }
            val localPath = task.localPath?.takeIf { it.isNotBlank() }
                ?: throw IOException("Local file path is missing")
            val sourceFile = File(localPath)
            if (!sourceFile.isFile) {
                throw IOException("Local file does not exist")
            }
            if (sourceFile.name.endsWith(".m3u8", ignoreCase = true)) {
                throw IOException("Multi-file HLS downloads cannot be exported as a single file")
            }
            val exportName = sourceFile.name
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, exportName)
                put(MediaStore.Downloads.MIME_TYPE, guessVideoMimeType(exportName))
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Gyro")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Failed to create MediaStore download entry")
            try {
                val out = resolver.openOutputStream(itemUri)
                    ?: throw IOException("Failed to open destination stream")
                out.use { output ->
                    sourceFile.inputStream().use { input -> input.copyTo(output) }
                }
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(itemUri, null, null) }
                throw t
            }
            exportName
        }
    }

    override fun measureOfflineUsage(): Pair<Long, Int> = measureDirectoryUsage(downloadsRoot)

    override suspend fun measureAvailableBytes(): Long = withContext(ioDispatcher) {
        availableBytesOverride?.invoke()
            ?: runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
    }

    private fun guessVideoMimeType(fileName: String): String =
        VideoFileTypes.videoMimeTypeForFileNameOrNull(fileName) ?: "video/*"

    override fun abortActive() {
        activeJobs.values.toList().forEach { it.cancel() }
    }

    override suspend fun runPending() = withContext(ioDispatcher) {
        drainingCount.incrementAndGet()
        try {
            coroutineScope {
                val policyWatcher = launch {
                    combine(
                        networkMonitor.isMetered,
                        settingsRepository.settings.map { it.downloadWifiOnly }.distinctUntilChanged(),
                    ) { metered, wifiOnly -> metered && wifiOnly }
                        .distinctUntilChanged()
                        .collect { pausedForMetered ->
                            if (pausedForMetered) {
                                requeueActiveAndAbort()
                                serviceLauncher.onPolicyChanged()
                            }
                            taskSignal.trySend(Unit)
                        }
                }
                try {
                    while (currentCoroutineContext().isActive) {
                        val claimedId = claimNextQueuedTask()
                        if (claimedId != null) {
                            launchTask(claimedId)
                            continue
                        }
                        if (activeJobs.isEmpty()) break
                        taskSignal.receive()
                    }
                } finally {
                    policyWatcher.cancel()
                }
            }
        } finally {
            drainingCount.decrementAndGet()
        }
    }

    private suspend fun requeueActiveAndAbort() {
        val ids = activeJobs.keys.toList()
        val now = clock.nowEpochMs()
        for (id in ids) {
            dao.requeue(id, now)
            activeJobs[id]?.cancel()
        }
    }

    private suspend fun claimNextQueuedTask(): String? = dispatchMutex.withLock {
        if (shouldPauseForMetered()) return@withLock null
        val maxConcurrent = (
            settingsRepository.currentSettings?.downloadMaxConcurrentTasks ?: MAX_CONCURRENT_TASKS
            ).coerceIn(
            UserSettings.MIN_DOWNLOAD_CONCURRENT_TASKS,
            UserSettings.MAX_DOWNLOAD_CONCURRENT_TASKS,
        )
        if (activeJobs.size >= maxConcurrent) return@withLock null
        while (true) {
            val next = dao.nextByStatus(DownloadStatus.QUEUED.name) ?: return@withLock null
            if (activeJobs.containsKey(next.id)) return@withLock null
            if (dao.claimQueued(next.id, clock.nowEpochMs()) != 0) return@withLock next.id
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private fun CoroutineScope.launchTask(taskId: String) {
        val child = launch(start = CoroutineStart.LAZY) {
            try {
                execute(taskId)
            } finally {
                activeJobs.remove(taskId)
                taskSignal.trySend(Unit)
            }
        }
        activeJobs[taskId] = child
        child.start()
    }

    private suspend fun execute(taskId: String) {
        val task = dao.getById(taskId) ?: return
        if (task.status != DownloadStatus.DOWNLOADING.name) return
        if (DownloadSourceKind.entries.none { it.name == task.sourceType }) {
            failTask(task.id, "Unknown source type: ${task.sourceType}")
            return
        }
        if (isHlsTask(task)) {
            executeHls(task)
            return
        }
        var state: DownloadAttempt? = null
        try {
            var attemptNumber = 0
            while (true) {
                try {
                    val reader = openReader(task)
                    val snapshot = reader.snapshot()
                    val attempt = state ?: prepareAttempt(task, snapshot) ?: return
                    state = attempt
                    ensureEnoughSpace(
                        expectedTotalBytes = if (snapshot.totalBytes > 0L) snapshot.totalBytes else attempt.total,
                        alreadyDownloadedBytes = attempt.downloaded,
                    )
                    runRemote(task, attempt, reader, snapshot)
                    break
                } catch (t: Throwable) {
                    if (attemptNumber >= DownloadRetryPolicy.MAX_RETRIES ||
                        !DownloadRetryPolicy.isRetryable(t)
                    ) {
                        throw t
                    }
                    state?.let { persistPartialProgress(task, it) }
                    attemptNumber++
                    delay(DownloadRetryPolicy.backoffMs(attemptNumber))
                }
            }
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

    private fun isHlsTask(task: DownloadTaskEntity): Boolean {
        if (task.sourceType != DownloadSourceKind.HTTP_URL.name) return false
        if (StreamUrlParser.isHlsPlaylistUrl(task.path)) return true
        val taskDir = File(downloadsRoot, task.id)
        return hlsEngine.readSelectedVariant(taskDir) != null || File(taskDir, "hls").isDirectory
    }

    private suspend fun ensureEnoughSpace(expectedTotalBytes: Long, alreadyDownloadedBytes: Long) {
        if (expectedTotalBytes <= 0L) return
        val remaining = (expectedTotalBytes - alreadyDownloadedBytes).coerceAtLeast(0L)
        if (remaining <= 0L) return
        val available = measureAvailableBytes()
        if (available <= 0L) return
        val margin = freeSpaceMarginBytes.coerceAtLeast(0L)
        if (remaining + margin > available) {
            throw InsufficientStorageException(
                "Insufficient storage space (need ${remaining + margin} bytes, available $available bytes)",
            )
        }
    }

    private suspend fun executeHls(task: DownloadTaskEntity) {
        val taskDir = File(downloadsRoot, task.id).apply { mkdirs() }
        try {
            ensureEnoughSpace(
                expectedTotalBytes = task.totalBytes,
                alreadyDownloadedBytes = hlsEngine.measureDownloadedBytes(taskDir),
            )
            val outcome = hlsEngine.download(
                taskDir = taskDir,
                playlistUrl = task.path,
                displayName = task.displayName,
                headers = loadTaskHeaders(task),
                initialEstimatedBytes = task.totalBytes,
                rateLimiter = rateLimiter,
                onProgress = { progress ->
                    dao.updateProgress(
                        task.id,
                        progress.downloadedBytes,
                        progress.estimatedTotalBytes,
                        null,
                        null,
                        clock.nowEpochMs(),
                    )
                },
            )
            val now = clock.nowEpochMs()
            val isManifestOutput = outcome.finalFile.name.endsWith(".m3u8", ignoreCase = true)
            if (!isManifestOutput && task.displayName.isNullOrBlank() && hasVideoExtension(outcome.finalFile.name)) {
                dao.fillDisplayName(task.id, outcome.finalFile.name, now)
            }
            dao.markCompleted(
                id = task.id,
                totalBytes = outcome.totalBytes,
                downloadedBytes = outcome.downloadedBytes,
                localPath = outcome.finalFile.absolutePath,
                now = now,
            )
        } catch (ce: CancellationException) {
            persistHlsPartialProgress(task, taskDir)
            throw ce
        } catch (e: Exception) {
            persistHlsPartialProgress(task, taskDir)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                dao.setStatusWithError(task.id, DownloadStatus.FAILED.name, describeError(e), clock.nowEpochMs())
            }
        }
    }

    private suspend fun persistHlsPartialProgress(task: DownloadTaskEntity, taskDir: File) {
        withContext(NonCancellable) {
            val downloaded = hlsEngine.measureDownloadedBytes(taskDir)
            if (downloaded > 0L) {
                try {
                    dao.updateProgress(
                        task.id,
                        downloaded,
                        maxOf(task.totalBytes, downloaded),
                        null,
                        null,
                        clock.nowEpochMs(),
                    )
                } catch (_: Exception) {
                    // Progress persistence is best effort on cancellation/error paths.
                }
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
        val hasChunks = !partFile.exists() && MultiPartDownloadRunner.hasChunks(taskDir)
        state.downloaded = when {
            partFile.exists() -> partFile.length()
            hasChunks -> MultiPartDownloadRunner.measureDownloadedBytes(taskDir)
            else -> 0L
        }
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

        val taskDir = state.partFile.parentFile ?: File(downloadsRoot, task.id)
        val useMultiPart = MultiPartDownloadRunner.hasMatchingChunks(taskDir, snapshot.totalBytes, snapshot.version) ||
            (
                state.downloaded == 0L &&
                    snapshot.supportsRanges &&
                    snapshot.totalBytes >= MultiPartDownloadRunner.DEFAULT_MIN_BYTES
                )
        if (useMultiPart) {
            MultiPartDownloadRunner.downloadAndMerge(
                taskDir = taskDir,
                targetPartFile = state.partFile,
                totalBytes = state.total,
                version = state.version,
                reader = reader,
                rateLimiter = rateLimiter,
                onProgress = { bytes ->
                    state.downloaded = bytes
                    reportProgressIfDue(task, state)
                },
            )
            completeTask(task.id, state, clock.nowEpochMs())
            return
        }

        val length = if (state.total > 0L) state.total - state.downloaded else Long.MAX_VALUE
        FileOutputStream(state.partFile, state.downloaded > 0L).use { output ->
            reader.read(state.downloaded, length).collect { chunk ->
                rateLimiter.acquire(chunk.size)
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
        state.partFile.parentFile?.let { MultiPartDownloadRunner.clearChunks(it) }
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
            val taskDir = state.partFile.parentFile
            val actual = when {
                state.partFile.exists() -> state.partFile.length()
                taskDir != null && MultiPartDownloadRunner.hasChunks(taskDir) ->
                    MultiPartDownloadRunner.measureDownloadedBytes(taskDir)
                else -> state.downloaded
            }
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
        const val MAX_CONCURRENT_TASKS = 3
        const val PROGRESS_BYTES = 1024L * 1024L
        const val PROGRESS_INTERVAL_MS = 500L
        const val FREE_SPACE_MARGIN_BYTES = 50L * 1024L * 1024L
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
    return detectIsoBmffExtension(header, read)
        ?: when {
            header.matchesBytes(0, 0x1A, 0x45, 0xDF, 0xA3) -> "mkv"
            read >= 12 && header.matchesAscii(0, "RIFF") && header.matchesAscii(8, "AVI") -> "avi"
            header.matchesAscii(0, "FLV") -> "flv"
            header[0] == 0x47.toByte() && (read < 189 || header[188] == 0x47.toByte()) -> "ts"
            else -> null
        }
}

private fun detectIsoBmffExtension(header: ByteArray, read: Int): String? {
    if (read < 12 || !header.matchesAscii(4, "ftyp")) return null
    val brand = String(header, 8, (read - 8).coerceAtMost(4), Charsets.ISO_8859_1)
    val is3gp = brand.startsWith("3gp", ignoreCase = true) || brand.startsWith("3g2", ignoreCase = true)
    return if (is3gp) "3gp" else "mp4"
}

private fun ByteArray.matchesAscii(offset: Int, text: String): Boolean {
    if (offset + text.length > size) return false
    return text.indices.all { i -> this[offset + i] == text[i].code.toByte() }
}

private fun ByteArray.matchesBytes(offset: Int, vararg bytes: Int): Boolean {
    if (offset + bytes.size > size) return false
    return bytes.indices.all { i -> this[offset + i] == bytes[i].toByte() }
}

private fun describeError(t: Throwable): String =
    t.message?.takeIf { it.isNotBlank() }?.take(500) ?: t.javaClass.simpleName
