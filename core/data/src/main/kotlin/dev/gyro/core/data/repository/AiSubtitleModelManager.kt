package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.network.di.BaseHttpClient
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * 端侧离线 AI 字幕模型管理器：
 * 负责 Silero VAD 与 sherpa-onnx INT8 ASR 模型包的按需下载、安全解压、本地路径解析与空间清理。
 */
interface AiSubtitleModelManager {
    val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>>
    val sileroVadInstalled: StateFlow<Boolean>

    fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File?
    fun resolveSileroVadFile(): File?

    suspend fun downloadSileroVad(): Result<File>
    suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File>
    suspend fun deleteModel(id: OnDeviceAsrModelId): Long
    suspend fun clearAll(): Long
    suspend fun measureUsage(): Pair<Long, Int>
}

@Singleton
class DefaultAiSubtitleModelManager internal constructor(
    private val rootDir: File,
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
) : AiSubtitleModelManager {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @BaseHttpClient httpClient: OkHttpClient,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        rootDir = File(context.filesDir, MODELS_DIR_NAME),
        httpClient = httpClient,
        ioDispatcher = ioDispatcher,
    )

    private val writeMutex = Mutex()
    private val _modelStates = MutableStateFlow(scanAllStates())
    override val modelStates: StateFlow<Map<OnDeviceAsrModelId, OnDeviceModelInstallState>> =
        _modelStates.asStateFlow()

    private val _sileroVadInstalled = MutableStateFlow(resolveSileroVadFile() != null)
    override val sileroVadInstalled: StateFlow<Boolean> = _sileroVadInstalled.asStateFlow()

    override fun resolveInstalledModelDir(id: OnDeviceAsrModelId): File? {
        val dir = modelDirFor(id)
        if (!dir.isDirectory) return null
        return dir.takeIf { hasModelFiles(it) }
    }

    override fun resolveSileroVadFile(): File? {
        val file = File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
        return file.takeIf { it.isFile && it.length() > MIN_VALID_VAD_BYTES }
    }

    override suspend fun downloadSileroVad(): Result<File> = withContext(ioDispatcher) {
        writeMutex.withLock {
            resolveSileroVadFile()?.let { existing ->
                _sileroVadInstalled.value = true
                return@withLock Result.success(existing)
            }
            rootDir.mkdirs()
            val target = File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
            val part = File(rootDir, "${OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME}.part")
            try {
                downloadWithMirrorFallback(
                    urls = listOf(
                        OnDeviceAsrModelCatalog.SILERO_VAD_MIRROR_URL,
                        OnDeviceAsrModelCatalog.SILERO_VAD_URL,
                    ),
                    destFile = part,
                    onProgress = { _, _ -> },
                )
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                _sileroVadInstalled.value = true
                Result.success(target)
            } catch (ce: CancellationException) {
                part.delete()
                throw ce
            } catch (t: Throwable) {
                part.delete()
                Result.failure(t)
            }
        }
    }

    override suspend fun downloadModel(id: OnDeviceAsrModelId): Result<File> = withContext(ioDispatcher) {
        writeMutex.withLock {
            resolveInstalledModelDir(id)?.let { existing ->
                updateState(id, OnDeviceModelInstallState.Installed(dirSizeBytes(existing)))
                return@withLock Result.success(existing)
            }

            val spec = OnDeviceAsrModelCatalog.specFor(id)
            rootDir.mkdirs()
            val archivePart = File(rootDir, "${spec.archiveFileName}.part")
            val stagingDir = File(rootDir, "${id.name.lowercase()}_staging")
            val finalDir = modelDirFor(id)

            try {
                ensureSileroVadLocked()
                updateState(id, OnDeviceModelInstallState.Downloading(0f, 0L, 0L))
                downloadWithMirrorFallback(
                    urls = listOf(spec.mirrorUrl, spec.downloadUrl),
                    destFile = archivePart,
                    onProgress = { downloaded, total ->
                        val progress = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                        updateState(id, OnDeviceModelInstallState.Downloading(progress, downloaded, total))
                    },
                )

                updateState(id, OnDeviceModelInstallState.Extracting)
                stagingDir.deleteRecursively()
                stagingDir.mkdirs()
                extractTarBz2(archivePart, stagingDir)
                flattenSingleRootIfNeeded(stagingDir)

                finalDir.deleteRecursively()
                if (!stagingDir.renameTo(finalDir)) {
                    stagingDir.copyRecursively(finalDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }
                archivePart.delete()

                val installedBytes = dirSizeBytes(finalDir)
                updateState(id, OnDeviceModelInstallState.Installed(installedBytes))
                Result.success(finalDir)
            } catch (ce: CancellationException) {
                archivePart.delete()
                stagingDir.deleteRecursively()
                updateState(id, OnDeviceModelInstallState.NotInstalled)
                throw ce
            } catch (t: Throwable) {
                archivePart.delete()
                stagingDir.deleteRecursively()
                updateState(id, OnDeviceModelInstallState.Failed(t.message ?: t::class.simpleName ?: "Download failed"))
                Result.failure(t)
            }
        }
    }

    override suspend fun deleteModel(id: OnDeviceAsrModelId): Long = withContext(ioDispatcher) {
        writeMutex.withLock {
            val dir = modelDirFor(id)
            val freed = if (dir.exists()) dirSizeBytes(dir) else 0L
            dir.deleteRecursively()
            updateState(id, OnDeviceModelInstallState.NotInstalled)
            freed
        }
    }

    override suspend fun clearAll(): Long = withContext(ioDispatcher) {
        writeMutex.withLock {
            val before = measureUsageLocked().first
            rootDir.deleteRecursively()
            _sileroVadInstalled.value = false
            _modelStates.value = OnDeviceAsrModelId.entries.associateWith { OnDeviceModelInstallState.NotInstalled }
            before
        }
    }

    override suspend fun measureUsage(): Pair<Long, Int> = withContext(ioDispatcher) {
        writeMutex.withLock {
            measureUsageLocked()
        }
    }

    private fun ensureSileroVadLocked() {
        if (resolveSileroVadFile() != null) {
            _sileroVadInstalled.value = true
            return
        }
        val target = File(rootDir, OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME)
        val part = File(rootDir, "${OnDeviceAsrModelCatalog.SILERO_VAD_FILE_NAME}.part")
        try {
            downloadWithMirrorFallback(
                urls = listOf(
                    OnDeviceAsrModelCatalog.SILERO_VAD_MIRROR_URL,
                    OnDeviceAsrModelCatalog.SILERO_VAD_URL,
                ),
                destFile = part,
                onProgress = { _, _ -> },
            )
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            _sileroVadInstalled.value = true
        } finally {
            part.delete()
        }
    }

    private fun downloadWithMirrorFallback(
        urls: List<String>,
        destFile: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        var lastError: Throwable? = null
        for (url in urls) {
            try {
                downloadSingleUrl(url, destFile, onProgress)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                lastError = t
                destFile.delete()
            }
        }
        throw lastError ?: IOException("All download URLs failed")
    }

    private fun downloadSingleUrl(
        url: String,
        destFile: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading $url")
            }
            val body = response.body ?: throw IOException("Empty response body for $url")
            val total = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
                    var downloaded = 0L
                    var read = input.read(buffer)
                    while (read >= 0) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                        read = input.read(buffer)
                    }
                }
            }
        }
    }

    internal fun extractTarBz2(archiveFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        extractTarEntries(tarIn, canonicalDest)
                    }
                }
            }
        }
    }

    private fun extractTarEntries(tarIn: TarArchiveInputStream, canonicalDest: File) {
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
                copyStreamToFile(tarIn, outFile)
            }
            entry = tarIn.nextEntry
        }
    }

    private fun copyStreamToFile(input: InputStream, outFile: File) {
        FileOutputStream(outFile).use { out ->
            val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
            var read = input.read(buffer)
            while (read >= 0) {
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
        val installedModels = OnDeviceAsrModelId.entries.count { resolveInstalledModelDir(it) != null }
        val vadCount = if (resolveSileroVadFile() != null) 1 else 0
        return dirSizeBytes(rootDir) to (installedModels + vadCount)
    }

    private fun modelDirFor(id: OnDeviceAsrModelId): File =
        File(rootDir, id.name.lowercase())

    private fun hasModelFiles(dir: File): Boolean =
        dir.walkTopDown().any { it.isFile && (it.name.endsWith(".onnx") || it.name == "tokens.txt") }

    private fun dirSizeBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun updateState(id: OnDeviceAsrModelId, state: OnDeviceModelInstallState) {
        _modelStates.update { current -> current + (id to state) }
    }

    private companion object {
        const val MODELS_DIR_NAME = "ai_subtitle_models"
        const val MIN_VALID_VAD_BYTES = 100_000L
        const val DEFAULT_COPY_BUFFER_SIZE = 32 * 1024
    }
}
