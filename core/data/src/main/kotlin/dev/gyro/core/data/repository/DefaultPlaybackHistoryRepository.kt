package dev.gyro.core.data.repository

import android.net.Uri
import dev.gyro.core.common.dispatcher.ApplicationScope
import dev.gyro.core.database.dao.PlaybackHistoryDao
import dev.gyro.core.database.entity.PlaybackHistoryEntity
import dev.gyro.core.model.PerFilePlaybackState
import dev.gyro.core.model.PlaybackProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default implementation of [PlaybackHistoryRepository] backed by Room as the SSOT.
 */
@Singleton
class DefaultPlaybackHistoryRepository @Inject constructor(
    private val dao: PlaybackHistoryDao,
    @ApplicationScope private val appScope: CoroutineScope,
) : PlaybackHistoryRepository {

    private val writesSinceTrim = AtomicInteger(0)
    private val writeMutex = Mutex()

    override val progressMap: Flow<Map<String, PlaybackProgress>> =
        dao.observeRecentHistory(MAX_ENTRIES)
            .map { entities -> entities.associate { it.uriString to it.toModel() } }
            .distinctUntilChanged()

    override val recentHistory: Flow<List<PlaybackProgress>> =
        dao.observeRecentHistory(MAX_ENTRIES)
            .map { entities -> entities.map { it.toModel() } }
            .distinctUntilChanged()

    override suspend fun getProgress(uri: Uri): PlaybackProgress? =
        dao.getByUri(uri.toString())?.toModel()

    override suspend fun deleteProgress(uri: Uri) {
        writeMutex.withLock {
            dao.deleteByUri(uri.toString())
        }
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
    ) {
        val uriStr = uri.toString()
        val isNetwork = PlaybackProgress.isNetworkStreamUri(uriStr)

        if (!isNetwork && durationMs <= 0L) return

        if (!isNetwork && positionMs < MIN_RESUME_POSITION_MS) {
            appScope.launch {
                writeMutex.withLock {
                    val existing = dao.getByUri(uriStr)
                    // 误触防护只针对「从未有过有效进度」的记录：打开 1 秒就关掉的第一次
                    // 打开不留垃圾。已有有效进度（看过一段/已看完）的记录不能被一次
                    // 2 秒内的打开关掉抹掉——那是会话监控的正常检查点，不是误触。
                    if (existing == null || existing.positionMs < MIN_RESUME_POSITION_MS) {
                        dao.deleteByUri(uriStr)
                    }
                }
            }
            return
        }

        appScope.launch {
            writeMutex.withLock {
                // 没有新维度时保留库里已探明过的视频宽高与 HDR 标记，避免缓冲期或重置进度时的存盘抹掉元数据。
                val (effectiveWidth, effectiveHeight, effectiveIsHdr) = if (videoWidth > 0 && videoHeight > 0) {
                    Triple(videoWidth, videoHeight, isHdr)
                } else {
                    val existing = dao.getByUri(uriStr)
                    Triple(
                        existing?.videoWidth ?: 0,
                        existing?.videoHeight ?: 0,
                        existing?.isHdr ?: isHdr,
                    )
                }
                dao.upsert(
                    PlaybackHistoryEntity(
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
                        speed = perFileState?.speed,
                        abLoopASeconds = perFileState?.abLoopASeconds,
                        abLoopBSeconds = perFileState?.abLoopBSeconds,
                    )
                )
                if (writesSinceTrim.incrementAndGet() % TRIM_INTERVAL == 0) {
                    dao.trimOldHistory(MAX_ENTRIES)
                }
            }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 500
        const val TRIM_INTERVAL = 25
        const val MIN_RESUME_POSITION_MS = 2_000L
    }
}
