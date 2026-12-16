package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.MAX_SUBTITLE_FONT_IMPORT_FILES
import dev.gyro.core.model.SUBTITLE_FONTS_DIR_NAME
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.hasValidFontHeader
import dev.gyro.core.model.isSupportedSubtitleFontFileName
import dev.gyro.core.model.readSubtitleFontFamilyName
import dev.gyro.core.model.sanitizeSubtitleFontFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSubtitleFontRepository private constructor(
    private val context: Context?,
    private val fontsDir: File,
    private val ioDispatcher: CoroutineDispatcher,
) : SubtitleFontRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = context,
        fontsDir = File(context.filesDir, SUBTITLE_FONTS_DIR_NAME),
        ioDispatcher = ioDispatcher,
    )

    internal constructor(
        fontsDir: File,
        ioDispatcher: CoroutineDispatcher,
    ) : this(
        context = null,
        fontsDir = fontsDir,
        ioDispatcher = ioDispatcher,
    )

    private val fontsVersion = MutableStateFlow(0L)
    private val familyNameCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val writeMutex = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val fonts: Flow<List<SubtitleFont>> = fontsVersion
        .flatMapLatest { flow { emit(listFonts()) } }
        .flowOn(ioDispatcher)

    override suspend fun importFonts(uris: List<Uri>): SubtitleFontImportResult {
        val resolver = context?.contentResolver ?: return SubtitleFontImportResult(failedCount = uris.size)
        if (uris.isEmpty()) return SubtitleFontImportResult()

        val entries = withContext(ioDispatcher) {
            uris.map { uri ->
                val rawName = resolveDisplayName(uri) ?: uri.lastPathSegment
                rawName to { runCatching { resolver.openInputStream(uri) }.getOrNull() }
            }
        }
        return importStreams(entries)
    }

    override suspend fun scanFontFolder(treeUri: Uri): SubtitleFontFolderScan {
        val resolver = context?.contentResolver ?: return SubtitleFontFolderScan()
        val collection = collectFontFolder(treeUri, resolver) ?: return SubtitleFontFolderScan()
        return SubtitleFontFolderScan(
            fontCount = collection.fonts.size,
            otherCount = collection.otherCount,
            truncated = collection.truncated,
        )
    }

    override suspend fun importFontsFromFolder(treeUri: Uri): SubtitleFontImportResult {
        val resolver = context?.contentResolver ?: return SubtitleFontImportResult(failedCount = 1)
        val collection = collectFontFolder(treeUri, resolver) ?: return SubtitleFontImportResult(failedCount = 1)
        if (collection.fonts.isEmpty()) return SubtitleFontImportResult()

        val entries = collection.fonts.map { (name, uri) ->
            name to { runCatching { resolver.openInputStream(uri) }.getOrNull() }
        }
        return importStreams(entries)
    }

    private class FolderCollection(
        val fonts: List<Pair<String?, Uri>>,
        val otherCount: Int,
        val truncated: Boolean,
    )

    /**
     * 广度优先扫描目录树，只收集受支持的字体文件。
     *
     * 深度上限 [MAX_FOLDER_DEPTH]，字体数量上限 [MAX_SUBTITLE_FONT_IMPORT_FILES]；超限后用
     * [FolderCollection.truncated] 告知调用方，避免像以前那样静默截断。非字体文件只计数，
     * 不进导入队列。
     */
    private suspend fun collectFontFolder(
        treeUri: Uri,
        resolver: ContentResolver,
    ): FolderCollection? = withContext(ioDispatcher) {
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val queue = ArrayDeque<Pair<String, Int>>()
            queue.add(rootDocId to 0)
            val fonts = mutableListOf<Pair<String?, Uri>>()
            var otherCount = 0
            var truncated = false

            while (queue.isNotEmpty() && !truncated) {
                currentCoroutineContext().ensureActive()
                val (parentDocId, depth) = queue.removeFirst()
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                resolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    while (cursor.moveToNext() && !truncated) {
                        currentCoroutineContext().ensureActive()
                        val docId = if (idCol >= 0) cursor.getString(idCol) else null
                        val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                        val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                        if (docId.isNullOrBlank()) continue

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < MAX_FOLDER_DEPTH) {
                                queue.add(docId to (depth + 1))
                            }
                        } else if (isSupportedSubtitleFontFileName(name)) {
                            if (fonts.size >= MAX_SUBTITLE_FONT_IMPORT_FILES) {
                                truncated = true
                            } else {
                                fonts.add(
                                    name to DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                                )
                            }
                        } else {
                            otherCount++
                        }
                    }
                }
            }
            FolderCollection(fonts = fonts, otherCount = otherCount, truncated = truncated)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    internal suspend fun importStreams(
        entries: List<Pair<String?, () -> InputStream?>>,
    ): SubtitleFontImportResult = withContext(ioDispatcher) {
        if (entries.isEmpty()) return@withContext SubtitleFontImportResult()

        writeMutex.withLock {
            if (!fontsDir.exists() && !fontsDir.mkdirs()) {
                return@withLock SubtitleFontImportResult(failedCount = entries.size)
            }

            var imported = 0
            var skipped = 0
            var failed = 0

            for ((rawName, openStream) in entries) {
                currentCoroutineContext().ensureActive()
                val safeName = sanitizeSubtitleFontFileName(rawName)
                if (safeName == null) {
                    skipped++
                    continue
                }

                val tempFile = File(fontsDir, ".importing_${System.nanoTime()}.tmp")
                try {
                    val stream = openStream()
                    if (stream == null) {
                        failed++
                        continue
                    }

                    var headerOk = false
                    var writtenBytes = 0L
                    var sizeExceeded = false

                    stream.use { input ->
                        val header = ByteArray(4)
                        val headerRead = readFully(input, header)
                        headerOk = hasValidFontHeader(header, headerRead)
                        if (!headerOk) return@use

                        FileOutputStream(tempFile).use { output ->
                            output.write(header, 0, headerRead)
                            writtenBytes += headerRead

                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                writtenBytes += read
                                if (writtenBytes > MAX_FONT_SIZE_BYTES) {
                                    sizeExceeded = true
                                    break
                                }
                                output.write(buffer, 0, read)
                            }
                            if (!sizeExceeded) {
                                output.flush()
                            }
                        }
                    }

                    if (!headerOk || sizeExceeded || writtenBytes <= 4L) {
                        runCatching { tempFile.delete() }
                        failed++
                        continue
                    }

                    val targetFile = File(fontsDir, safeName)
                    if (!isInsideFontsDir(targetFile)) {
                        runCatching { tempFile.delete() }
                        failed++
                        continue
                    }

                    moveAtomically(tempFile, targetFile)
                    imported++
                } catch (e: CancellationException) {
                    runCatching { tempFile.delete() }
                    throw e
                } catch (_: Throwable) {
                    runCatching { tempFile.delete() }
                    failed++
                }
            }

            if (imported > 0) {
                fontsVersion.update { it + 1 }
            }
            SubtitleFontImportResult(
                importedCount = imported,
                skippedCount = skipped,
                failedCount = failed,
            )
        }
    }

    override suspend fun deleteFont(fileName: String): Boolean = withContext(ioDispatcher) {
        val safeName = sanitizeSubtitleFontFileName(fileName)
        if (safeName == null || safeName != fileName) {
            return@withContext false
        }
        writeMutex.withLock {
            val target = File(fontsDir, safeName)
            if (!isInsideFontsDir(target) || !target.isFile) {
                return@withLock false
            }
            val deleted = target.delete()
            if (deleted) {
                fontsVersion.update { it + 1 }
            }
            deleted
        }
    }

    override suspend fun clearAllFonts(): Int = withContext(ioDispatcher) {
        writeMutex.withLock {
            val files = fontsDir.listFiles()?.filter {
                it.isFile && isSupportedSubtitleFontFileName(it.name)
            }.orEmpty()
            var removed = 0
            files.forEach { file ->
                if (isInsideFontsDir(file) && file.delete()) {
                    removed++
                }
            }
            if (removed > 0) {
                fontsVersion.update { it + 1 }
            }
            removed
        }
    }

    override fun refresh() {
        familyNameCache.clear()
        fontsVersion.update { it + 1 }
    }

    private fun listFonts(): List<SubtitleFont> {
        if (!fontsDir.isDirectory) return emptyList()
        return fontsDir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && isSupportedSubtitleFontFileName(it.name) && it.length() > 0L }
            ?.map { file ->
                SubtitleFont(
                    fileName = file.name,
                    sizeBytes = file.length(),
                    absolutePath = file.absolutePath,
                    familyName = familyNameOf(file),
                )
            }
            ?.sortedBy { it.fileName.lowercase() }
            ?.toList()
            .orEmpty()
    }

    /**
     * 家族名解析要打开文件读 name 表，按「文件名+大小+修改时间」缓存，避免每次刷新都重读。
     * 解析失败缓存空串，避免对同一坏文件反复尝试。
     */
    private fun familyNameOf(file: File): String? {
        val key = "${file.name}:${file.length()}:${file.lastModified()}"
        val cached = familyNameCache[key]
        if (cached != null) return cached.ifEmpty { null }
        val parsed = readSubtitleFontFamilyName(file).orEmpty()
        familyNameCache[key] = parsed
        return parsed.ifEmpty { null }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val resolver = context?.contentResolver ?: return null
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) cursor.getString(col)?.takeIf { it.isNotBlank() } else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun isInsideFontsDir(target: File): Boolean = runCatching {
        val canonicalDir = fontsDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        canonicalTarget.parentFile == canonicalDir
    }.getOrDefault(false)

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset
    }

    companion object {
        private const val MAX_FONT_SIZE_BYTES = 128L * 1024L * 1024L
        private const val MAX_FOLDER_DEPTH = 2
    }
}
