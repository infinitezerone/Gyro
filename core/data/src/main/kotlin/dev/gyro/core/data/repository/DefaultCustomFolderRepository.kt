package dev.gyro.core.data.repository

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.datastore.di.CustomFolderUris
import dev.gyro.core.model.CustomFolderDetail
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultCustomFolderRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @CustomFolderUris private val dataStore: DataStore<List<String>>,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : CustomFolderRepository {

    private data class CachedMetadata(
        val lastModified: Long,
        val sizeBytes: Long,
        val durationMs: Long,
        val width: Int,
        val height: Int,
    )

    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()
    private val detailCache = ConcurrentHashMap<String, CustomFolderDetail>()

    override val savedFolderUris: Flow<Set<Uri>> = dataStore.data
        .catch { cause -> if (cause is IOException) emit(emptyList()) else throw cause }
        .map { stored -> stored.mapNotNull(::parseUri).toSet() }
        .flowOn(ioDispatcher)

    override suspend fun addFolder(treeUri: Uri): Boolean {
        val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, readWriteFlags)
        }.recoverCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.isSuccess
        if (!granted) return false

        return try {
            dataStore.updateData { stored -> (stored + treeUri.toString()).distinct() }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun removeFolder(treeUri: Uri) {
        detailCache.remove(treeUri.toString())
        val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.releasePersistableUriPermission(treeUri, readWriteFlags)
        }.recoverCatching {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        try {
            dataStore.updateData { stored -> stored - treeUri.toString() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }

    override suspend fun getFolderDetails(): List<CustomFolderDetail> = withContext(ioDispatcher) {
        val uris = savedFolderUris.first()
        val activeKeys = uris.mapTo(HashSet()) { it.toString() }
        detailCache.keys.retainAll(activeKeys)

        val result = mutableListOf<CustomFolderDetail>()
        for (treeUri in uris) {
            currentCoroutineContext().ensureActive()
            val cached = detailCache[treeUri.toString()]
            if (cached != null) {
                result.add(cached)
            } else {
                getFolderDetail(treeUri)?.let(result::add)
            }
        }
        result
    }

    override suspend fun refreshFolderDetails(): List<CustomFolderDetail> = withContext(ioDispatcher) {
        val uris = savedFolderUris.first()
        val activeKeys = uris.mapTo(HashSet()) { it.toString() }
        detailCache.keys.retainAll(activeKeys)

        val result = mutableListOf<CustomFolderDetail>()
        for (treeUri in uris) {
            currentCoroutineContext().ensureActive()
            getFolderDetail(treeUri)?.let(result::add)
        }
        result
    }

    override suspend fun getFolderDetail(treeUri: Uri): CustomFolderDetail? = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()
        try {
            val folderName = getDocDisplayName(treeUri) ?: "自定义目录"
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val items = mutableListOf<VideoMediaItem>()
            scanFolderBfs(treeUri, rootDocId, folderName, items, extractMetadata = false)
            val totalSize = items.sumOf { it.sizeBytes }
            val detail = CustomFolderDetail(
                uriString = treeUri.toString(),
                displayName = folderName,
                videoCount = items.size,
                totalSizeBytes = totalSize,
            )
            detailCache[detail.uriString] = detail
            detail
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading folder details for $treeUri", e)
            null
        }
    }

    override suspend fun scanCustomFolders(): List<VideoMediaItem> = withContext(ioDispatcher) {
        val uris = savedFolderUris.first()
        val activeKeys = uris.mapTo(HashSet()) { it.toString() }
        detailCache.keys.retainAll(activeKeys)

        val result = mutableListOf<VideoMediaItem>()
        for (treeUri in uris) {
            currentCoroutineContext().ensureActive()
            try {
                val folderName = getDocDisplayName(treeUri) ?: "自定义目录"
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val folderItems = mutableListOf<VideoMediaItem>()
                scanFolderBfs(treeUri, rootDocId, folderName, folderItems)
                val key = treeUri.toString()
                detailCache[key] = CustomFolderDetail(
                    uriString = key,
                    displayName = folderName,
                    videoCount = folderItems.size,
                    totalSizeBytes = folderItems.sumOf { it.sizeBytes },
                )
                result.addAll(folderItems)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed scanning folder $treeUri", e)
            }
        }
        result.distinctBy { it.uriString }
    }

    private fun parseUri(raw: String): Uri? = try {
        raw.toUri()
    } catch (_: Exception) {
        null
    }

    private data class QueueNode(val docId: String, val folderName: String, val depth: Int)

    private suspend fun scanFolderBfs(
        treeUri: Uri,
        rootDocId: String,
        rootFolderName: String,
        outList: MutableList<VideoMediaItem>,
        extractMetadata: Boolean = true,
    ) {
        val queue = ArrayDeque<QueueNode>()
        val visitedDocIds = HashSet<String>()
        queue.add(QueueNode(rootDocId, rootFolderName, depth = 0))
        visitedDocIds.add(rootDocId)

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val node = queue.removeFirst()
            scanSingleSafDirectory(
                treeUri = treeUri,
                node = node,
                queue = queue,
                visitedDocIds = visitedDocIds,
                outList = outList,
                extractMetadata = extractMetadata,
            )
        }
    }

    private suspend fun scanSingleSafDirectory(
        treeUri: Uri,
        node: QueueNode,
        queue: ArrayDeque<QueueNode>,
        visitedDocIds: HashSet<String>,
        outList: MutableList<VideoMediaItem>,
        extractMetadata: Boolean,
    ) {
        val maxSafeDepth = 15
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, node.docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val childDocId = cursor.getString(idCol) ?: continue
                    val displayName = cursor.getString(nameCol) ?: "Unknown"
                    val mimeType = cursor.getString(mimeCol) ?: ""
                    val sizeBytes = cursor.getLong(sizeCol)
                    val lastModified = cursor.getLong(dateCol)
                    val isDir = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
                    if (isIgnoredSystemEntry(displayName, isDirectory = isDir)) continue

                    if (isDir) {
                        if (node.depth < maxSafeDepth && visitedDocIds.add(childDocId)) {
                            queue.add(QueueNode(childDocId, displayName, node.depth + 1))
                        }
                    } else if (mimeType.startsWith("video/") || isVideoFile(displayName)) {
                        val fileDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                        val (durationMs, width, height) = resolveSafMetadata(
                            childDocId = childDocId,
                            fileDocUri = fileDocUri,
                            lastModified = lastModified,
                            sizeBytes = sizeBytes,
                            extractMetadata = extractMetadata,
                        )
                        outList.add(
                            VideoMediaItem(
                                id = childDocId.hashCode().toLong(),
                                uriString = fileDocUri.toString(),
                                displayName = displayName,
                                durationMs = durationMs,
                                sizeBytes = sizeBytes,
                                width = width,
                                height = height,
                                dateModified = lastModified / 1000L,
                                folderName = node.folderName,
                                mimeType = mimeType,
                                // Take the parent document id from the traversal itself: document ids are opaque identifiers
                                // whose internal structure is officially not to be parsed, and we already have the exact parent node here.
                                folderKey = "saf:${node.docId}",
                            )
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed querying children of ${node.docId}", e)
        }
    }

    private suspend fun resolveSafMetadata(
        childDocId: String,
        fileDocUri: Uri,
        lastModified: Long,
        sizeBytes: Long,
        extractMetadata: Boolean,
    ): Triple<Long, Int, Int> {
        if (!extractMetadata) return Triple(0L, 0, 0)
        val cached = metadataCache[childDocId]
        if (cached != null && cached.lastModified == lastModified && cached.sizeBytes == sizeBytes) {
            return Triple(cached.durationMs, cached.width, cached.height)
        }
        return extractMetadata(fileDocUri).also { extracted ->
            metadataCache[childDocId] = CachedMetadata(
                lastModified = lastModified,
                sizeBytes = sizeBytes,
                durationMs = extracted.first,
                width = extracted.second,
                height = extracted.third,
            )
        }
    }

    private fun isIgnoredSystemEntry(displayName: String, isDirectory: Boolean): Boolean {
        if (!displayName.startsWith(".")) return false
        if (isDirectory) {
            return displayName == ".thumbnails" ||
                displayName == ".Trash" ||
                displayName.startsWith(".Trash-")
        }
        return displayName == ".nomedia" ||
            displayName.startsWith(".trashed-") ||
            displayName.startsWith("._")
    }

    private fun isVideoFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTENSIONS
    }

    private fun extractMetadata(fileDocUri: Uri): Triple<Long, Int, Int> {
        val mmr = MediaMetadataRetriever()
        return try {
            context.contentResolver.openFileDescriptor(fileDocUri, "r")?.use { pfd ->
                mmr.setDataSource(pfd.fileDescriptor)
                val durationStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                val widthStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val heightStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val durationMs = durationStr?.toLongOrNull() ?: 0L
                val width = widthStr?.toIntOrNull() ?: 0
                val height = heightStr?.toIntOrNull() ?: 0
                Triple(durationMs, width, height)
            } ?: Triple(0L, 0, 0)
        } catch (_: Throwable) {
            Triple(0L, 0, 0)
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun getDocDisplayName(treeUri: Uri): String? {
        return try {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val TAG = "DefaultCustomFolderRepository"
        val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "wmv", "3gp", "ts", "m2ts")
    }
}
