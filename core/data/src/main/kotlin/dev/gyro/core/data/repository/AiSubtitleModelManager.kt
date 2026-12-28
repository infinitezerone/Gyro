package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.download.DownloadServiceLauncher
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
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
}

@Singleton
class DefaultAiSubtitleModelManager internal constructor(
    private val rootDir: File,
    httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val serviceLauncher: DownloadServiceLauncher? = null,
    private val settingsRepository: SettingsRepository? = null,
) : AiSubtitleModelManager {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @BaseHttpClient httpClient: OkHttpClient,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        serviceLauncher: DownloadServiceLauncher,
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
    private val activeCalls = ConcurrentHashMap<OnDeviceAsrModelId, Call>()
    private val cancelledFlags = ConcurrentHashMap<OnDeviceAsrModelId, AtomicBoolean>()
    private val translationActiveJobs = ConcurrentHashMap<OnDeviceTranslationModelId, Job>()
    private val translationActiveCalls = ConcurrentHashMap<OnDeviceTranslationModelId, Call>()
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
        val existingBytes = File(rootDir, "${spec.archiveFileName}.part")
            .takeIf { it.isFile }?.length() ?: 0L
        updateState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
        serviceLauncher?.startUnrestricted()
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
        activeCalls[id]?.cancel()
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
            val stagingDir = File(rootDir, "${id.name.lowercase()}_staging")
            val finalDir = modelDirFor(id)
            cancelledFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(false)

            val existingBytes = if (archivePart.isFile) archivePart.length() else 0L
            updateState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))

            try {
                vadMutex.withLock { ensureSileroVadLocked(modelIdForCancel = id) }
                throwIfCancelled(id)

                if (!archivePart.isFile || !completedArchive.isFile) {
                    completedArchive.delete()
                    downloadWithMirrorFallback(
                        urls = spec.candidateUrls,
                        destFile = archivePart,
                        modelId = id,
                        onProgress = { downloaded, total, speed ->
                            val progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                            updateState(id, OnDeviceModelInstallState.Downloading(progress, downloaded, total, speed))
                        },
                    )
                    check(completedArchive.createNewFile()) { "Cannot mark downloaded archive complete" }
                }
                throwIfCancelled(id)

                installFromArchiveFile(id, archivePart, stagingDir, finalDir, deleteArchiveOnSuccess = true).also {
                    if (it.isSuccess) completedArchive.delete()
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
            } finally {
                activeCalls.remove(id)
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
            val partBytes = if (partFile.isFile) partFile.length() else 0L
            partFile.delete()
            File(rootDir, "${spec.archiveFileName}.complete").delete()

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
        val existingBytes = File(translationDir(id), "${spec.fileName}.part")
            .takeIf { it.isFile }?.length() ?: 0L
        updateTranslationState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
        serviceLauncher?.startUnrestricted()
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
        translationActiveCalls[id]?.cancel()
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
            val existingBytes = if (part.isFile) part.length() else 0L
            updateTranslationState(id, OnDeviceModelInstallState.Downloading(0f, existingBytes, 0L, 0L))
            try {
                downloadTranslationWithMirrorFallback(spec.candidateUrls, part, id) { downloaded, total, speed ->
                    val progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                    updateTranslationState(id, OnDeviceModelInstallState.Downloading(progress, downloaded, total, speed))
                }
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
            } finally {
                translationActiveCalls.remove(id)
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

    private fun ensureSileroVadLocked(modelIdForCancel: OnDeviceAsrModelId? = null): File {
        installedCurrentSileroVad()?.let { existing ->
            _sileroVadInstalled.value = true
            return existing
        }
        rootDir.mkdirs()
        val target = File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
        val part = File(rootDir, "${OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME}.part")
        try {
            downloadWithMirrorFallback(
                urls = OnDeviceAsrModelCatalog.SILERO_VAD_CANDIDATE_URLS,
                destFile = part,
                modelId = modelIdForCancel,
                onProgress = { _, _, _ -> },
            )
            val digest = MessageDigest.getInstance("SHA-256").digest(part.readBytes())
                .joinToString("") { "%02x".format(it) }
            if (digest != OnDeviceAsrModelCatalog.SILERO_VAD_SHA256) {
                part.delete()
                throw IOException("Silero VAD checksum mismatch")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            _sileroVadInstalled.value = true
            return target
        } finally {
            if (part.exists() && target.exists()) {
                part.delete()
            }
        }
    }

    private fun downloadWithMirrorFallback(
        urls: List<String>,
        destFile: File,
        modelId: OnDeviceAsrModelId?,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        var lastError: Throwable? = null
        for (url in urls) {
            if (modelId != null) throwIfCancelled(modelId)
            try {
                downloadSingleUrl(url, destFile, modelId, onProgress)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                if (modelId != null && isCancelled(modelId)) {
                    throw CancellationException("Download cancelled")
                }
                lastError = t
            }
        }
        throw lastError ?: IOException("All download URLs failed")
    }

    private fun downloadSingleUrl(
        url: String,
        destFile: File,
        modelId: OnDeviceAsrModelId?,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        val existingBytes = if (destFile.isFile) destFile.length() else 0L
        val requestBuilder = Request.Builder().url(url).get()
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }
        val call = downloadClient.newCall(requestBuilder.build())
        if (modelId != null) activeCalls[modelId] = call

        call.execute().use { response ->
            if (response.code == HTTP_RANGE_NOT_SATISFIABLE && existingBytes > 0L) {
                destFile.delete()
                downloadSingleUrl(url, destFile, modelId, onProgress)
                return
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading $url")
            }
            val body = response.body ?: throw IOException("Empty response body for $url")
            val append = response.code == HTTP_PARTIAL_CONTENT && existingBytes > 0L
            val baseOffset = if (append) existingBytes else 0L
            val contentLen = body.contentLength()
            val total = if (contentLen > 0L) baseOffset + contentLen else -1L

            streamToFileWithSpeed(
                input = body.byteStream(),
                destFile = destFile,
                append = append,
                baseOffset = baseOffset,
                total = total,
                modelId = modelId,
                onProgress = onProgress,
            )
        }
    }

    private fun downloadTranslationWithMirrorFallback(
        urls: List<String>,
        destFile: File,
        id: OnDeviceTranslationModelId,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        var lastError: Throwable? = null
        for (url in urls) {
            throwIfTranslationCancelled(id)
            try {
                downloadTranslationSingleUrl(url, destFile, id, onProgress)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                if (isTranslationCancelled(id)) {
                    throw CancellationException("Download cancelled")
                }
                lastError = t
            }
        }
        throw lastError ?: IOException("All download URLs failed")
    }

    private fun downloadTranslationSingleUrl(
        url: String,
        destFile: File,
        id: OnDeviceTranslationModelId,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        val existingBytes = if (destFile.isFile) destFile.length() else 0L
        val requestBuilder = Request.Builder().url(url).get()
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }
        val call = downloadClient.newCall(requestBuilder.build())
        translationActiveCalls[id] = call

        call.execute().use { response ->
            if (response.code == HTTP_RANGE_NOT_SATISFIABLE && existingBytes > 0L) {
                destFile.delete()
                downloadTranslationSingleUrl(url, destFile, id, onProgress)
                return
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading $url")
            }
            val body = response.body ?: throw IOException("Empty response body for $url")
            val append = response.code == HTTP_PARTIAL_CONTENT && existingBytes > 0L
            val baseOffset = if (append) existingBytes else 0L
            val contentLen = body.contentLength()
            val total = if (contentLen > 0L) baseOffset + contentLen else -1L

            streamToTranslationFile(
                input = body.byteStream(),
                destFile = destFile,
                append = append,
                baseOffset = baseOffset,
                total = total,
                id = id,
                onProgress = onProgress,
            )
        }
    }

    private fun streamToTranslationFile(
        input: InputStream,
        destFile: File,
        append: Boolean,
        baseOffset: Long,
        total: Long,
        id: OnDeviceTranslationModelId,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        input.use { stream ->
            FileOutputStream(destFile, append).use { output ->
                val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                var downloaded = baseOffset
                var windowBytes = 0L
                var lastReportNs = System.nanoTime()
                var lastSpeed = 0L

                onProgress(downloaded, total, 0L)
                var read = stream.read(buffer)
                while (read >= 0) {
                    throwIfTranslationCancelled(id)
                    output.write(buffer, 0, read)
                    downloaded += read
                    windowBytes += read

                    val nowNs = System.nanoTime()
                    val elapsedNs = nowNs - lastReportNs
                    if (elapsedNs >= PROGRESS_INTERVAL_NS) {
                        lastSpeed = ((windowBytes * NANOS_PER_SECOND) / elapsedNs).coerceAtLeast(0L)
                        onProgress(downloaded, total, lastSpeed)
                        lastReportNs = nowNs
                        windowBytes = 0L
                    }
                    read = stream.read(buffer)
                }
                onProgress(downloaded, total, lastSpeed)
                if (total > 0L && downloaded < total) {
                    throw IOException("Download incomplete: $downloaded/$total")
                }
            }
        }
    }

    private fun streamToFileWithSpeed(
        input: InputStream,
        destFile: File,
        append: Boolean,
        baseOffset: Long,
        total: Long,
        modelId: OnDeviceAsrModelId?,
        onProgress: (Long, Long, Long) -> Unit,
    ) {
        input.use { stream ->
            FileOutputStream(destFile, append).use { output ->
                val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                var downloaded = baseOffset
                var windowBytes = 0L
                var lastReportNs = System.nanoTime()
                var lastSpeed = 0L

                onProgress(downloaded, total, 0L)
                var read = stream.read(buffer)
                while (read >= 0) {
                    if (modelId != null) throwIfCancelled(modelId)
                    output.write(buffer, 0, read)
                    downloaded += read
                    windowBytes += read

                    val nowNs = System.nanoTime()
                    val elapsedNs = nowNs - lastReportNs
                    if (elapsedNs >= PROGRESS_INTERVAL_NS) {
                        lastSpeed = ((windowBytes * NANOS_PER_SECOND) / elapsedNs).coerceAtLeast(0L)
                        onProgress(downloaded, total, lastSpeed)
                        lastReportNs = nowNs
                        windowBytes = 0L
                    }
                    read = stream.read(buffer)
                }
                onProgress(downloaded, total, lastSpeed)
            }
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

    private fun scanAllStates(): Map<OnDeviceAsrModelId, OnDeviceModelInstallState> =
        OnDeviceAsrModelId.entries.associateWith { id ->
            val installed = resolveInstalledModelDir(id)
            if (installed != null) {
                OnDeviceModelInstallState.Installed(dirSizeBytes(installed))
            } else {
                OnDeviceModelInstallState.NotInstalled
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
        const val HTTP_PARTIAL_CONTENT = 206
        const val HTTP_RANGE_NOT_SATISFIABLE = 416
        const val PROGRESS_INTERVAL_NS = 200_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
