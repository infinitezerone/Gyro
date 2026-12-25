package dev.gyro.core.data.repository

import kotlinx.coroutines.ExperimentalCoroutinesApi
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.app.RecoverableSecurityException
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.permission.MediaPermissionState
import dev.gyro.core.common.permission.MediaPermissionTracker
import dev.gyro.core.common.permission.PermissionRequestAttempt
import dev.gyro.core.common.permission.PermissionRequestOutcome
import dev.gyro.core.common.permission.SharedPrefsMediaPermissionStorage
import dev.gyro.core.common.permission.readMediaPermission
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.data.model.MediaDeleteResult
import dev.gyro.core.database.dao.MediaItemDao
import dev.gyro.core.database.dao.MediaSyncStateDao
import dev.gyro.core.database.entity.MediaItemEntity
import dev.gyro.core.database.entity.MediaSource
import dev.gyro.core.database.entity.MediaSyncStateEntity
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.MediaFolderSummary
import dev.gyro.core.model.MediaSort
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MediaStore and granted SAF folders, persisted as the library's source of truth.
 *
 * Before v9 the scan result lived in a [StateFlow] on this singleton, which meant every cold start
 * re-queried the provider and re-walked every granted folder before the home screen could render
 * anything. The rows now live in Room: a cold start reads the table (instant, no provider access)
 * and a background sync refreshes it with the same diff logic, so the cost of a change is
 * proportional to the number of changed files rather than the size of the library.
 *
 * Staleness: MediaStore changes are caught by a [ContentObserver] plus a generation check, which
 * also lets an unchanged provider skip the scan entirely. SAF has no change feed, so granted folders
 * fall back to a time window ([SAF_STALE_WINDOW_MS]) and the folder-set subscription below.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class DefaultMediaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val scope: CoroutineScope,
    private val customFolderRepository: CustomFolderRepository,
    private val mediaItemDao: MediaItemDao,
    private val syncStateDao: MediaSyncStateDao,
    private val clock: GyroClock = GyroClock.System,
) : MediaRepository {

    private val refreshSignals = Channel<Unit>(Channel.CONFLATED)
    private val pendingSyncFlags = java.util.concurrent.atomic.AtomicInteger(0)

    // 权限以 OS 自检 + 持久化状态为初始真值，作为应用级单一事实来源；
    // 生命周期宿主与弹窗回调通过本仓库更新，变化或部分授权增选时自动联动片库重扫。
    private val permissionTracker = MediaPermissionTracker(SharedPrefsMediaPermissionStorage.from(context))
    private val _mediaPermission = kotlinx.coroutines.flow.MutableStateFlow(
        permissionTracker.readState(readMediaPermission(context), shouldShowRationale = null)
    )
    override val mediaPermission: StateFlow<MediaPermissionState> = _mediaPermission.asStateFlow()

    override fun refreshMediaPermission(
        shouldShowRationale: Boolean?,
        forceRescanIfGranted: Boolean,
    ) {
        val previousSnapshot = _mediaPermission.value.snapshot
        val freshSnapshot = readMediaPermission(context)
        val nextState = permissionTracker.readState(freshSnapshot, shouldShowRationale)
        _mediaPermission.value = nextState
        if (freshSnapshot != previousSnapshot || (forceRescanIfGranted && freshSnapshot.granted)) {
            scheduleRefresh(SYNC_MEDIASTORE)
        }
    }

    override fun beginMediaPermissionRequest(
        shouldShowRationale: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestAttempt = permissionTracker.beginRequest(shouldShowRationale, nowElapsedMs)

    override fun resolveMediaPermissionRequest(
        attempt: PermissionRequestAttempt,
        rationaleAfter: Boolean,
        nowElapsedMs: Long,
    ): PermissionRequestOutcome {
        val previousSnapshot = _mediaPermission.value.snapshot
        val freshSnapshot = readMediaPermission(context)
        val outcome = permissionTracker.resolveRequestResult(
            snapshot = freshSnapshot,
            rationaleAfter = rationaleAfter,
            attempt = attempt,
            nowElapsedMs = nowElapsedMs,
        )
        _mediaPermission.value = outcome.state
        if (freshSnapshot.granted && (freshSnapshot != previousSnapshot || freshSnapshot.isPartial)) {
            scheduleRefresh(SYNC_MEDIASTORE)
        }
        return outcome
    }

    private val syncMutex = Mutex()
    private val _isSyncing = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * `null` until the first sync of this install has ever completed: "never scanned" must stay
     * distinguishable from "scanned and genuinely empty", and the table alone cannot express it.
     */
    private val videos: StateFlow<List<VideoMediaItem>?> =
        combine(
            mediaItemDao.observeVisible(),
            syncStateDao.observeLastSyncedAt(),
        ) { rows, lastSyncedAt ->
            if (lastSyncedAt == null) null else rows.map(MediaItemEntity::toModel)
        }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // MediaStore is a ContentProvider, so a change notification is the only mechanism the
        // platform offers for keeping the table in sync with it. Registered for the process
        // lifetime: data freshness must not depend on which screen happens to be subscribed.
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scheduleRefresh(SYNC_MEDIASTORE)
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                true,
                observer,
            )
        }.onFailure { Log.w(TAG, "MediaStore observer registration failed", it) }

        // Granted SAF folders live in DataStore, not MediaStore, so the provider observer never sees
        // them change. Subscribe for the process lifetime too: a folder added while no screen is
        // collecting must still invalidate the library before the home screen comes back.
        scope.launch {
            customFolderRepository.savedFolderUris
                .distinctUntilChanged()
                .drop(1)
                .collect { scheduleRefresh(SYNC_SAF) }
        }

        scope.launch {
            for (signal in refreshSignals) {
                while (refreshSignals.tryReceive().isSuccess) {
                    // Drain coalesced signals queued before this dispatch.
                }
                val flags = pendingSyncFlags.getAndSet(0)
                if (flags != 0) {
                    try {
                        sync(
                            syncMediaStore = (flags and SYNC_MEDIASTORE) != 0,
                            syncSaf = (flags and SYNC_SAF) != 0,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.e(TAG, "Media sync failed", t)
                        _isSyncing.value = false
                    }
                } else {
                    _isSyncing.value = false
                }
            }
        }
    }

    override fun observeVideos(): StateFlow<List<VideoMediaItem>?> = videos

    override fun observeIsSyncing(): StateFlow<Boolean> = _isSyncing

    // MediaStore 行按当前媒体权限门控：无权限时各查询只覆盖 SAF 目录。
    // 权限快照变化（refreshMediaPermission）自动重开上游查询并联动片库重扫。
    private val includeMediaStoreFlow: kotlinx.coroutines.flow.Flow<Boolean> =
        _mediaPermission.map { it.snapshot.granted }.distinctUntilChanged()

    override fun observeFolderIds(): kotlinx.coroutines.flow.Flow<List<FolderId>> =
        includeMediaStoreFlow.flatMapLatest { granted ->
            mediaItemDao.observeFolderIds(granted).map { ids -> ids.map(::FolderId) }
        }.flowOn(ioDispatcher)

    override fun observeFolderSummaries(): kotlinx.coroutines.flow.Flow<List<MediaFolderSummary>> =
        includeMediaStoreFlow.flatMapLatest { granted ->
            mediaItemDao.observeFolderAggregates(granted).map { rows ->
                rows.map {
                    MediaFolderSummary(
                        folderId = FolderId(it.folderId),
                        folderName = it.folderName,
                        videoCount = it.videoCount,
                        totalSizeBytes = it.totalSizeBytes.coerceAtLeast(0L),
                        latestModified = it.latestModified,
                        previewUriString = it.previewUriString,
                    )
                }
            }
        }.flowOn(ioDispatcher)

    /** 已加载窗口在每次数据库变更时都会整体重发；逐行复用未变的模型，避免重复映射。 */
    private val modelCache = MediaItemModelCache()

    override fun observeFiltered(
        folder: FolderId?,
        search: String,
        sort: MediaSort,
        limit: Int,
        offset: Int,
        excludedFolders: Set<FolderId>,
    ): kotlinx.coroutines.flow.Flow<List<VideoMediaItem>> {
        val (excludedList, hasExcluded) = excludedArgs(folder, excludedFolders)
        return includeMediaStoreFlow.flatMapLatest { granted ->
            mediaItemDao
                .observeFiltered(
                    folder = folder?.value,
                    search = escapeLike(search),
                    sort = sort.code,
                    limit = limit,
                    offset = offset,
                    includeMediaStore = granted,
                    excludedFolders = excludedList,
                    hasExcludedFolders = hasExcluded,
                )
                .map { rows -> modelCache.map(rows) }
        }.flowOn(ioDispatcher)
    }

    override suspend fun getFiltered(
        folder: FolderId?,
        search: String,
        sort: MediaSort,
        limit: Int,
        excludedFolders: Set<FolderId>,
    ): List<VideoMediaItem> {
        val (excludedList, hasExcluded) = excludedArgs(folder, excludedFolders)
        return mediaItemDao
            .observeFiltered(
                folder = folder?.value,
                search = escapeLike(search),
                sort = sort.code,
                limit = limit,
                offset = 0,
                includeMediaStore = _mediaPermission.value.snapshot.granted,
                excludedFolders = excludedList,
                hasExcludedFolders = hasExcluded,
            )
            .first()
            .let(modelCache::map)
    }

    override fun observeFilteredCount(
        folder: FolderId?,
        search: String,
        excludedFolders: Set<FolderId>,
    ): kotlinx.coroutines.flow.Flow<Int> {
        val (excludedList, hasExcluded) = excludedArgs(folder, excludedFolders)
        return includeMediaStoreFlow.flatMapLatest {
            mediaItemDao.observeFilteredCount(
                folder = folder?.value,
                search = escapeLike(search),
                includeMediaStore = it,
                excludedFolders = excludedList,
                hasExcludedFolders = hasExcluded,
            )
        }
    }

    private fun excludedArgs(
        folder: FolderId?,
        excludedFolders: Set<FolderId>,
    ): Pair<List<String>, Boolean> =
        if (folder == null && excludedFolders.isNotEmpty()) {
            excludedFolders.map { it.value } to true
        } else {
            DUMMY_EXCLUDED_FOLDERS to false
        }

    override fun requestRefresh() {
        scheduleRefresh(SYNC_ALL)
    }

    private fun scheduleRefresh(flags: Int) {
        if (flags == 0) return
        pendingSyncFlags.getAndUpdate { it or flags }
        _isSyncing.value = true
        refreshSignals.trySend(Unit)
    }

    override fun ensureLoaded() {
        // Never blocks the caller: the table already has whatever the last process left behind, so
        // this only decides whether a refresh is worth scheduling.
        scope.launch {
            val flags = computeStaleFlags()
            if (flags != 0) scheduleRefresh(flags)
        }
    }

    private suspend fun computeStaleFlags(): Int {
        val now = clock.nowEpochMs()
        var flags = 0

        val store = syncStateDao.get(MediaSource.MEDIASTORE)
        val generation = currentGeneration()
        val mediaStoreStale = when {
            store == null -> true
            generation != null -> generation != store.lastGeneration
            else -> now - store.lastSyncedAt > SAF_STALE_WINDOW_MS
        }
        if (mediaStoreStale) {
            flags = flags or SYNC_MEDIASTORE
        }

        val hasCustomFolders = customFolderRepository.savedFolderUris.first().isNotEmpty()
        val saf = syncStateDao.get(MediaSource.SAF)
        val safStale = hasCustomFolders && saf == null
        if (safStale) {
            flags = flags or SYNC_SAF
        }

        return flags
    }

    override suspend fun getVideos(): List<VideoMediaItem> = withContext(ioDispatcher) {
        val fromStore = queryMediaStore().orEmpty()
        fromStore + scanCustomFoldersDeduped(fromStore)
    }

    override suspend fun getDisplayName(uri: Uri): String? = withContext(ioDispatcher) {
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0) null else cursor.getString(column)?.takeIf { it.isNotBlank() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Missing providers, revoked grants and unsupported metadata must not prevent playback.
            null
        }
    }

    // --- Sync -------------------------------------------------------------------------------

    private suspend fun sync(
        syncMediaStore: Boolean = true,
        syncSaf: Boolean = true,
    ) {
        syncMutex.withLock {
            _isSyncing.value = true
            try {
                val now = clock.nowEpochMs()
                val hasCustomFolders = customFolderRepository.savedFolderUris.first().isNotEmpty()

                val fromStore = if (syncMediaStore) {
                    queryMediaStore()?.also { scanned ->
                        applySource(
                            source = MediaSource.MEDIASTORE,
                            scanned = scanned,
                            now = now,
                            generation = currentGeneration() ?: 0L,
                        )
                    }.also { scanned ->
                        if (scanned == null) {
                            Log.w(TAG, "MediaStore sync skipped: provider unavailable or permission missing")
                        }
                    }
                } else {
                    null
                }

                // When only MediaStore refreshed, hide any visible SAF rows that are now covered by
                // MediaStore without recursively re-walking SAF folders.
                if (syncMediaStore && !syncSaf && fromStore != null) {
                    hideSafDuplicatesOfMediaStore(fromStore, now)
                }

                if (!syncSaf) return

                // 未授媒体权限且未添加任何 SAF 目录时，不要写入 SAF 空同步时间戳，
                // 否则会把首次“未扫描 (null)”提前污染成“已扫描为空 (Ready(empty))”，导致授权后先闪一帧暂无视频。
                if (!hasCustomFolders &&
                    syncStateDao.get(MediaSource.SAF) == null &&
                    fromStore == null &&
                    syncStateDao.get(MediaSource.MEDIASTORE) == null
                ) {
                    return
                }

                // 仅在系统媒体权限开启时以活跃的 MediaStore 记录作为去重基线；
                // 若未授予媒体权限，SAF 不应被历史上软删除或旧缓存的 MediaStore 记录过滤掉。
                val storeBaseline = when {
                    fromStore != null -> fromStore
                    readMediaPermission(context).granted -> mediaItemDao.getBySource(MediaSource.MEDIASTORE)
                        .filter { it.isVisible }
                        .map { it.toModel() }
                    else -> emptyList()
                }
                val custom = scanCustomFoldersDeduped(storeBaseline)
                applySource(
                    source = MediaSource.SAF,
                    scanned = custom,
                    now = now,
                    generation = 0L,
                )
            } finally {
                _isSyncing.value = false
            }
        }
    }

    private suspend fun hideSafDuplicatesOfMediaStore(
        storeItems: List<VideoMediaItem>,
        now: Long,
    ) {
        if (storeItems.isEmpty()) return
        val visibleSaf = mediaItemDao.getBySource(MediaSource.SAF).filter { it.isVisible }
        if (visibleSaf.isEmpty()) return
        val seenUris = storeItems.mapTo(HashSet(storeItems.size * 2)) { it.uriString }
        val seenNameSizes = storeItems.mapTo(HashSet(storeItems.size * 2)) { it.displayName to it.sizeBytes }
        val duplicatedUris = visibleSaf
            .filter { row -> row.uri in seenUris || (row.displayName to row.sizeBytes) in seenNameSizes }
            .map { it.uri }
        duplicatedUris.chunked(IN_CLAUSE_CHUNK).forEach { chunk ->
            mediaItemDao.markInvisible(chunk, now)
        }
    }

    /**
     * Writes a scan result as a diff: only rows whose metadata actually changed are rewritten, and
     * rows the scan no longer found are soft-deleted instead of removed, so history and favorites
     * keep a metadata row to resolve against.
     */
    private suspend fun applySource(
        source: String,
        scanned: List<VideoMediaItem>,
        now: Long,
        generation: Long,
    ) {
        val existing = mediaItemDao.getBySource(source).associateBy { it.uri }
        val scannedUris = HashSet<String>(scanned.size * 2)
        val upserts = ArrayList<MediaItemEntity>()

        for (item in scanned) {
            scannedUris += item.uriString
            val incoming = item.toEntity(source, now)
            val previous = existing[item.uriString]
            // A soft-deleted row that reappeared (permission restored, folder re-granted) must be
            // brought back even though its metadata is identical.
            if (previous == null || previous.differsFrom(incoming) || !previous.isVisible) {
                upserts += incoming
            }
        }
        if (upserts.isNotEmpty()) mediaItemDao.upsertAll(upserts)

        val vanished = existing.keys.filterNot(scannedUris::contains)
        vanished.chunked(IN_CLAUSE_CHUNK).forEach { chunk ->
            mediaItemDao.markInvisible(chunk, now)
        }

        syncStateDao.upsert(
            MediaSyncStateEntity(
                source = source,
                lastSyncedAt = now,
                lastGeneration = generation,
            )
        )
    }

    @SuppressLint("NewApi")
    private fun currentGeneration(): Long? = runCatching {
        // getGeneration(Context, String) arrived in API 30. On 29 the call throws NoSuchMethodError,
        // which runCatching absorbs: the observer and the time window remain the triggers there.
        MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL)
    }.getOrNull()

    /**
     * `null` when the provider could not be read at all, so a missing permission never turns into
     * "the library is empty" and wipes the visible set.
     */
    private suspend fun queryMediaStore(): List<VideoMediaItem>? = withContext(ioDispatcher) {
        if (!readMediaPermission(context).granted) return@withContext null
        val videoList = mutableListOf<VideoMediaItem>()
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.ORIENTATION,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.MIME_TYPE,
        )

        val selection = "${MediaStore.Video.Media.IS_PENDING} = 0"
        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"

        return@withContext try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val widthColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val orientationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.ORIENTATION)
                val dateModifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val bucketColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                // 这两个列不是所有 provider/卷都返回，缺失时按「无标识」处理，不能因此整批扫描失败。
                val relativePathColumn = cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                val bucketIdColumn = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
                val mimeTypeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)

                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = cursor.getLong(idColumn)
                    val name = cursor.getString(nameColumn) ?: "Unknown"
                    val duration = cursor.getLong(durationColumn)
                    val size = cursor.getLong(sizeColumn)
                    val rawWidth = cursor.getInt(widthColumn)
                    val rawHeight = cursor.getInt(heightColumn)
                    val orientation = if (orientationColumn >= 0) cursor.getInt(orientationColumn) else 0
                    val (width, height) = if (orientation % 180 != 0) {
                        rawHeight to rawWidth
                    } else {
                        rawWidth to rawHeight
                    }

                    videoList.add(
                        VideoMediaItem(
                            id = id,
                            uriString = ContentUris.withAppendedId(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                                id,
                            ).toString(),
                            displayName = name,
                            durationMs = duration,
                            sizeBytes = size,
                            width = width,
                            height = height,
                            dateModified = cursor.getLong(dateModifiedColumn),
                            folderName = cursor.getString(bucketColumn) ?: "Videos",
                            mimeType = cursor.getString(mimeTypeColumn),
                            folderKey = mediaStoreFolderKey(
                                relativePath = if (relativePathColumn >= 0) {
                                    cursor.getString(relativePathColumn)
                                } else {
                                    null
                                },
                                bucketId = if (bucketIdColumn >= 0) cursor.getLong(bucketIdColumn) else 0L,
                            ),
                        )
                    )
                }
            }
            videoList
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore video query failed", e)
            null
        }
    }

    /**
     * Granted folders overlap with MediaStore (a Downloads video is usually in both), so anything
     * already covered by [baseline] is dropped — by uri and, for copies that live elsewhere on the
     * same device, by name+size.
     */
    private suspend fun scanCustomFoldersDeduped(baseline: List<VideoMediaItem>): List<VideoMediaItem> {
        val customVideos = try {
            customFolderRepository.scanCustomFolders()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Custom folder scan failed", e)
            return emptyList()
        }
        val seenUris = baseline.mapTo(HashSet()) { it.uriString }
        val seenNameSizes = baseline.mapTo(HashSet()) { it.displayName to it.sizeBytes }
        return customVideos.filter { item ->
            val nameSize = item.displayName to item.sizeBytes
            if (item.uriString in seenUris || nameSize in seenNameSizes) {
                false
            } else {
                seenUris += item.uriString
                seenNameSizes += nameSize
                true
            }
        }
    }

    override suspend fun deleteVideo(uri: Uri): MediaDeleteResult = withContext(ioDispatcher) {
        try {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                val deleted = DocumentsContract.deleteDocument(context.contentResolver, uri)
                if (deleted) {
                    forget(listOf(uri.toString()))
                    MediaDeleteResult.Deleted
                } else {
                    MediaDeleteResult.Failed("DocumentsContract.deleteDocument returned false")
                }
            } else {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                        try {
                            val rows = context.contentResolver.delete(uri, null, null)
                            if (rows > 0) {
                                forget(listOf(uri.toString()))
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
                                forget(listOf(uri.toString()))
                                MediaDeleteResult.Deleted
                            } else {
                                MediaDeleteResult.Failed("Delete returned 0 rows")
                            }
                        } catch (recoverable: RecoverableSecurityException) {
                            MediaDeleteResult.RequiresIntentSender(recoverable.userAction.actionIntent.intentSender)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to delete video $uri", t)
            MediaDeleteResult.Failed(t.message, t)
        }
    }

    /** Drops the row immediately so the library does not wait for the observer to catch up. */
    private suspend fun forget(uris: List<String>) {
        mediaItemDao.delete(uris)
        var flags = 0
        for (uri in uris) {
            val isSafDoc = uri.contains("com.android.externalstorage.documents") ||
                runCatching { DocumentsContract.isDocumentUri(context, uri.toUri()) }.getOrDefault(false)
            flags = flags or if (isSafDoc) SYNC_SAF else SYNC_MEDIASTORE
        }
        scheduleRefresh(if (flags != 0) flags else SYNC_ALL)
    }

    private companion object {
        const val TAG = "DefaultMediaRepository"

        val DUMMY_EXCLUDED_FOLDERS = listOf("")

        const val SYNC_MEDIASTORE = 1 shl 0
        const val SYNC_SAF = 1 shl 1
        const val SYNC_ALL = SYNC_MEDIASTORE or SYNC_SAF

        /**
         * Fallback staleness window for MediaStore on API 29 where `getGeneration()` is unavailable.
         * SAF folders no longer auto-rescan on a timer and only refresh on folder changes or manual pull.
         */
        const val SAF_STALE_WINDOW_MS = 30 * 60 * 1000L

        /** SQLite caps host parameters per statement, so IN-lists go out in batches. */
        const val IN_CLAUSE_CHUNK = 200
    }
}

/**
 * Search text travels into a `LIKE` pattern, where `%` and `_` are wildcards. A user typing "100%"
 * wants that file, not the whole library.
 */
private fun escapeLike(raw: String): String = raw
    .replace("\\", "\\\\")
    .replace("%", "\\%")
    .replace("_", "\\_")

private fun MediaItemEntity.toModel(): VideoMediaItem = VideoMediaItem(
    id = mediaId,
    uriString = uri,
    displayName = displayName,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    width = width,
    height = height,
    dateModified = dateModified,
    folderName = folderName,
    mimeType = mimeType,
    folderKey = folderKey,
)

/**
 * MediaStore 的文件夹标识：优先 `RELATIVE_PATH`（可读、随重命名更新），退到 `BUCKET_ID`
 * （父路径哈希，老卷或异常行可能没有 path）。两者都拿不到时才返回 null，由调用方回落到 uri 推导。
 */
internal fun mediaStoreFolderKey(relativePath: String?, bucketId: Long): String? {
    val path = relativePath?.trim()?.trimEnd('/')
    if (!path.isNullOrEmpty()) return "ms:$path"
    return if (bucketId != 0L) "ms:bucket:$bucketId" else null
}

private fun VideoMediaItem.toEntity(source: String, now: Long): MediaItemEntity = MediaItemEntity(
    uri = uriString,
    source = source,
    mediaId = id,
    displayName = displayName,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    width = width,
    height = height,
    dateModified = dateModified,
    folderName = folderName,
    folderKey = folderKey,
    mimeType = mimeType,
    isVisible = true,
    metadataUpdatedAt = now,
)

/** Field-by-field: a re-sync of thousands of unchanged rows must not touch the database. */
private fun MediaItemEntity.differsFrom(other: MediaItemEntity): Boolean =
    displayName != other.displayName ||
        durationMs != other.durationMs ||
        sizeBytes != other.sizeBytes ||
        width != other.width ||
        height != other.height ||
        dateModified != other.dateModified ||
        folderName != other.folderName ||
        // 升级后首次扫描会给历史行补上 folderKey，不比较它就永远写不进去。
        folderKey != other.folderKey ||
        mimeType != other.mimeType

/**
 * 列表窗口每次数据库变更都会整体重发：库扫描连续写入几千行时，未变的行若也重新映射，
 * 既浪费 CPU，又让 Compose 拿到一批全新对象去比对。这里按 uri 缓存上一次的映射结果，
 * 只有模型相关字段变化时才重建。
 */
internal class MediaItemModelCache(private val maxEntries: Int = MAX_ENTRIES) {

    private data class Entry(val row: MediaItemEntity, val model: VideoMediaItem)

    private val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()

    fun map(rows: List<MediaItemEntity>): List<VideoMediaItem> = rows.map { row ->
        val cached = entries[row.uri]
        if (cached != null && cached.row.mediaId == row.mediaId && !row.differsFrom(cached.row)) {
            cached.model
        } else {
            row.toModel().also { model ->
                if (entries.size >= maxEntries) entries.clear()
                entries[row.uri] = Entry(row, model)
            }
        }
    }

    companion object {
        const val MAX_ENTRIES = 8_192
    }
}
