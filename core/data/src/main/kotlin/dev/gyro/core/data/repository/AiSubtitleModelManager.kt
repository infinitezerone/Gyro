package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.download.ModelDownloadServiceLauncher
import dev.gyro.core.data.download.MultiPartDownloadRunner
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceAsrModelSpec
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.core.network.di.BaseHttpClient
import java.io.File
import java.io.IOException
import java.io.InputStream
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

/**
 * On-device offline AI subtitle model manager:
 * handles on-demand download, resume, cancel, local import and cleanup of the Silero VAD and sherpa-onnx INT8 ASR model packages.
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

    private val downloader = AiSubtitleModelDownloader(downloadClient, ioDispatcher)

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
        return dir.takeIf { hasAsrModelFiles(it) }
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
        return file.takeIf { isValidGgufModelFile(it) }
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
                    copyStreamToModelFile(input, tempArchive) {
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
                if (!isValidGgufModelFile(part)) {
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
                fileStream.use { input -> copyStreamToModelFile(input, tempFile) }
                if (!isValidGgufModelFile(tempFile)) {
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
            downloader.sha256Hex(archivePart).equals(spec.archiveSha256, ignoreCase = true)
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
                downloader.sha256Hex(target).equals(fileSpec.sha256, ignoreCase = true)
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
            // Clean up the corrupted archive so later resumes do not keep hitting broken data
            archiveFile.delete()
            throw t
        }
        flattenSingleRootDirIfNeeded(stagingDir)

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

    internal suspend fun downloadUrlsWithEngine(
        urls: List<String>,
        workDir: File,
        destFile: File,
        integrity: ExpectedFileIntegrity,
        checkCancelled: () -> Unit = {},
        isCancelled: () -> Boolean = { false },
        onProgress: (Long, Long, Long) -> Unit = { _, _, _ -> },
    ) = downloader.downloadUrlsWithEngine(
        urls = urls,
        workDir = workDir,
        destFile = destFile,
        integrity = integrity,
        checkCancelled = checkCancelled,
        isCancelled = isCancelled,
        onProgress = onProgress,
    )

    internal fun extractTarBz2(
        archiveFile: File,
        destDir: File,
        progress: (Long, Long) -> Boolean = { _, _ -> true },
    ) = extractAiSubtitleTarBz2(archiveFile, destDir, progress)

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

    private fun updateState(id: OnDeviceAsrModelId, state: OnDeviceModelInstallState) {
        _modelStates.update { current -> current + (id to state) }
    }

    private fun translationDir(id: OnDeviceTranslationModelId): File =
        File(rootDir, "translation_${id.name.lowercase()}")

    private fun translationModelFile(id: OnDeviceTranslationModelId): File =
        File(translationDir(id), OnDeviceTranslationModelCatalog.specFor(id).fileName)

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
        const val MODELS_DIR_NAME = "ai_subtitle_models"
        const val MIN_VALID_VAD_BYTES = 100_000L
        const val CONNECT_TIMEOUT_SEC = 8L
        const val READ_TIMEOUT_SEC = 20L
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
