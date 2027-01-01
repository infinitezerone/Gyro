package dev.gyro.core.data.repository

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.data.remote.RemoteSubtitleFetcher
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SubtitleFileTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSubtitleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val remoteSubtitleFetcher: RemoteSubtitleFetcher,
    private val customFolderRepository: CustomFolderRepository,
) : SubtitleRepository {

    override suspend fun inspectSubtitleFolderCoverage(videoUri: Uri): SubtitleFolderCoverage =
        withContext(ioDispatcher) {
            if (RemoteUri.isRemoteUri(videoUri.toString())) {
                return@withContext SubtitleFolderCoverage(isCovered = true)
            }
            if (videoUri.scheme == ContentResolver.SCHEME_FILE ||
                (videoUri.scheme == null && videoUri.path?.startsWith("/") == true)
            ) {
                return@withContext SubtitleFolderCoverage(isCovered = true)
            }
            if (DocumentsContract.isTreeUri(videoUri)) {
                return@withContext SubtitleFolderCoverage(isCovered = true)
            }
            if (videoUri.scheme != ContentResolver.SCHEME_CONTENT ||
                videoUri.authority != MediaStore.AUTHORITY
            ) {
                return@withContext SubtitleFolderCoverage(isCovered = true)
            }

            try {
                val location = queryMediaStoreLocation(videoUri)
                val (targetVolume, videoRelDir) = resolveStorageRelativeLocation(
                    relativePath = location.relativePath,
                    dataPath = location.dataPath,
                ) ?: return@withContext SubtitleFolderCoverage(isCovered = true)

                val savedUris = customFolderRepository.savedFolderUris.first()
                val covered = savedUris.any { treeUri ->
                    val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                        ?: return@any false
                    resolveMatchingTreeDocumentId(treeDocId, targetVolume, videoRelDir) != null
                }
                if (covered) {
                    return@withContext SubtitleFolderCoverage(isCovered = true)
                }

                val docId = if (videoRelDir.isEmpty()) "$targetVolume:" else "$targetVolume:$videoRelDir"
                val initialDocUri = runCatching {
                    DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY, docId)
                }.getOrNull()
                SubtitleFolderCoverage(isCovered = false, initialDocumentUri = initialDocUri)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Exception) {
                Log.w(TAG, "Failed inspecting subtitle folder coverage for $videoUri", t)
                SubtitleFolderCoverage(isCovered = true)
            }
        }

    override suspend fun findCompanionSubtitles(
        videoUri: Uri,
        videoDisplayName: String?,
    ): List<Uri> = withContext(ioDispatcher) {
        // Remote sources (WebDAV/SMB) do not use the local storage scan: RemoteSubtitleFetcher lists the remote directory,
        // downloads companion subtitles into the cache, and returns local file URIs that can be sub-added directly.
        if (RemoteUri.isRemoteUri(videoUri.toString())) {
            return@withContext remoteSubtitleFetcher.fetchCompanionSubtitles(videoUri, videoDisplayName)
        }
        val results = mutableListOf<Uri>()
        try {
            when {
                isLocalFileUri(videoUri) -> {
                    val path = videoUri.path ?: return@withContext emptyList()
                    val videoFile = File(path)
                    scanLocalDirectory(videoFile.parentFile, SubtitleFileTypes.videoBaseName(videoFile.name), results)
                }
                isSafTreeUri(videoUri) -> findSafCompanionSubtitles(videoUri, videoDisplayName, results)
                videoUri.scheme == ContentResolver.SCHEME_CONTENT && videoUri.authority == MediaStore.AUTHORITY ->
                    findMediaStoreCompanionSubtitles(videoUri, videoDisplayName, results)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Exception) {
            Log.w(TAG, "Failed scanning companion subtitles for uri=$videoUri: ${t.message}")
        }
        results.distinct()
    }

    private fun isLocalFileUri(uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_FILE || (uri.scheme == null && uri.path?.startsWith("/") == true)

    private fun isSafTreeUri(uri: Uri): Boolean =
        DocumentsContract.isTreeUri(uri) &&
            (DocumentsContract.isDocumentUri(context, uri) ||
                uri.authority?.contains("com.android.externalstorage.documents") == true)

    private suspend fun findSafCompanionSubtitles(
        videoUri: Uri,
        videoDisplayName: String?,
        results: MutableList<Uri>,
    ) {
        val docId = DocumentsContract.getDocumentId(videoUri)
        val parentDocId = when {
            docId.contains('/') -> docId.substringBeforeLast('/')
            docId.contains(':') -> "${docId.substringBefore(':')}:"
            else -> ""
        }
        if (parentDocId.isBlank()) return
        val rawVideoName = videoDisplayName ?: docId.substringAfterLast('/').substringAfterLast(':')
        val videoBase = SubtitleFileTypes.videoBaseName(rawVideoName)
        if (videoBase.isEmpty()) return

        val treeUri = DocumentsContract.buildChildDocumentsUriUsingTree(videoUri, parentDocId)
        queryDocumentTreeSubtitles(treeRootUri = videoUri, childrenUri = treeUri, videoBase = videoBase) { docUri, name ->
            results.add(docUri)
            Log.i(TAG, "Found SAF companion subtitle: $name -> $docUri")
        }
    }

    private suspend fun queryDocumentTreeSubtitles(
        treeRootUri: Uri,
        childrenUri: Uri,
        videoBase: String,
        allowSubdir: Boolean = true,
        onMatch: (docUri: Uri, displayName: String) -> Unit,
    ) {
        val subDirs = if (allowSubdir) mutableListOf<String>() else null
        context.contentResolver.query(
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
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                val id = if (idCol >= 0) cursor.getString(idCol) else null
                if (name == null || id == null) continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                if (subDirs != null &&
                    mime == DocumentsContract.Document.MIME_TYPE_DIR &&
                    SubtitleFileTypes.isSubtitleSubdirectory(name)
                ) {
                    subDirs.add(id)
                } else if (SubtitleFileTypes.isMatchingSubtitle(name, videoBase)) {
                    onMatch(DocumentsContract.buildDocumentUriUsingTree(treeRootUri, id), name)
                }
            }
        }
        subDirs?.forEach { subDirId ->
            currentCoroutineContext().ensureActive()
            val subChildrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeRootUri, subDirId)
            queryDocumentTreeSubtitles(
                treeRootUri = treeRootUri,
                childrenUri = subChildrenUri,
                videoBase = videoBase,
                allowSubdir = false,
                onMatch = onMatch,
            )
        }
    }

    private suspend fun scanLocalDirectory(
        parent: File?,
        videoBase: String,
        results: MutableList<Uri>,
        allowSubdir: Boolean = true,
    ) {
        if (videoBase.isEmpty() || parent == null || !parent.exists() || !parent.isDirectory) return
        val subDirs = if (allowSubdir) mutableListOf<File>() else null
        parent.listFiles()?.forEach { entry ->
            currentCoroutineContext().ensureActive()
            if (entry.isFile && SubtitleFileTypes.isMatchingSubtitle(entry.name, videoBase)) {
                results.add(Uri.fromFile(entry))
                Log.i(TAG, "Found local companion subtitle: ${entry.absolutePath}")
            } else if (subDirs != null && entry.isDirectory && SubtitleFileTypes.isSubtitleSubdirectory(entry.name)) {
                subDirs.add(entry)
            }
        }
        subDirs?.forEach { subDir ->
            scanLocalDirectory(subDir, videoBase, results, allowSubdir = false)
        }
    }

    private data class MediaStoreLocation(
        val relativePath: String?,
        val queriedName: String?,
        val dataPath: String?,
    )

    private fun queryMediaStoreLocation(videoUri: Uri): MediaStoreLocation {
        @Suppress("DEPRECATION")
        val dataColumn = MediaStore.MediaColumns.DATA
        var relativePath: String? = null
        var queriedName: String? = null
        var dataPath: String? = null

        context.contentResolver.query(
            videoUri,
            arrayOf(
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DISPLAY_NAME,
                dataColumn,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val dataCol = cursor.getColumnIndex(dataColumn)
                relativePath = if (relCol >= 0) cursor.getString(relCol)?.takeIf { it.isNotBlank() } else null
                queriedName = if (nameCol >= 0) cursor.getString(nameCol)?.takeIf { it.isNotBlank() } else null
                dataPath = if (dataCol >= 0) cursor.getString(dataCol)?.takeIf { it.isNotBlank() } else null
            }
        }
        return MediaStoreLocation(relativePath = relativePath, queriedName = queriedName, dataPath = dataPath)
    }

    private suspend fun findMediaStoreCompanionSubtitles(
        videoUri: Uri,
        videoDisplayName: String?,
        results: MutableList<Uri>,
    ) {
        val (relativePath, queriedName, dataPath) = queryMediaStoreLocation(videoUri)
        val effectiveName = videoDisplayName ?: queriedName ?: dataPath?.let { File(it).name } ?: return
        val videoBase = SubtitleFileTypes.videoBaseName(effectiveName)
        if (videoBase.isEmpty()) return

        val filesCollection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        if (!relativePath.isNullOrBlank()) {
            queryMediaStoreByRelativePath(filesCollection, relativePath, videoBase, results)
        }
        if (results.isEmpty() && !dataPath.isNullOrBlank()) {
            queryMediaStoreByDataPath(filesCollection, dataPath, videoBase, results)
        }
        if (results.isEmpty()) {
            findCompanionSubtitlesInSafTrees(
                relativePath = relativePath,
                dataPath = dataPath,
                videoBase = videoBase,
                results = results,
            )
        }
    }

    private suspend fun queryMediaStoreByRelativePath(
        filesCollection: Uri,
        relativePath: String,
        videoBase: String,
        results: MutableList<Uri>,
    ) {
        context.contentResolver.query(
            filesCollection,
            arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
            ),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(relativePath),
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = if (idCol >= 0) cursor.getLong(idCol) else -1L
                val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                if (id >= 0L && name != null && SubtitleFileTypes.isMatchingSubtitle(name, videoBase)) {
                    val subUri = ContentUris.withAppendedId(filesCollection, id)
                    results.add(subUri)
                    Log.i(TAG, "Found MediaStore companion subtitle: $name -> $subUri")
                }
            }
        }
    }

    private suspend fun queryMediaStoreByDataPath(
        filesCollection: Uri,
        dataPath: String,
        videoBase: String,
        results: MutableList<Uri>,
    ) {
        val parentPath = dataPath.substringBeforeLast('/', missingDelimiterValue = "")
            .ifEmpty { File(dataPath).parent ?: "" }
        if (parentPath.isBlank()) return

        @Suppress("DEPRECATION")
        val dataColumn = MediaStore.MediaColumns.DATA
        val normalizedParent = parentPath.trimEnd('/')
        context.contentResolver.query(
            filesCollection,
            arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                dataColumn,
            ),
            "$dataColumn LIKE ?",
            arrayOf("$normalizedParent/%"),
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
            val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val candDataCol = cursor.getColumnIndex(dataColumn)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val id = if (idCol >= 0) cursor.getLong(idCol) else -1L
                val candData = if (candDataCol >= 0) cursor.getString(candDataCol) else null
                val candParent = candData?.substringBeforeLast('/', missingDelimiterValue = "")
                    ?.ifEmpty { File(candData).parent }
                if (candParent != null && candParent != parentPath) continue
                val name = (if (nameCol >= 0) cursor.getString(nameCol) else null)
                    ?: candData?.let { File(it).name }
                if (id >= 0L && name != null && SubtitleFileTypes.isMatchingSubtitle(name, videoBase)) {
                    val subUri = ContentUris.withAppendedId(filesCollection, id)
                    results.add(subUri)
                    Log.i(TAG, "Found MediaStore companion subtitle via DATA: $name -> $subUri")
                }
            }
        }
        if (results.isEmpty()) {
            scanLocalDirectory(File(parentPath), videoBase, results)
        }
    }

    private suspend fun findCompanionSubtitlesInSafTrees(
        relativePath: String?,
        dataPath: String?,
        videoBase: String,
        results: MutableList<Uri>,
    ) {
        val (targetVolume, videoRelDir) = resolveStorageRelativeLocation(relativePath, dataPath) ?: return
        val savedUris = customFolderRepository.savedFolderUris.first()
        if (savedUris.isEmpty()) return

        for (treeUri in savedUris) {
            currentCoroutineContext().ensureActive()
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val targetDocId = resolveMatchingTreeDocumentId(treeDocId, targetVolume, videoRelDir) ?: continue
            val childrenUri = runCatching {
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, targetDocId)
            }.getOrNull() ?: continue
            querySafFallbackTree(treeUri, childrenUri, targetDocId, videoBase, results)
        }
    }

    private suspend fun querySafFallbackTree(
        treeRootUri: Uri,
        childrenUri: Uri,
        targetDocId: String,
        videoBase: String,
        results: MutableList<Uri>,
    ) {
        try {
            queryDocumentTreeSubtitles(treeRootUri, childrenUri, videoBase) { docUri, name ->
                if (docUri !in results) {
                    results.add(docUri)
                    Log.i(TAG, "Found MediaStore companion subtitle via SAF fallback: $name -> $docUri")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "SAF subtitle fallback query failed for $targetDocId", e)
        }
    }

    private fun resolveStorageRelativeLocation(
        relativePath: String?,
        dataPath: String?,
    ): Pair<String, String>? {
        if (!dataPath.isNullOrBlank()) {
            val normalizedParent = dataPath.replace('\\', '/').substringBeforeLast('/', "")
            if (normalizedParent == "/storage/emulated/0") {
                return "primary" to ""
            }
            if (normalizedParent.startsWith("/storage/emulated/0/")) {
                return "primary" to normalizedParent.removePrefix("/storage/emulated/0/").trim('/')
            }
            if (normalizedParent.startsWith("/storage/")) {
                val remainder = normalizedParent.removePrefix("/storage/")
                val volume = remainder.substringBefore('/')
                if (volume.isNotEmpty()) {
                    val rel = remainder.substringAfter('/', "").trim('/')
                    return volume to rel
                }
            }
        }
        if (!relativePath.isNullOrBlank()) {
            return "primary" to relativePath.replace('\\', '/').trim('/')
        }
        return null
    }

    private fun resolveMatchingTreeDocumentId(
        treeDocId: String,
        targetVolume: String,
        videoRelDir: String,
    ): String? {
        val colonIdx = treeDocId.indexOf(':')
        if (colonIdx <= 0) return null
        val treeVolume = treeDocId.substring(0, colonIdx)
        if (treeVolume != targetVolume) return null
        val treeRelDir = treeDocId.substring(colonIdx + 1).trim('/')
        return when {
            treeRelDir.isEmpty() -> if (videoRelDir.isEmpty()) treeDocId else "$treeVolume:$videoRelDir"
            videoRelDir == treeRelDir -> treeDocId
            videoRelDir.startsWith("$treeRelDir/") -> {
                val subRel = videoRelDir.removePrefix("$treeRelDir/")
                "$treeDocId/$subRel"
            }
            else -> null
        }
    }

    // The descriptor is handed over with detachFd() on the success path, so lint cannot see the
    // close; the finally block closes it whenever detachment has not happened yet.
    @SuppressLint("Recycle")
    override suspend fun openSubtitle(
        subtitleUri: Uri,
        consume: suspend (String) -> Boolean,
    ): Boolean = openDescriptor(subtitleUri, consume)

    override suspend fun openAudioTrack(
        audioUri: Uri,
        consume: suspend (String) -> Boolean,
    ): Boolean = openDescriptor(audioUri, consume)

    @SuppressLint("Recycle")
    private suspend fun openDescriptor(
        uri: Uri,
        consume: suspend (String) -> Boolean,
    ): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            val target = if (uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)
            ) {
                uri.toString()
            } else {
                uri.path ?: uri.toString()
            }
            return consume(target)
        }

        val pfd = withContext(ioDispatcher) {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Exception) {
                Log.w(TAG, "Failed opening descriptor for $uri: ${t.message}")
                null
            }
        } ?: return false

        var detached = false
        return try {
            currentCoroutineContext().ensureActive()
            val fd = pfd.detachFd()
            detached = true
            if (fd < 0) return false
            val accepted = try {
                consume("fdclose://$fd")
            } catch (t: Throwable) {
                runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
                throw t
            }
            if (!accepted) {
                runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
            }
            accepted
        } finally {
            if (!detached) {
                runCatching { pfd.close() }
            }
        }
    }

    private companion object {
        const val TAG = "DefaultSubtitleRepo"
        const val EXTERNAL_STORAGE_DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"
    }
}
