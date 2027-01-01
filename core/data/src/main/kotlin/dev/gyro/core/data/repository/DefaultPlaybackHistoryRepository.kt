package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.data.identity.MediaIdentityResolver
import dev.gyro.core.model.CustomHttpHeaders
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PersistedExternalSubtitle
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.network.RemoteCredentialsCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.ContinuationInterceptor
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default implementation of [PlaybackHistoryRepository] backed by Room as the SSOT.
 */
@Singleton
class DefaultPlaybackHistoryRepository private constructor(
    private val dao: PlaybackHistoryDao,
    @ApplicationScope private val appScope: CoroutineScope,
    private val cipher: RemoteCredentialsCipher,
    private val ioDispatcher: CoroutineDispatcher?,
    private val externalSubtitleStore: ExternalSubtitleStore,
    private val identityResolver: MediaIdentityResolver?,
    @Suppress("UnusedPrivateProperty") marker: Unit,
) : PlaybackHistoryRepository {

    @Inject
    constructor(
        dao: PlaybackHistoryDao,
        @ApplicationScope appScope: CoroutineScope,
        cipher: RemoteCredentialsCipher,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        externalSubtitleStore: ExternalSubtitleStore = NoOpExternalSubtitleStore,
        identityResolver: MediaIdentityResolver? = null,
    ) : this(
        dao = dao,
        appScope = appScope,
        cipher = cipher,
        ioDispatcher = ioDispatcher,
        externalSubtitleStore = externalSubtitleStore,
        identityResolver = identityResolver,
        marker = Unit,
    )

    /** Lets JVM unit tests that do not inject Keystore construct it directly. */
    constructor(
        dao: PlaybackHistoryDao,
        appScope: CoroutineScope,
        externalSubtitleStore: ExternalSubtitleStore = NoOpExternalSubtitleStore,
        identityResolver: MediaIdentityResolver? = null,
    ) : this(
        dao = dao,
        appScope = appScope,
        cipher = PassThroughRemoteCredentialsCipher,
        ioDispatcher = appScope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher,
        externalSubtitleStore = externalSubtitleStore,
        identityResolver = identityResolver,
        marker = Unit,
    )

    private val writesSinceTrim = AtomicInteger(0)
    private val writeMutex = Mutex()
    private val writeChannel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val clearEpoch = AtomicLong(0L)
    private val writeSequence = AtomicLong(0L)
    private val uriDeleteSequence = ConcurrentHashMap<String, Long>()

    init {
        appScope.launch {
            for (op in writeChannel) {
                writeMutex.withLock {
                    try {
                        op()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep the writer loop alive if an individual Room write fails.
                    }
                }
            }
        }
    }

    override val progressMap: Flow<Map<String, PlaybackProgress>> =
        dao.observeRecentHistory(MAX_ENTRIES)
            .map { entities ->
                buildMap {
                    for (entity in entities) {
                        val progress = entity.toSummaryModel()
                        // Last playback URI keeps existing UI lookups working; the identity alias
                        // lets the same progress be found after switching to a downloaded copy.
                        put(entity.uriString, progress)
                        if (progress.identity != entity.uriString) put(progress.identity, progress)
                    }
                }
            }
            .distinctUntilChanged()
            .let { if (ioDispatcher != null) it.flowOn(ioDispatcher) else it }

    override val recentHistory: Flow<List<PlaybackProgress>> =
        dao.observeRecentHistory(MAX_ENTRIES)
            .map { entities -> entities.map { it.toSummaryModel() } }
            .distinctUntilChanged()
            .let { if (ioDispatcher != null) it.flowOn(ioDispatcher) else it }

    override fun observeRecentNetworkHistory(limit: Int): Flow<List<PlaybackProgress>> =
        dao.observeRecentNetworkHistory(limit.coerceAtLeast(0))
            .map { entities -> entities.map { it.toSummaryModel() } }
            .distinctUntilChanged()
            .let { if (ioDispatcher != null) it.flowOn(ioDispatcher) else it }

    override suspend fun getProgress(uri: Uri): PlaybackProgress? {
        val uriStr = uri.toString()
        // Do not await a local-file fingerprint here: this runs before engine.load() and must
        // not delay first playback on slow storage. Stable refs and already-cached local
        // identities are cheap; otherwise the legacy uri-keyed row is the fallback.
        val identity = identityResolver?.resolveCachedOrStable(uriStr) ?: uriStr
        return (dao.getByIdentity(identity) ?: dao.getByUri(uriStr))?.toDecryptedModel()
    }

    private suspend fun resolveIdentityOrLegacy(uriString: String): String =
        identityResolver?.resolve(uriString) ?: uriString

    /** List flows use the summary model: skips Keystore decryption and keeps ciphertext out of UI models; playback decrypts a single item via [getProgress]. */
    private fun PlaybackHistoryEntity.toSummaryModel(): PlaybackProgress {
        val model = toModel()
        return if (model.httpHeadersRaw.isEmpty()) model else model.copy(httpHeadersRaw = "")
    }

    private fun PlaybackHistoryEntity.toDecryptedModel(): PlaybackProgress {
        val model = toModel()
        return if (model.httpHeadersRaw.isEmpty()) {
            model
        } else {
            model.copy(httpHeadersRaw = cipher.decryptPrefixed(model.httpHeadersRaw))
        }
    }

    override suspend fun deleteProgress(uri: Uri) {
        val uriStr = uri.toString()
        val identity = resolveIdentityOrLegacy(uriStr)
        writeMutex.withLock {
            uriDeleteSequence[uriStr] = writeSequence.incrementAndGet()
            dao.deleteByIdentity(identity)
            dao.deleteByUri(uriStr)
            pruneUnreferencedExternalSubtitles()
        }
    }

    override suspend fun clearAll() {
        writeMutex.withLock {
            clearEpoch.incrementAndGet()
            uriDeleteSequence.clear()
            dao.clearAll()
            externalSubtitleStore.clearAll()
        }
    }

    override suspend fun clearAllExternalSubtitles() {
        writeMutex.withLock {
            dao.clearAllExternalSubtitles()
            externalSubtitleStore.clearAll()
        }
    }

    private suspend fun pruneUnreferencedExternalSubtitles() {
        val referenced = dao.getAllHistory()
            .asSequence()
            .flatMap { entity ->
                PersistedExternalSubtitle.parse(entity.externalSubtitlesRaw.orEmpty()).asSequence()
            }
            .map { it.fileName }
            .toSet()
        externalSubtitleStore.pruneUnreferenced(referenced)
    }

    override fun saveProgress(
        uri: Uri,
        positionMs: Long,
        durationMs: Long,
        title: String,
        perFileState: PerFilePlaybackState?,
        videoWidth: Int,
        videoHeight: Int,
        isHdr: Boolean,
        httpHeaders: Map<String, String>?,
    ) {
        val uriStr = uri.toString()
        if (isTemporaryExternalContentUri(uriStr)) return
        val isNetwork = PlaybackProgress.isNetworkStreamUri(uriStr)
        if (!isNetwork && durationMs <= 0L) return

        val seq = writeSequence.incrementAndGet()
        val capturedClearEpoch = clearEpoch.get()

        if (!isNetwork && positionMs < MIN_RESUME_POSITION_MS) {
            enqueueDeleteIfUnstarted(uriStr, seq, capturedClearEpoch)
            return
        }

        enqueueUpsertProgress(
            uriStr = uriStr,
            seq = seq,
            capturedClearEpoch = capturedClearEpoch,
            positionMs = positionMs,
            durationMs = durationMs,
            title = title,
            perFileState = perFileState,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            isHdr = isHdr,
            httpHeaders = httpHeaders,
        )
    }

    private fun isWriteStale(uriStr: String, seq: Long, capturedClearEpoch: Long): Boolean =
        clearEpoch.get() != capturedClearEpoch || (uriDeleteSequence[uriStr] ?: 0L) > seq

    private fun enqueueDeleteIfUnstarted(uriStr: String, seq: Long, capturedClearEpoch: Long) {
        writeChannel.trySend {
            if (isWriteStale(uriStr, seq, capturedClearEpoch)) return@trySend
            val identity = resolveIdentityOrLegacy(uriStr)
            val existing = dao.getByIdentity(identity) ?: dao.getByUri(uriStr)
            // Accidental-touch protection only applies to records that never had valid progress: opening for 1 second and
            // closing the first time leaves no junk. Records with valid progress (watched part / finished) must not be erased by a single
            // open-close within 2 seconds: that is a normal checkpoint of session tracking, not an accidental touch.
            if (existing == null || existing.positionMs < MIN_RESUME_POSITION_MS) {
                dao.deleteByIdentity(identity)
                dao.deleteByUri(uriStr)
                if (existing != null && existing.identity != identity) {
                    dao.deleteByIdentity(existing.identity)
                }
                pruneUnreferencedExternalSubtitles()
            }
        }
    }

    private fun enqueueUpsertProgress(
        uriStr: String,
        seq: Long,
        capturedClearEpoch: Long,
        positionMs: Long,
        durationMs: Long,
        title: String,
        perFileState: PerFilePlaybackState?,
        videoWidth: Int,
        videoHeight: Int,
        isHdr: Boolean,
        httpHeaders: Map<String, String>?,
    ) {
        writeChannel.trySend {
            if (isWriteStale(uriStr, seq, capturedClearEpoch)) return@trySend
            val identity = resolveIdentityOrLegacy(uriStr)
            val isNetwork = PlaybackProgress.isNetworkStreamUri(uriStr)
            val shouldLoadExisting = videoWidth <= 0 ||
                videoHeight <= 0 ||
                httpHeaders == null ||
                (isNetwork && positionMs < MIN_RESUME_POSITION_MS)
            val existing = if (shouldLoadExisting) dao.getByIdentity(identity) else null
            val legacy = dao.getByUri(uriStr)?.takeIf { it.identity != identity }
            val preserved = existing ?: legacy
            val preserveExistingPosition = shouldPreserveNetworkPosition(isNetwork, positionMs, preserved)
            if (preserveExistingPosition && httpHeaders == null) return@trySend
            dao.upsert(
                buildMergedHistoryEntity(
                    uriStr = uriStr,
                    identity = identity,
                    positionMs = if (preserveExistingPosition) checkNotNull(preserved).positionMs else positionMs,
                    durationMs = resolveMergedDurationMs(preserveExistingPosition, durationMs, preserved),
                    title = title,
                    perFileState = perFileState,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    isHdr = isHdr,
                    httpHeaders = httpHeaders,
                    preserved = preserved,
                )
            )
            // A pre-identity local row (identity was its uriString) is folded into the new
            // fingerprint row instead of leaving two history entries for the same content.
            if (legacy != null) dao.deleteByIdentity(legacy.identity)
            if (writesSinceTrim.incrementAndGet() % TRIM_INTERVAL == 0) {
                dao.trimOldHistory(MAX_ENTRIES)
                pruneUnreferencedExternalSubtitles()
            }
        }
    }

    private fun shouldPreserveNetworkPosition(
        isNetwork: Boolean,
        positionMs: Long,
        preserved: PlaybackHistoryEntity?,
    ): Boolean = isNetwork &&
        positionMs < MIN_RESUME_POSITION_MS &&
        preserved != null &&
        preserved.positionMs >= MIN_RESUME_POSITION_MS

    private fun resolveMergedDurationMs(
        preserveExistingPosition: Boolean,
        durationMs: Long,
        preserved: PlaybackHistoryEntity?,
    ): Long = if (preserveExistingPosition && durationMs <= 0L && preserved != null) {
        preserved.durationMs
    } else {
        durationMs
    }

    private fun buildMergedHistoryEntity(
        uriStr: String,
        identity: String,
        positionMs: Long,
        durationMs: Long,
        title: String,
        perFileState: PerFilePlaybackState?,
        videoWidth: Int,
        videoHeight: Int,
        isHdr: Boolean,
        httpHeaders: Map<String, String>?,
        preserved: PlaybackHistoryEntity?,
    ): PlaybackHistoryEntity {
        val hasDimensions = videoWidth > 0 && videoHeight > 0
        // Without new dimensions, keep the video size and HDR flag already discovered in the database so saving during buffering or a progress reset does not wipe metadata.
        val effectiveWidth = if (hasDimensions) videoWidth else (preserved?.videoWidth ?: 0)
        val effectiveHeight = if (hasDimensions) videoHeight else (preserved?.videoHeight ?: 0)
        val effectiveIsHdr = if (hasDimensions) isHdr else (preserved?.isHdr ?: isHdr)
        val effectiveHeadersRaw = httpHeaders?.let { cipher.encryptPrefixed(CustomHttpHeaders.serialize(it)) }
            ?: preserved?.httpHeadersRaw.orEmpty()
        return PlaybackHistoryEntity(
            uriString = uriStr,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = System.currentTimeMillis(),
            title = title,
            videoWidth = effectiveWidth,
            videoHeight = effectiveHeight,
            isHdr = effectiveIsHdr,
            subtitleDelaySec = perFileState?.subtitleDelaySec,
            audioDelaySec = perFileState?.audioDelaySec,
            audioTrackId = perFileState?.audioTrackId,
            subtitleTrackId = perFileState?.subtitleTrackId,
            secondarySubtitleTrackId = perFileState?.secondarySubtitleTrackId,
            externalSubtitlesRaw = perFileState?.externalSubtitles
                ?.takeIf { it.isNotEmpty() }
                ?.let(PersistedExternalSubtitle::serialize),
            httpHeadersRaw = effectiveHeadersRaw,
            identity = identity,
        )
    }

    private companion object {
        const val MAX_ENTRIES = 500
        const val TRIM_INTERVAL = 25
        const val MIN_RESUME_POSITION_MS = 2_000L
    }

    private object PassThroughRemoteCredentialsCipher : RemoteCredentialsCipher {
        override fun encrypt(plainText: String): String = plainText
        override fun decrypt(cipherText: String): String = cipherText
    }
}

/** Temporary `content://` URI from an external file manager or the system single-file picker (neither MediaStore nor persisted SAF `/tree/`); permission expires on restart, so it is not recorded in playback history. */
internal fun isTemporaryExternalContentUri(uriString: String): Boolean {
    if (!uriString.startsWith("content://", ignoreCase = true)) return false
    val withoutScheme = uriString.substring("content://".length)
    val authority = withoutScheme.substringBefore('/').lowercase()
    if (authority == "media") return false
    return !withoutScheme.contains("/tree/", ignoreCase = true)
}
