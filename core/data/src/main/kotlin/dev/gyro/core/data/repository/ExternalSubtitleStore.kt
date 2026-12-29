package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.EXTERNAL_SUBTITLES_DIR_NAME
import dev.gyro.core.model.PersistedExternalSubtitle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages app-private copies of manually loaded external subtitles so per-file subtitle
 * selections survive SAF permission expiration and cache wipes, and cleans up unreferenced copies
 * when playback history entries are deleted or trimmed.
 */
interface ExternalSubtitleStore {
    suspend fun importFromUri(uri: Uri, displayTitle: String? = null): PersistedExternalSubtitle?

    fun resolveFile(subtitle: PersistedExternalSubtitle): File?

    suspend fun pruneUnreferenced(referencedFileNames: Set<String>): Long

    suspend fun clearAll(): Long

    suspend fun measureUsage(): Pair<Long, Int>
}

object NoOpExternalSubtitleStore : ExternalSubtitleStore {
    override suspend fun importFromUri(uri: Uri, displayTitle: String?): PersistedExternalSubtitle? = null
    override fun resolveFile(subtitle: PersistedExternalSubtitle): File? = null
    override suspend fun pruneUnreferenced(referencedFileNames: Set<String>): Long = 0L
    override suspend fun clearAll(): Long = 0L
    override suspend fun measureUsage(): Pair<Long, Int> = 0L to 0
}

@Singleton
class DefaultExternalSubtitleStore private constructor(
    private val context: Context?,
    private val storeDir: File,
    private val ioDispatcher: CoroutineDispatcher,
) : ExternalSubtitleStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = context,
        storeDir = File(context.filesDir, EXTERNAL_SUBTITLES_DIR_NAME),
        ioDispatcher = ioDispatcher,
    )

    /** For JVM unit tests without an Android Context. */
    constructor(
        storeDir: File,
        ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = null,
        storeDir = storeDir,
        ioDispatcher = ioDispatcher,
    )

    private val writeMutex = Mutex()

    override suspend fun importFromUri(
        uri: Uri,
        displayTitle: String?,
    ): PersistedExternalSubtitle? = withContext(ioDispatcher) {
        val rawTitle = displayTitle?.trim()?.takeIf { it.isNotEmpty() } ?: resolveSourceName(uri)
        if (displayTitle == null && hasUnsupportedExtension(rawTitle, uri)) {
            return@withContext null
        }
        val input = openSourceStream(uri) ?: return@withContext null

        writeMutex.withLock {
            if (!storeDir.exists() && !storeDir.mkdirs()) {
                runCatching { input.close() }
                return@withLock null
            }

            val tmpFile = File.createTempFile("ext_sub_", ".tmp", storeDir)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                input.use { src ->
                    FileOutputStream(tmpFile).use { dst ->
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_EXTERNAL_SUBTITLE_BYTES) {
                                return@withLock null
                            }
                            digest.update(buffer, 0, read)
                            dst.write(buffer, 0, read)
                        }
                    }
                }
                if (totalBytes <= 0L) return@withLock null

                val hash16 = digest.digest()
                    .take(8)
                    .joinToString("") { byte -> "%02x".format(byte) }
                val ext = resolveExtension(rawTitle, uri)
                val targetName = "$hash16.$ext"
                val targetFile = File(storeDir, targetName)
                if (!targetFile.exists()) {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
                PersistedExternalSubtitle(
                    fileName = targetName,
                    title = rawTitle,
                )
            } catch (_: Throwable) {
                null
            } finally {
                if (tmpFile.exists()) {
                    runCatching { tmpFile.delete() }
                }
            }
        }
    }

    override fun resolveFile(subtitle: PersistedExternalSubtitle): File? {
        if (!PersistedExternalSubtitle.isValidFileName(subtitle.fileName)) return null
        return File(storeDir, subtitle.fileName).takeIf { it.isFile }
    }

    override suspend fun pruneUnreferenced(referencedFileNames: Set<String>): Long =
        withContext(ioDispatcher) {
            writeMutex.withLock {
                val files = storeDir.listFiles() ?: return@withLock 0L
                var freed = 0L
                for (file in files) {
                    if (file.isFile && file.name !in referencedFileNames) {
                        val size = file.length()
                        if (runCatching { file.delete() }.getOrDefault(false)) {
                            freed += size
                        }
                    }
                }
                freed
            }
        }

    override suspend fun clearAll(): Long = withContext(ioDispatcher) {
        writeMutex.withLock {
            val files = storeDir.listFiles() ?: return@withLock 0L
            var freed = 0L
            for (file in files) {
                val size = if (file.isFile) file.length() else 0L
                if (runCatching { file.deleteRecursively() }.getOrDefault(false)) {
                    freed += size
                }
            }
            freed
        }
    }

    override suspend fun measureUsage(): Pair<Long, Int> = withContext(ioDispatcher) {
        writeMutex.withLock {
            val files = storeDir.listFiles() ?: return@withLock 0L to 0
            var total = 0L
            var count = 0
            for (file in files) {
                if (file.isFile) {
                    total += file.length()
                    count++
                }
            }
            total to count
        }
    }

    private fun openSourceStream(uri: Uri): InputStream? {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return when (scheme) {
            ContentResolver.SCHEME_CONTENT -> {
                runCatching { context?.contentResolver?.openInputStream(uri) }.getOrNull()
            }
            ContentResolver.SCHEME_FILE, null -> {
                val path = uri.path ?: return null
                val file = File(path)
                if (file.isFile) runCatching { FileInputStream(file) }.getOrNull() else null
            }
            else -> null
        }
    }

    private fun resolveSourceName(uri: Uri): String? {
        if (uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) {
            val resolver = context?.contentResolver
            if (resolver != null) {
                val name = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor ->
                            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                        }
                }.getOrNull()
                if (!name.isNullOrBlank()) return name.trim()
            }
        }
        val pathName = uri.path?.let { File(it).name }?.takeIf { it.isNotBlank() }
        return pathName ?: uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    private fun hasUnsupportedExtension(rawTitle: String?, uri: Uri): Boolean {
        val candidates = listOfNotNull(rawTitle, uri.path, uri.lastPathSegment)
        for (candidate in candidates) {
            val fileName = candidate.substringAfterLast('/')
            val dotIndex = fileName.lastIndexOf('.')
            if (dotIndex > 0 && dotIndex < fileName.lastIndex) {
                val ext = fileName.substring(dotIndex + 1).lowercase(Locale.ROOT)
                if (ext.isNotEmpty()) {
                    return ext !in ALLOWED_SUBTITLE_EXTENSIONS
                }
            }
        }
        return false
    }

    private fun resolveExtension(rawTitle: String?, uri: Uri): String {
        val candidates = listOfNotNull(rawTitle, uri.path, uri.lastPathSegment)
        for (candidate in candidates) {
            val ext = candidate.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext in ALLOWED_SUBTITLE_EXTENSIONS) return ext
        }
        return DEFAULT_SUBTITLE_EXTENSION
    }

    companion object {
        internal const val MAX_EXTERNAL_SUBTITLE_BYTES = 20L * 1024 * 1024
        private const val DEFAULT_SUBTITLE_EXTENSION = "srt"
        private val ALLOWED_SUBTITLE_EXTENSIONS = setOf(
            "srt", "ass", "ssa", "vtt", "sub", "sup", "smi", "lrc", "idx", "txt",
        )
    }
}
