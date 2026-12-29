package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.download.DirectHttpRangeReader
import dev.gyro.core.data.download.DownloadRetryPolicy
import dev.gyro.core.data.download.ModelDownloadServiceLauncher
import dev.gyro.core.data.download.MultiPartDownloadRunner
import dev.gyro.core.data.download.RangeReaderSnapshot
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceAsrModelSpec
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.core.network.di.BaseHttpClient
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * 端侧离线 AI 字幕模型管理器：
 * 负责 Silero VAD 与 sherpa-onnx INT8 ASR 模型包的按需下载、断点续传、取消、本地导入与空间清理。
 */
interface AiSubtitleModelManager {
    val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>>
    val translationModelStates: StateFlow<Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>>
    val sileroVadInstalled: StateFlow<Boolean>

    fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File?
    fun resolveInstalledTranslationModel(id: OnDeviceTranslationModelId): File?
    fun resolveSileroVadFile(): File?

    suspend fun downloadSileroVad(): Result<File>
    suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File>
    fun enqueueModelDownload(id: OnDeviceAsrModelId)
    fun cancelDownload(id: OnDeviceAsrModelId)
    suspend fun importLocalArchive(id: OnDeviceAsrModelId, archiveStream: InputStream): Result<File>
    suspend fun deleteModel(id: OnDeviceAsrModelId): Long

    suspend fun downloadTranslationModel(id: OnDeviceTranslationModelId): Result<File>
    fun enqueueTranslationModelDownload(id: OnDeviceTranslationModelId)
    fun cancelTranslationDownload(id: OnDeviceTranslationModelId)
    suspend fun importLocalTranslationModel(
        id: OnDeviceTranslationModelId,
        fileStream: InputStream,
    ): Result<File>
    suspend fun deleteTranslationModel(id: OnDeviceTranslationModelId): Long

    fun hasActiveDownloads(): Boolean
    fun cancelAllDownloads()

    suspend fun clearAll(): Long
    suspend fun measureUsage(): Pair<Long, Int>

    /** Cache directory for extracted subtitle-track SRT files used by AI subtitle pretranslation. */
    fun subtitleTrackCacheDir(): File = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
}

internal data class ExpectedFileIntegrity(
    val sha256: String,
    val sizeBytes: Long? = null,
)

@Singleton
class DefaultAiSubtitleModelManager internal constructor(
    private val rootDir: File,
    httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val serviceLauncher: ModelDownloadServiceLauncher? = null,
    private val settingsRepository: SettingsRepository? = null,
) : AiSubtitleModelManager {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @BaseHttpClient httpClient: OkHttpClient,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        serviceLauncher: ModelDownloadServiceLauncher,
        settingsRepository: SettingsRepository,
    ) : this(
        rootDir = File(context.filesDir, MODELS_DIR_NAME),
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
        serviceLauncher = serviceLauncher,
        settingsRepository = settingsRepository,
    )

    private val downloadClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
        .callTimeout(0L, TimeUnit.SECONDS)
        .build()

    private val managerScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val vadMutex = Mutex()
    private val translationMutex = Mutex()
    private val modelMutexes = ConcurrentHashMap<OnDeviceAsrModelId, Mutex>()
    private val activeJobs = ConcurrentHashMap<OnDeviceAsrModelId, Job>()
    private val cancelledFlags = ConcurrentHashMap<OnDeviceAsrModelId, AtomicBoolean>()
    private val translationActiveJobs = ConcurrentHashMap<OnDeviceTranslationModelId, Job>()
    private val translationCancelledFlags = ConcurrentHashMap<OnDeviceTranslationModelId, AtomicBoolean>()

    private val _modelStates = MutableStateFlow(scanAllStates())
    override val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>> =
        _modelStates.asStateFlow()

    private val _translationModelStates = MutableStateFlow(scanTranslationStates())
    override val translationModelStates: StateFlow<Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>> =
        _translationModelStates.asStateFlow()

    private val _sileroVadInstalled = MutableStateFlow(installedCurrentSileroVad() != null)
    override val sileroVadInstalled: StateFlow<Boolean> = _sileroVadInstalled.asStateFlow()

    override fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File? {
        val dir = modelDirFor(id)
        if (!dir.isDirectory) return null
        return dir.takeIf { hasModelFiles(it) }
    }

    override fun resolveSileroVadFile(): File? {
        installedCurrentSileroVad()?.let { return it }
        val silero = File(rootDir, OnDeviceAsrModelCatalog.LEGACY_SILERO_VAD_FILE_NAME)
        return silero.takeIf { it.isFile && it.length() > MIN_VALID_VAD_BYTES }
    }

    private fun installedCurrentSileroVad(): File? =
        File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
            .takeIf { it.isFile && it.length() > MIN_VALID_VAD_BYTES }

    override fun resolveInstalledTranslationModel(id: OnDeviceTranslationModelId): File? {
        val file = translationModelFile(id)
        return file.takeIf { isValidGguf(it) }
    }

    override fun enqueueModelDownload(id: OnDeviceAsrModelId) {
        if (resolveInstalledModelDir(id) != null) return
        if (activeJobs[id]?.isActive == true) return
        // Optimistically publish Downloading before launching the background runner so the
        // service immediately sees an active task and stays alive.
        val spec = OnDeviceAsrModelCatalog.specFor(id)
        val existingBytes = measureExistingAsrBytes(id, spec.archiveFileName)
        updateState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
        serviceLauncher?.start()
        val job = managerScope.launch {
            try {
                val result = downloadModel(id)
                if (result.isSuccess) {
                    settingsRepository?.updateAiSubtitleSettings { it.copy(localModelId = id) }
                }
            } finally {
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
    }

    override fun cancelDownload(id: OnDeviceAsrModelId) {
        cancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(true)
        activeJobs.remove(id)?.cancel()
    }

    override fun hasActiveDownloads(): Boolean =
        _modelStates.value.values.any { it.isInFlight() } ||
            _translationModelStates.value.values.any { it.isInFlight() } ||
            activeJobs.values.any { it.isActive } ||
            translationActiveJobs.values.any { it.isActive }

    override fun cancelAllDownloads() {
        OnDeviceAsrModelId.entries.forEach { cancelDownload(it) }
        OnDeviceTranslationModelId.entries.forEach { cancelTranslationDownload(it) }
    }

    override suspend fun downloadSileroVad(): Result<File> = withContext(ioDispatcher) {
        vadMutex.withLock {
            try {
                Result.success(ensureSileroVadLocked())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                Result.failure(t)
            }
        }
    }

    override suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File> = withContext(ioDispatcher) {
        mutexFor(id).withLock {
            resolveInstalledModelDir(id)?.let { existing ->
                updateState(id, OnDeviceModelInstallState.Installed(dirSizeBytes(existing)))
                return@withLock Result.success(existing)
            }

            val spec = OnDeviceAsrModelCatalog.specFor(id)
            rootDir.mkdirs()
            val requiredMb = (spec.approxSizeMb * 2.2f).toLong().coerceAtLeast(spec.approxSizeMb.toLong())
            val usableSpace = rootDir.usableSpace
            if (usableSpace > 0L && usableSpace < requiredMb * 1024L * 1024L) {
                val msg = "存储空间不足（至少需要约 $requiredMb MB）"
                updateState(id, OnDeviceModelInstallState.Failed(msg))
                return@withLock Result.failure(IOException(msg))
            }
            val archivePart = File(rootDir, "${spec.archiveFileName}.part")
            val completedArchive = File(rootDir, "${spec.archiveFileName}.complete")
            val downloadWorkDir = asrDownloadWorkDir(id)
            val stagingDir = File(rootDir, "${id.name.lowercase()}_staging")
            val finalDir = modelDirFor(id)
            cancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(false)

            val existingBytes = measureExistingAsrBytes(id, spec.archiveFileName)
            updateState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))

            try {
                vadMutex.withLock { ensureSileroVadLocked(modelIdForCancel = id) }
                throwIfCancelled(id)

                tryHfDownload(id, spec, finalDir)?.let { installed -> return@withLock Result.success(installed) }
                ensureArchiveReady(id, spec, archivePart, completedArchive, downloadWorkDir)
                throwIfCancelled(id)

                installFromArchiveFile(id, archivePart, stagingDir, finalDir, deleteArchiveOnSuccess = true).also {
                    if (it.isSuccess) {
                        cleanupAfterArchiveInstall(id, completedArchive, downloadWorkDir)
                    }
                }
            } catch (ce: CancellationException) {
                stagingDir.deleteRecursively()
                updateState(id, OnDeviceModelInstallState.NotInstalled)
                throw ce
            } catch (t: Exception) {
                stagingDir.deleteRecursively()
                if (isCancelled(id)) {
                    updateState(id, OnDeviceModelInstallState.NotInstalled)
                    Result.failure(CancellationException("Download cancelled"))
                } else {
                    val reason = t.message ?: t::class.simpleName ?: "Download failed"
                    updateState(id, OnDeviceModelInstallState.Failed(reason))
                    Result.failure(t)
                }
            }
        }
    }

    override suspend fun importLocalArchive(
        id: OnDeviceAsrModelId,
        archiveStream: InputStream,
    ): Result<File> = withContext(ioDispatcher) {
        mutexFor(id).withLock {
            val spec = OnDeviceAsrModelCatalog.specFor(id)
            rootDir.mkdirs()
            cancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(false)
            val tempArchive = File(rootDir, "${spec.archiveFileName}.import.tmp")
            val archivePart = File(rootDir, "${spec.archiveFileName}.part")
            val stagingDir = File(rootDir, "${id.name.lowercase()}_staging")
            val finalDir = modelDirFor(id)

            try {
                updateState(id, OnDeviceModelInstallState.Extracting())
                val context = currentCoroutineContext()
                archiveStream.use { input ->
                    copyStreamToFile(input, tempArchive) {
                        if (!context.isActive) throw CancellationException("Import cancelled")
                        throwIfCancelled(id)
                    }
                }
                val result = installFromArchiveFile(
                    id = id,
                    archiveFile = tempArchive,
                    stagingDir = stagingDir,
                    finalDir = finalDir,
                    deleteArchiveOnSuccess = true,
                )
                if (result.isSuccess) {
                    archivePart.delete()
                    File(rootDir, "${spec.archiveFileName}.complete").delete()
                }
                result
            } catch (ce: CancellationException) {
                tempArchive.delete()
                stagingDir.deleteRecursively()
                updateState(id, OnDeviceModelInstallState.NotInstalled)
                throw ce
            } catch (t: Exception) {
                tempArchive.delete()
                stagingDir.deleteRecursively()
                val reason = t.message ?: t::class.simpleName ?: "Import failed"
                updateState(id, OnDeviceModelInstallState.Failed(reason))
                Result.failure(t)
            }
        }
    }

    override suspend fun deleteModel(id: OnDeviceAsrModelId): Long = withContext(ioDispatcher) {
        cancelDownload(id)
        mutexFor(id).withLock {
            val spec = OnDeviceAsrModelCatalog.specFor(id)
            val partFile = File(rootDir, "${spec.archiveFileName}.part")
            val workDir = asrDownloadWorkDir(id)
            val partBytes = (if (partFile.isFile) partFile.length() else 0L) +
                MultiPartDownloadRunner.measureDownloadedBytes(workDir)
            partFile.delete()
            File(rootDir, "${spec.archiveFileName}.complete").delete()
            MultiPartDownloadRunner.clearChunks(workDir)
            workDir.deleteRecursively()
            File(rootDir, "${id.name.lowercase()}_hf").deleteRecursively()
            File(rootDir, "${id.name.lowercase()}_hf_dl").deleteRecursively()

            val dir = modelDirFor(id)
            val freed = (if (dir.exists()) dirSizeBytes(dir) else 0L) + partBytes
            dir.deleteRecursively()
            updateState(id, OnDeviceModelInstallState.NotInstalled)
            freed
        }
    }

    override fun enqueueTranslationModelDownload(id: OnDeviceTranslationModelId) {
        if (resolveInstalledTranslationModel(id) != null) return
        if (translationActiveJobs[id]?.isActive == true) return
        val spec = OnDeviceTranslationModelCatalog.specFor(id)
        val existingBytes = measureExistingTranslationBytes(id, spec.fileName)
        updateTranslationState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
        serviceLauncher?.start()
        val job = managerScope.launch {
            try {
                downloadTranslationModel(id)
            } finally {
                translationActiveJobs.remove(id)
            }
        }
        translationActiveJobs[id] = job
    }

    override fun cancelTranslationDownload(id: OnDeviceTranslationModelId) {
        translationCancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(true)
        translationActiveJobs.remove(id)?.cancel()
    }

    override suspend fun downloadTranslationModel(
        id: OnDeviceTranslationModelId,
    ): Result<File> = withContext(ioDispatcher) {
        translationMutex.withLock {
            resolveInstalledTranslationModel(id)?.let { existing ->
                updateTranslationState(id, OnDeviceModelInstallState.Installed(existing.length()))
                return@withLock Result.success(existing)
            }
            val spec = OnDeviceTranslationModelCatalog.specFor(id)
            rootDir.mkdirs()
            val requiredMb = (spec.approxSizeMb * 1.25f).toLong().coerceAtLeast(spec.approxSizeMb.toLong())
            val usableSpace = rootDir.usableSpace
            if (usableSpace > 0L && usableSpace < requiredMb * 1024L * 1024L) {
                val msg = "存储空间不足（至少需要约 $requiredMb MB）"
                updateTranslationState(id, OnDeviceModelInstallState.Failed(msg))
                return@withLock Result.failure(IOException(msg))
            }
            val dir = translationDir(id).apply { mkdirs() }
            val part = File(dir, "${spec.fileName}.part")
            val finalFile = translationModelFile(id)
            translationCancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(false)
            val existingBytes = measureExistingTranslationBytes(id, spec.fileName)
            updateTranslationState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
            try {
                downloadUrlsWithEngine(
                    urls = spec.candidateUrls,
                    workDir = dir,
                    destFile = part,
                    integrity = ExpectedFileIntegrity(spec.sha256),
                    checkCancelled = { throwIfTranslationCancelled(id) },
                    isCancelled = { isTranslationCancelled(id) },
                    onProgress = { downloaded, total, speed ->
                        val progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                        updateTranslationState(id, OnDeviceModelInstallState.Downloading(progress, downloaded, total, speed))
                    },
                )
                throwIfTranslationCancelled(id)
                if (!isValidGguf(part)) {
                    part.delete()
                    throw IOException("Downloaded file is not a valid GGUF model")
                }
                finalFile.delete()
                if (!part.renameTo(finalFile)) {
                    part.copyTo(finalFile, overwrite = true)
                    part.delete()
                }
                MultiPartDownloadRunner.clearChunks(dir)
                updateTranslationState(id, OnDeviceModelInstallState.Installed(finalFile.length()))
                Result.success(finalFile)
            } catch (ce: CancellationException) {
                updateTranslationState(id, OnDeviceModelInstallState.NotInstalled)
                throw ce
            } catch (t: Exception) {
                if (isTranslationCancelled(id)) {
                    updateTranslationState(id, OnDeviceModelInstallState.NotInstalled)
                    Result.failure(CancellationException("Download cancelled"))
                } else {
                    val reason = t.message ?: t::class.simpleName ?: "Download failed"
                    updateTranslationState(id, OnDeviceModelInstallState.Failed(reason))
                    Result.failure(t)
                }
            }
        }
    }

    override suspend fun importLocalTranslationModel(
        id: OnDeviceTranslationModelId,
        fileStream: InputStream,
    ): Result<File> = withContext(ioDispatcher) {
        translationMutex.withLock {
            val spec = OnDeviceTranslationModelCatalog.specFor(id)
            rootDir.mkdirs()
            val requiredMb = (spec.approxSizeMb * 1.25f).toLong().coerceAtLeast(spec.approxSizeMb.toLong())
            val usableSpace = rootDir.usableSpace
            if (usableSpace > 0L && usableSpace < requiredMb * 1024L * 1024L) {
                val msg = "存储空间不足（至少需要约 $requiredMb MB）"
                updateTranslationState(id, OnDeviceModelInstallState.Failed(msg))
                return@withLock Result.failure(IOException(msg))
            }
            val dir = translationDir(id).apply { mkdirs() }
            val tempFile = File(dir, "${spec.fileName}.import.tmp")
            val finalFile = translationModelFile(id)
            try {
                updateTranslationState(id, OnDeviceModelInstallState.Extracting())
                fileStream.use { input -> copyStreamToFile(input, tempFile) }
                if (!isValidGguf(tempFile)) {
                    tempFile.delete()
                    throw IOException("Selected file is not a valid GGUF model")
                }
                finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                updateTranslationState(id, OnDeviceModelInstallState.Installed(finalFile.length()))
                Result.success(finalFile)
            } catch (ce: CancellationException) {
                tempFile.delete()
                updateTranslationState(id, OnDeviceModelInstallState.NotInstalled)
                throw ce
            } catch (t: Exception) {
                tempFile.delete()
                val reason = t.message ?: t::class.simpleName ?: "Import failed"
                updateTranslationState(id, OnDeviceModelInstallState.Failed(reason))
                Result.failure(t)
            }
        }
    }

    override suspend fun deleteTranslationModel(id: OnDeviceTranslationModelId): Long =
        withContext(ioDispatcher) {
            cancelTranslationDownload(id)
            translationMutex.withLock {
                val dir = translationDir(id)
                val freed = if (dir.exists()) dirSizeBytes(dir) else 0L
                dir.deleteRecursively()
                updateTranslationState(id, OnDeviceModelInstallState.NotInstalled)
                freed
            }
        }

    override suspend fun clearAll(): Long = withContext(ioDispatcher) {
        OnDeviceAsrModelId.entries.forEach { cancelDownload(it) }
        OnDeviceTranslationModelId.entries.forEach { cancelTranslationDownload(it) }
        vadMutex.withLock {
            translationMutex.withLock {
                val before = measureUsageLocked().first
                rootDir.deleteRecursively()
                _sileroVadInstalled.value = false
                _modelStates.value = OnDeviceAsrModelId.entries.associateWith { OnDeviceModelInstallState.NotInstalled }
                _translationModelStates.value = OnDeviceTranslationModelId.entries.associateWith { OnDeviceModelInstallState.NotInstalled }
                before
            }
        }
    }

    override suspend fun measureUsage(): Pair<Long, Int> = withContext(ioDispatcher) {
        vadMutex.withLock {
            measureUsageLocked()
        }
    }

    override fun subtitleTrackCacheDir(): File =
        File(rootDir, "subtitle_tracks").apply { mkdirs() }

    /**
     * Downloads every file of [spec] from its Hugging Face repo into `<id>_hf/` (resumable across
     * restarts, one multi-part transfer per file), then atomically moves it to [finalDir].
     */
    /**
     * Preferred path: unpacked files straight from HF-Mirror / Hugging Face, skipping the
     * multi-minute bzip2 extraction. Returns null when unavailable so the caller falls back to
     * the verified archive.
     */
    private suspend fun tryHfDownload(
        id: OnDeviceAsrModelId,
        spec: OnDeviceAsrModelSpec,
        finalDir: File,
    ): File? {
        if (spec.hfRepo == null || spec.hfFiles.isEmpty()) return null
        val outcome = runCatching { downloadFromHuggingFace(id, spec, finalDir) }
        outcome.exceptionOrNull()?.let { error ->
            if (error is CancellationException || isCancelled(id)) throw error
        }
        val installed = outcome.getOrNull()
        if (installed == null) {
            updateState(id, OnDeviceModelInstallState.Downloading(0f, 0L, 0L, 0L))
        }
        return installed
    }

    private suspend fun ensureArchiveReady(
        id: OnDeviceAsrModelId,
        spec: OnDeviceAsrModelSpec,
        archivePart: File,
        completedArchive: File,
        downloadWorkDir: File,
    ) {
        val hasVerifiedArchive = archivePart.isFile && completedArchive.isFile &&
            sha256Hex(archivePart).equals(spec.archiveSha256, ignoreCase = true)
        if (hasVerifiedArchive) return
        archivePart.delete()
        completedArchive.delete()
        downloadUrlsWithEngine(
            urls = spec.candidateUrls,
            workDir = downloadWorkDir,
            destFile = archivePart,
            integrity = ExpectedFileIntegrity(spec.archiveSha256),
            checkCancelled = { throwIfCancelled(id) },
            isCancelled = { isCancelled(id) },
            onProgress = { downloaded, total, speed ->
                val progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                updateState(id, OnDeviceModelInstallState.Downloading(progress, downloaded, total, speed))
            },
        )
        check(completedArchive.createNewFile()) { "Cannot mark downloaded archive complete" }
    }

    private fun cleanupAfterArchiveInstall(
        id: OnDeviceAsrModelId,
        completedArchive: File,
        downloadWorkDir: File,
    ) {
        completedArchive.delete()
        downloadWorkDir.deleteRecursively()
        File(rootDir, "${id.name.lowercase()}_hf").deleteRecursively()
        File(rootDir, "${id.name.lowercase()}_hf_dl").deleteRecursively()
    }

    private suspend fun downloadFromHuggingFace(
        id: OnDeviceAsrModelId,
        spec: OnDeviceAsrModelSpec,
        finalDir: File,
    ): File {
        val hfDir = File(rootDir, "${id.name.lowercase()}_hf").apply { mkdirs() }
        val workRoot = File(rootDir, "${id.name.lowercase()}_hf_dl")
        val files = spec.hfFiles
        val grandTotal = files.sumOf { it.sizeBytes }
        var completedBytes = 0L
        files.forEachIndexed { index, fileSpec ->
            throwIfCancelled(id)
            val path = fileSpec.path
            val expectedBytes = fileSpec.sizeBytes
            val target = File(hfDir, path)
            val cachedValid = target.isFile && target.length() == expectedBytes &&
                sha256Hex(target).equals(fileSpec.sha256, ignoreCase = true)
            if (cachedValid) {
                completedBytes += expectedBytes
                return@forEachIndexed
            }
            target.delete()
            target.parentFile?.mkdirs()
            val part = File(hfDir, "$path.part")
            val workDir = File(workRoot, index.toString())
            val baseBytes = completedBytes
            downloadUrlsWithEngine(
                urls = spec.hfFileUrls(path),
                workDir = workDir,
                destFile = part,
                integrity = ExpectedFileIntegrity(fileSpec.sha256, expectedBytes),
                checkCancelled = { throwIfCancelled(id) },
                isCancelled = { isCancelled(id) },
                onProgress = { downloaded, _, speed ->
                    val done = baseBytes + downloaded
                    val progress = if (grandTotal > 0L) (done.toFloat() / grandTotal).coerceIn(0f, 1f) else 0f
                    updateState(id, OnDeviceModelInstallState.Downloading(progress, done, grandTotal, speed))
                },
            )
            target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            workDir.deleteRecursively()
            completedBytes += expectedBytes
        }
        workRoot.deleteRecursively()
        finalDir.deleteRecursively()
        if (!hfDir.renameTo(finalDir)) {
            hfDir.copyRecursively(finalDir, overwrite = true)
            hfDir.deleteRecursively()
        }
        updateState(id, OnDeviceModelInstallState.Installed(dirSizeBytes(finalDir)))
        return finalDir
    }

    private suspend fun installFromArchiveFile(
        id: OnDeviceAsrModelId,
        archiveFile: File,
        stagingDir: File,
        finalDir: File,
        deleteArchiveOnSuccess: Boolean,
    ): Result<File> {
        updateState(id, OnDeviceModelInstallState.Extracting())
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        try {
            val context = currentCoroutineContext()
            var lastUpdate = 0L
            val progress = ModelArchiveProgress { read, total ->
                if (!context.isActive || isCancelled(id)) {
                    false
                } else {
                    val now = System.nanoTime()
                    if (lastUpdate == 0L || now - lastUpdate >= 150_000_000L || read == total) {
                        updateState(id, OnDeviceModelInstallState.Extracting(read, total))
                        lastUpdate = now
                    }
                    true
                }
            }
            val completed = if (ModelArchiveNative.available) {
                ModelArchiveNative.extract(archiveFile.absolutePath, stagingDir.absolutePath, progress)
            } else {
                extractTarBz2(archiveFile, stagingDir, progress::onProgress)
                true
            }
            if (!completed) throw CancellationException("Extraction cancelled")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Exception) {
            // 归档损坏时清理坏包，避免后续断点续传继续踩到损坏数据
            archiveFile.delete()
            throw t
        }
        flattenSingleRootIfNeeded(stagingDir)

        finalDir.deleteRecursively()
        if (!stagingDir.renameTo(finalDir)) {
            stagingDir.copyRecursively(finalDir, overwrite = true)
            stagingDir.deleteRecursively()
        }
        if (deleteArchiveOnSuccess) {
            archiveFile.delete()
        }

        val installedBytes = dirSizeBytes(finalDir)
        updateState(id, OnDeviceModelInstallState.Installed(installedBytes))
        return Result.success(finalDir)
    }

    private suspend fun ensureSileroVadLocked(modelIdForCancel: OnDeviceAsrModelId? = null): File {
        installedCurrentSileroVad()?.let { existing ->
            _sileroVadInstalled.value = true
            return existing
        }
        rootDir.mkdirs()
        val workDir = File(rootDir, "vad_dl")
        val target = File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
        val part = File(rootDir, "${OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME}.part")
        try {
            downloadUrlsWithEngine(
                urls = OnDeviceAsrModelCatalog.SILERO_VAD_CANDIDATE_URLS,
                workDir = workDir,
                destFile = part,
                integrity = ExpectedFileIntegrity(OnDeviceAsrModelCatalog.SILERO_VAD_SHA256),
                checkCancelled = { if (modelIdForCancel != null) throwIfCancelled(modelIdForCancel) },
                isCancelled = { modelIdForCancel != null && isCancelled(modelIdForCancel) },
                onProgress = { _, _, _ -> },
            )
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            _sileroVadInstalled.value = true
            return target
        } finally {
            workDir.deleteRecursively()
            if (part.exists() && target.exists()) {
                part.delete()
            }
        }
    }

    /**
     * Reuses the shared HTTP download engine ([DirectHttpRangeReader], [MultiPartDownloadRunner],
     * and [DownloadRetryPolicy]) across mirror fallback candidates. Each candidate must pass the
     * pinned SHA-256 check; a mismatched candidate's partial file and chunks are discarded so bytes
     * from different origins never mix.
     */
    internal suspend fun downloadUrlsWithEngine(
        urls: List<String>,
        workDir: File,
        destFile: File,
        integrity: ExpectedFileIntegrity,
        checkCancelled: () -> Unit = {},
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> },
    ) {
        var lastError: Throwable? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            checkCancelled()
            try {
                downloadSingleUrlWithEngine(url, workDir, destFile, integrity, checkCancelled, onProgress)
                verifySha256(destFile, integrity.sha256)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                destFile.delete()
                MultiPartDownloadRunner.clearChunks(workDir)
                if (isCancelled()) {
                    throw CancellationException("Download cancelled")
                }
                lastError = t
            }
        }
        throw lastError ?: IOException("All download URLs failed")
    }

    private suspend fun downloadSingleUrlWithEngine(
        url: String,
        workDir: File,
        destFile: File,
        integrity: ExpectedFileIntegrity,
        checkCancelled: () -> Unit,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        val reader = DirectHttpRangeReader(
            url = url,
            headers = emptyMap(),
            client = downloadClient,
            ioDispatcher = ioDispatcher,
        )
        val snapshot = probeWithRetry(reader)
        val totalBytes = snapshot.totalBytes
        if (integrity.sizeBytes != null && totalBytes > 0L && totalBytes != integrity.sizeBytes) {
            throw IOException("Size mismatch: expected ${integrity.sizeBytes}, got $totalBytes")
        }
        val speedTracker = SpeedProgressTracker(totalBytes, onProgress)

        val useMultiPart = snapshot.supportsRanges && totalBytes >= MultiPartDownloadRunner.DEFAULT_MIN_BYTES
        if (useMultiPart) {
            MultiPartDownloadRunner.downloadAndMerge(
                taskDir = workDir,
                targetPartFile = destFile,
                totalBytes = totalBytes,
                version = snapshot.version,
                reader = reader,
                onProgress = { downloaded ->
                    checkCancelled()
                    speedTracker.report(downloaded)
                },
            )
            speedTracker.flush(totalBytes)
            return
        }

        // Single-stream fallback with Range resume and retry backoff.
        MultiPartDownloadRunner.clearChunks(workDir)
        var attempt = 0
        while (true) {
            var existing = if (destFile.isFile) destFile.length() else 0L
            if (totalBytes > 0L && existing > totalBytes) {
                destFile.delete()
                existing = 0L
            }
            if (totalBytes > 0L && existing == totalBytes) {
                speedTracker.flush(totalBytes)
                return
            }
            try {
                var downloaded = existing
                FileOutputStream(destFile, existing > 0L).use { output ->
                    reader.read(offset = existing, length = Long.MAX_VALUE).collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        checkCancelled()
                        output.write(chunk)
                        downloaded += chunk.size
                        speedTracker.report(downloaded)
                    }
                    output.fd.sync()
                }
                speedTracker.flush(downloaded)
                if (totalBytes > 0L && downloaded < totalBytes) {
                    throw IOException("Download incomplete: $downloaded/$totalBytes")
                }
                return
            } catch (t: Throwable) {
                if (attempt >= DownloadRetryPolicy.MAX_RETRIES || !DownloadRetryPolicy.isRetryable(t)) {
                    throw t
                }
                attempt++
                delay(DownloadRetryPolicy.backoffMs(attempt))
            }
        }
    }

    private suspend fun probeWithRetry(reader: DirectHttpRangeReader): RangeReaderSnapshot {
        var attempt = 0
        while (true) {
            try {
                return reader.snapshot()
            } catch (t: Throwable) {
                if (attempt >= 1 || !DownloadRetryPolicy.isRetryable(t)) throw t
                attempt++
                delay(DownloadRetryPolicy.backoffMs(attempt))
            }
        }
    }

    private suspend fun verifySha256(file: File, expectedSha256: String) {
        if (!sha256Hex(file).equals(expectedSha256, ignoreCase = true)) {
            throw IOException("SHA-256 mismatch for ${file.name}")
        }
    }

    private suspend fun sha256Hex(file: File): String {
        if (!file.isFile) throw IOException("Missing downloaded file: ${file.name}")
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(HASH_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private class SpeedProgressTracker(
        private val totalBytes: Long,
        private val onProgress: (Long, Long, Long) -> Unit,
    ) {
        private var lastReportNs = System.nanoTime()
        private var lastReportedBytes = 0L
        private var lastSpeed = 0L

        fun report(downloaded: Long) {
            val nowNs = System.nanoTime()
            val elapsedNs = nowNs - lastReportNs
            if (elapsedNs < PROGRESS_INTERVAL_NS) return
            val delta = (downloaded - lastReportedBytes).coerceAtLeast(0L)
            lastSpeed = ((delta * NANOS_PER_SECOND) / elapsedNs).coerceAtLeast(0L)
            lastReportedBytes = downloaded
            lastReportNs = nowNs
            onProgress(downloaded, totalBytes, lastSpeed)
        }

        fun flush(downloaded: Long) {
            onProgress(downloaded, totalBytes, lastSpeed)
        }
    }

    internal fun extractTarBz2(
        archiveFile: File,
        destDir: File,
        progress: (Long, Long) -> Boolean = { _, _ -> true },
    ) {
        val canonicalDest = destDir.canonicalFile
        val total = archiveFile.length()
        var readBytes = 0L
        FileInputStream(archiveFile).use { fis ->
            val counted = object : FilterInputStream(fis) {
                private fun counted(n: Int): Int {
                    if (n > 0) readBytes += n
                    return n
                }
                override fun read(): Int {
                    val value = super.read()
                    if (value >= 0) counted(1)
                    return value
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    counted(`in`.read(b, off, len))
            }
            BufferedInputStream(counted, 256 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        extractTarEntries(tarIn, canonicalDest) {
                            if (!progress(readBytes.coerceAtMost(total), total)) {
                                throw CancellationException("Extraction cancelled")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun extractTarEntries(tarIn: TarArchiveInputStream, canonicalDest: File, checkProgress: () -> Unit) {
        var entry = tarIn.nextEntry
        while (entry != null) {
            val outFile = File(canonicalDest, entry.name).canonicalFile
            val destPrefix = canonicalDest.path + File.separator
            if (outFile.path != canonicalDest.path && !outFile.path.startsWith(destPrefix)) {
                throw IOException("Blocked tar path traversal entry: ${entry.name}")
            }
            if (entry.isDirectory) {
                outFile.mkdirs()
            } else {
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        checkProgress()
                        val n = tarIn.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
            entry = tarIn.nextEntry
        }
    }

    private fun copyStreamToFile(input: InputStream, outFile: File, checkCancelled: () -> Unit = {}) {
        FileOutputStream(outFile).use { out ->
            val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
            var read = input.read(buffer)
            while (read >= 0) {
                checkCancelled()
                out.write(buffer, 0, read)
                read = input.read(buffer)
            }
        }
    }

    private fun flattenSingleRootIfNeeded(dir: File) {
        val children = dir.listFiles()?.toList().orEmpty()
        if (children.size != 1) return
        val singleChild = children.first()
        if (!singleChild.isDirectory) return
        val nested = singleChild.listFiles()?.toList().orEmpty()
        for (item in nested) {
            val target = File(dir, item.name)
            if (!item.renameTo(target)) {
                item.copyRecursively(target, overwrite = true)
                item.deleteRecursively()
            }
        }
        singleChild.deleteRecursively()
    }

    private fun scanAllStates(): Map<OnDeviceAsrModelId, OnDeviceModelInstallState> {
        purgeRetiredModelDirs()
        return OnDeviceAsrModelId.entries.associateWith { id ->
            val installed = resolveInstalledModelDir(id)
            if (installed != null) {
                OnDeviceModelInstallState.Installed(dirSizeBytes(installed))
            } else {
                OnDeviceModelInstallState.NotInstalled
            }
        }
    }

    /** Deletes leftovers of models removed from the catalog (currently SenseVoice Small). */
    private fun purgeRetiredModelDirs() {
        if (!rootDir.isDirectory) return
        RETIRED_MODEL_DIR_NAMES.forEach { name ->
            val dir = File(rootDir, name)
            if (dir.exists()) runCatching { dir.deleteRecursively() }
        }
        rootDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(RETIRED_MODEL_ARCHIVE_PREFIX)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun measureUsageLocked(): Pair<Long, Int> {
        if (!rootDir.exists()) return 0L to 0
        val installedModels = OnDeviceAsrModelId.entries.count { resolveInstalledModelDir(it) != null } +
            OnDeviceTranslationModelId.entries.count { resolveInstalledTranslationModel(it) != null }
        val vadCount = if (resolveSileroVadFile() != null) 1 else 0
        return dirSizeBytes(rootDir) to (installedModels + vadCount)
    }

    private fun mutexFor(id: OnDeviceAsrModelId): Mutex =
        modelMutexes.computeIfAbsent(id) { Mutex() }

    private fun isCancelled(id: OnDeviceAsrModelId): Boolean =
        cancelledFlags[id]?.get() == true

    private fun throwIfCancelled(id: OnDeviceAsrModelId) {
        if (isCancelled(id)) {
            throw CancellationException("Download cancelled")
        }
    }

    private fun asrDownloadWorkDir(id: OnDeviceAsrModelId): File =
        File(rootDir, "${id.name.lowercase()}_dl")

    private fun measureExistingAsrBytes(id: OnDeviceAsrModelId, archiveFileName: String): Long {
        val partBytes = File(rootDir, "$archiveFileName.part").takeIf { it.isFile }?.length() ?: 0L
        return partBytes + MultiPartDownloadRunner.measureDownloadedBytes(asrDownloadWorkDir(id))
    }

    private fun measureExistingTranslationBytes(id: OnDeviceTranslationModelId, fileName: String): Long {
        val dir = translationDir(id)
        val partBytes = File(dir, "$fileName.part").takeIf { it.isFile }?.length() ?: 0L
        return partBytes + MultiPartDownloadRunner.measureDownloadedBytes(dir)
    }

    private fun modelDirFor(id: OnDeviceAsrModelId): File =
        File(rootDir, id.name.lowercase())

    private fun hasModelFiles(dir: File): Boolean =
        dir.walkTopDown().any {
            it.isFile && (it.name.endsWith(".onnx") || it.name.endsWith(".ort") || it.name == "tokens.txt")
        }

    private fun dirSizeBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun updateState(id: OnDeviceAsrModelId, state: OnDeviceModelInstallState) {
        _modelStates.update { current -> current + (id to state) }
    }

    private fun translationDir(id: OnDeviceTranslationModelId): File =
        File(rootDir, "translation_${id.name.lowercase()}")

    private fun translationModelFile(id: OnDeviceTranslationModelId): File =
        File(translationDir(id), OnDeviceTranslationModelCatalog.specFor(id).fileName)

    private fun isValidGguf(file: File): Boolean {
        if (!file.isFile || file.length() < MIN_VALID_GGUF_BYTES) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                input.read(magic) == 4 &&
                    magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun scanTranslationStates(): Map<OnDeviceTranslationModelId, OnDeviceModelInstallState> =
        OnDeviceTranslationModelId.entries.associateWith { id ->
            val installed = resolveInstalledTranslationModel(id)
            if (installed != null) {
                OnDeviceModelInstallState.Installed(installed.length())
            } else {
                OnDeviceModelInstallState.NotInstalled
            }
        }

    private fun updateTranslationState(
        id: OnDeviceTranslationModelId,
        state: OnDeviceModelInstallState,
    ) {
        _translationModelStates.update { current -> current + (id to state) }
    }

    private fun isTranslationCancelled(id: OnDeviceTranslationModelId): Boolean =
        translationCancelledFlags[id]?.get() == true

    private fun throwIfTranslationCancelled(id: OnDeviceTranslationModelId) {
        if (isTranslationCancelled(id)) {
            throw CancellationException("Download cancelled")
        }
    }

    private fun OnDeviceModelInstallState.isInFlight(): Boolean =
        this is OnDeviceModelInstallState.Downloading || this is OnDeviceModelInstallState.Extracting

    private companion object {
        const val MIN_VALID_GGUF_BYTES = 1L * 1024 * 1024
        const val MODELS_DIR_NAME = "ai_subtitle_models"
        const val MIN_VALID_VAD_BYTES = 100_000L
        const val DEFAULT_COPY_BUFFER_SIZE = 32 * 1024
        const val CONNECT_TIMEOUT_SEC = 8L
        const val READ_TIMEOUT_SEC = 20L
        const val PROGRESS_INTERVAL_NS = 200_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val HASH_BUFFER_SIZE = 128 * 1024
        val RETIRED_MODEL_DIR_NAMES = listOf(
            "sense_voice_int8",
            "sense_voice_int8_hf",
            "sense_voice_int8_hf_dl",
            "sense_voice_int8_dl",
            "sense_voice_int8_staging",
        )
        const val RETIRED_MODEL_ARCHIVE_PREFIX = "sherpa-onnx-sense-voice-"
    }
}
