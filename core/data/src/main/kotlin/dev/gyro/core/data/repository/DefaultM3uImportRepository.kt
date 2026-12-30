package dev.gyro.core.data.repository

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.permission.hasLocalPlaylistPermission
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.database.dao.LocalPlaylistDao
import dev.gyro.core.database.entity.LocalPlaylistEntity
import dev.gyro.core.model.LocalM3uFile
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.model.isSupportedPlaylistFilename
import dev.gyro.core.network.di.BaseHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class DefaultM3uImportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val customFolderRepository: CustomFolderRepository,
    private val localPlaylistDao: LocalPlaylistDao,
) : M3uImportRepository {

    override fun observeLocalM3uFiles(): Flow<List<LocalM3uFile>> =
        localPlaylistDao.observeAll()
            .map { rows -> rows.map { it.toModel() } }
            .flowOn(ioDispatcher)

    override suspend fun loadFromUri(uri: Uri): M3uDocument = withContext(ioDispatcher) {
        val text = when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    readBoundedUtf8(stream)
                } ?: throw IOException("无法打开所选文件")
            }
            ContentResolver.SCHEME_FILE, null -> {
                val path = uri.path ?: throw IOException("无效文件路径")
                File(path).inputStream().use { readBoundedUtf8(it) }
            }
            else -> return@withContext loadFromUrl(uri.toString())
        }
        val rawName = resolveDocumentName(uri)
        val title = rawName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() } ?: "播单"
        M3uDocument(
            suggestedTitle = title,
            parsed = M3uPlaylistParser.parse(text),
        )
    }

    override suspend fun loadFromUrl(
        url: String,
        headers: Map<String, String>,
    ): M3uDocument = withContext(ioDispatcher) {
        val trimmed = url.trim()
        val request = Request.Builder().url(trimmed).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.build()
        val text = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("响应为空")
            readBoundedUtf8(body.byteStream())
        }
        val pathLeaf = trimmed.substringBefore('?').substringBefore('#')
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: "播单"
        M3uDocument(
            suggestedTitle = pathLeaf,
            parsed = M3uPlaylistParser.parse(text, baseUrl = trimmed),
            sourceUrl = trimmed,
        )
    }

    private fun resolveDocumentName(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
            }
        }
        return uri.lastPathSegment
    }

    private fun readBoundedUtf8(stream: java.io.InputStream): String {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_PLAYLIST_BYTES) {
                throw IOException("播放列表文件过大（超过 8 MB）")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    override suspend fun scanLocalM3uFiles(): List<LocalM3uFile> = withContext(ioDispatcher) {
        val collected = ArrayList<LocalM3uFile>()
        if (hasLocalPlaylistPermission(context)) {
            collected += scanMediaStoreM3u()
        }
        val safFolders = runCatching { customFolderRepository.savedFolderUris.first() }.getOrDefault(emptyList())
        for (folderUri in safFolders) {
            currentCoroutineContext().ensureActive()
            collected += scanSafFolderM3u(folderUri)
        }
        val resolved = collected
            .distinctBy { "${it.folderName.lowercase()}|${it.displayName.lowercase()}|${it.sizeBytes}" }
            .sortedByDescending { it.dateModified }
            .map { file ->
                currentCoroutineContext().ensureActive()
                val count = runCatching {
                    val doc = loadFromUri(file.uriString.toUri())
                    if (doc.parsed.isHlsMediaPlaylist) 1 else doc.parsed.entries.size
                }.getOrDefault(0)
                file.copy(itemCount = count)
            }
        localPlaylistDao.replaceAll(resolved.map { it.toEntity() })
        return@withContext resolved
    }

    private suspend fun scanMediaStoreM3u(): List<LocalM3uFile> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        )
        val selection = "${MediaStore.MediaColumns.IS_PENDING} = 0 AND (" +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_PLAYLIST} OR " +
            "LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE '%.m3u' OR " +
            "LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE '%.m3u8' OR " +
            "LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE '%.pls')"
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        val results = ArrayList<LocalM3uFile>()
        runCatching {
            context.contentResolver.query(collection, projection, selection, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val relPathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val name = cursor.getString(nameCol) ?: continue
                    if (!isSupportedPlaylistFilename(name)) continue
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val id = cursor.getLong(idCol)
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) else null
                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val folder = relPath
                        ?.trim()
                        ?.trimEnd('/')
                        ?.substringAfterLast('/')
                        ?.takeIf { it.isNotEmpty() }
                        ?: bucket?.takeIf { it.isNotBlank() }
                        ?: "Local"
                    results += LocalM3uFile(
                        uriString = ContentUris.withAppendedId(collection, id).toString(),
                        displayName = name,
                        folderName = folder,
                        sizeBytes = size,
                        dateModified = cursor.getLong(dateCol),
                    )
                }
            }
        }
        return results
    }

    private suspend fun scanSafFolderM3u(treeUri: Uri): List<LocalM3uFile> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
        val rootName = rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Folder" }
        val results = ArrayList<LocalM3uFile>()
        val queue = ArrayDeque<Triple<String, String, Int>>()
        queue.addLast(Triple(rootDocId, rootName, 0))
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (docId, folderName, depth) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                    val modCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    while (cursor.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        val childId = cursor.getString(idCol) ?: continue
                        val name = cursor.getString(nameCol) ?: continue
                        val mime = cursor.getString(mimeCol)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < MAX_SAF_SCAN_DEPTH) {
                                queue.addLast(Triple(childId, name, depth + 1))
                            }
                        } else if (isSupportedPlaylistFilename(name)) {
                            val size = cursor.getLong(sizeCol)
                            if (size > 0L) {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                                results += LocalM3uFile(
                                    uriString = docUri.toString(),
                                    displayName = name,
                                    folderName = folderName,
                                    sizeBytes = size,
                                    dateModified = cursor.getLong(modCol) / 1000L,
                                )
                            }
                        }
                    }
                }
            }
        }
        return results
    }

    override suspend fun deleteLocalM3uFile(uri: Uri): MediaDeleteResult = withContext(ioDispatcher) {
        val result = try {
            when {
                uri.scheme == ContentResolver.SCHEME_FILE -> {
                    val path = uri.path ?: return@withContext MediaDeleteResult.Failed("Invalid file path")
                    val file = File(path)
                    if (!file.exists() || file.delete()) {
                        MediaDeleteResult.Deleted
                    } else {
                        MediaDeleteResult.Failed("File.delete returned false")
                    }
                }
                DocumentsContract.isDocumentUri(context, uri) -> {
                    if (DocumentsContract.deleteDocument(context.contentResolver, uri)) {
                        MediaDeleteResult.Deleted
                    } else {
                        MediaDeleteResult.Failed("DocumentsContract.deleteDocument returned false")
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    try {
                        val rows = context.contentResolver.delete(uri, null, null)
                        if (rows > 0) {
                            MediaDeleteResult.Deleted
                        } else {
                            val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                            MediaDeleteResult.RequiresIntentSender(request.intentSender)
                        }
                    } catch (_: SecurityException) {
                        val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                        MediaDeleteResult.RequiresIntentSender(request.intentSender)
                    }
                }
                else -> {
                    try {
                        val rows = context.contentResolver.delete(uri, null, null)
                        if (rows > 0) {
                            MediaDeleteResult.Deleted
                        } else {
                            MediaDeleteResult.Failed("Delete returned 0 rows")
                        }
                    } catch (recoverable: RecoverableSecurityException) {
                        MediaDeleteResult.RequiresIntentSender(recoverable.userAction.actionIntent.intentSender)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            MediaDeleteResult.Failed(t.message, t)
        }
        if (result is MediaDeleteResult.Deleted) {
            localPlaylistDao.deleteByUri(uri.toString())
        }
        return@withContext result
    }

    private fun LocalM3uFile.toEntity(): LocalPlaylistEntity = LocalPlaylistEntity(
        uriString = uriString,
        displayName = displayName,
        folderName = folderName,
        sizeBytes = sizeBytes,
        dateModified = dateModified,
        itemCount = itemCount,
    )

    private companion object {
        const val MAX_PLAYLIST_BYTES = 8 * 1024 * 1024
        const val MAX_SAF_SCAN_DEPTH = 3
    }
}
