package dev.gyro.engine.tracks

import dev.gyro.core.model.ChapterInfo
import dev.gyro.engine.EngineSubsystem
import dev.gyro.engine.MpvEvent
import dev.gyro.engine.MpvNativeBridge
import dev.gyro.engine.SerialTaskQueue
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.state.PlaybackStore
import dev.gyro.engine.trace.EngineLog
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Manages audio, video, and subtitle tracks as well as chapter parsing and selection.
 */
class TrackAndChapterManager(
    private val bridge: MpvNativeBridge,
    private val store: PlaybackStore = PlaybackStore(),
    private val metadataQueue: SerialTaskQueue? = null,
    private val shouldOffloadMetadata: () -> Boolean = { false },
) : EngineSubsystem, dev.gyro.engine.api.controller.TrackController {

    companion object {
        private const val TAG = "TrackAndChapterManager"
        private const val MAX_MISSING_FONTS = 10
        private const val NO_PENDING_EPOCH = -1L
    }

    private val pendingTracksEpoch = AtomicLong(NO_PENDING_EPOCH)
    private val pendingChaptersEpoch = AtomicLong(NO_PENDING_EPOCH)
    private val pendingEditionsEpoch = AtomicLong(NO_PENDING_EPOCH)
    private val refreshGeneration = AtomicLong(0L)

    private val _tracks = store.property({ it.tracks }) { s, v -> s.copy(tracks = v) }
    override val tracks: StateFlow<List<TrackInfo>> = _tracks.asStateFlow()

    private val _chapters = store.property({ it.chapters }) { s, v -> s.copy(chapters = v) }
    override val chapters: StateFlow<List<ChapterInfo>> = _chapters.asStateFlow()

    private val _currentChapter = store.property({ it.currentChapter }) { s, v -> s.copy(currentChapter = v) }
    override val currentChapter: StateFlow<Int> = _currentChapter.asStateFlow()

    private val _secondarySubId = store.property({ it.secondarySubId }) { s, v -> s.copy(secondarySubId = v) }
    override val secondarySubId: StateFlow<Int> = _secondarySubId.asStateFlow()

    private val _editions = store.property({ it.editions }) { s, v -> s.copy(editions = v) }
    override val editions: StateFlow<List<EditionInfo>> = _editions.asStateFlow()

    private val _missingSubtitleFonts =
        store.property({ it.missingSubtitleFonts }) { s, v -> s.copy(missingSubtitleFonts = v) }
    override val missingSubtitleFonts: StateFlow<List<String>> = _missingSubtitleFonts.asStateFlow()

    override fun registerObservers() {
        bridge.observeProperty("track-list", MpvNativeBridge.Format.NONE)
        bridge.observeProperty("chapter-list", MpvNativeBridge.Format.NONE)
        bridge.observeProperty("chapter", MpvNativeBridge.Format.INT64)
        bridge.observeProperty("secondary-sid", MpvNativeBridge.Format.INT64)
        bridge.observeProperty("edition-list", MpvNativeBridge.Format.NONE)
        bridge.observeProperty("edition", MpvNativeBridge.Format.INT64)
    }

    private fun scheduleMetadataRefresh(
        pendingEpoch: AtomicLong,
        epoch: Long,
        action: (expectedEpoch: Long, expectedGeneration: Long) -> Unit,
    ) {
        val queue = metadataQueue
        if (queue != null && shouldOffloadMetadata()) {
            // Monotonically upgrade the pending epoch so a newer switch coalesced behind a stale
            // queued task is never dropped, and a late stale event can never downgrade it.
            val previous = pendingEpoch.getAndAccumulate(epoch) { current, incoming ->
                if (incoming > current) incoming else current
            }
            if (previous != NO_PENDING_EPOCH) return
            queue.execute {
                // Read generation BEFORE clearing pendingEpoch; cancelPendingMetadataRefreshes()
                // clears pendingEpoch BEFORE incrementing generation. This ensures a cancelled
                // task either sees NO_PENDING_EPOCH here or fails isStaleRefresh() before writing.
                val generation = refreshGeneration.get()
                val targetEpoch = pendingEpoch.getAndSet(NO_PENDING_EPOCH)
                if (
                    targetEpoch != NO_PENDING_EPOCH &&
                    targetEpoch == bridge.currentEpoch() &&
                    generation == refreshGeneration.get()
                ) {
                    action(targetEpoch, generation)
                }
            }
        } else {
            action(epoch, refreshGeneration.get())
        }
    }

    private fun isStaleRefresh(expectedEpoch: Long?, expectedGeneration: Long?): Boolean {
        if (expectedEpoch != null && expectedEpoch != bridge.currentEpoch()) return true
        if (expectedGeneration != null && expectedGeneration != refreshGeneration.get()) return true
        return false
    }

    private fun cancelPendingMetadataRefreshes() {
        pendingTracksEpoch.set(NO_PENDING_EPOCH)
        pendingChaptersEpoch.set(NO_PENDING_EPOCH)
        pendingEditionsEpoch.set(NO_PENDING_EPOCH)
        refreshGeneration.incrementAndGet()
    }

    override fun onEvent(event: MpvEvent) {
        when (event) {
            is MpvEvent.Lifecycle -> when (event.id) {
                MpvNativeBridge.Event.FILE_LOADED -> {
                    scheduleMetadataRefresh(pendingTracksEpoch, event.epoch, ::refreshTracksInternal)
                    scheduleMetadataRefresh(pendingChaptersEpoch, event.epoch, ::refreshChaptersInternal)
                    scheduleMetadataRefresh(pendingEditionsEpoch, event.epoch, ::refreshEditionsInternal)
                }
                MpvNativeBridge.Event.TRACKS_CHANGED ->
                    scheduleMetadataRefresh(pendingTracksEpoch, event.epoch, ::refreshTracksInternal)
                MpvNativeBridge.Event.END_FILE, MpvNativeBridge.Event.SHUTDOWN -> {
                    cancelPendingMetadataRefreshes()
                    clearChapters()
                    clearEditions()
                    clearMissingSubtitleFonts()
                }
            }
            is MpvEvent.EndFile -> when (event.reason) {
                MpvNativeBridge.EndReason.EOF,
                MpvNativeBridge.EndReason.QUIT,
                MpvNativeBridge.EndReason.ERROR -> {
                    cancelPendingMetadataRefreshes()
                    clearChapters()
                    clearEditions()
                    clearMissingSubtitleFonts()
                }
            }
            is MpvEvent.MissingSubtitleFont -> onMissingSubtitleFont(event.fontFamily)
            is MpvEvent.PropertyChanged -> when (event.name) {
                "track-list" ->
                    scheduleMetadataRefresh(pendingTracksEpoch, event.epoch, ::refreshTracksInternal)
                "chapter-list" ->
                    scheduleMetadataRefresh(pendingChaptersEpoch, event.epoch, ::refreshChaptersInternal)
                "edition-list" ->
                    scheduleMetadataRefresh(pendingEditionsEpoch, event.epoch, ::refreshEditionsInternal)
                // "no" 之类的非数值值会以 MPV_FORMAT_NONE 回调（无数据），必须按关闭处理，
                // 否则关闭次字幕后 UI 仍停留在旧的选中轨道。
                "secondary-sid" -> _secondarySubId.value = 0
            }
            is MpvEvent.LongProperty -> {
                when (event.name) {
                    "chapter" -> onChapterPropertyChanged(event.value.toInt())
                    "secondary-sid" -> _secondarySubId.value = event.value.toInt()
                    "edition" -> onEditionPropertyChanged(event.value.toInt())
                }
            }
            else -> Unit
        }
    }

    override fun reset() {
        cancelPendingMetadataRefreshes()
        clearTracksAndChapters()
    }

    fun observeEvents(scope: CoroutineScope): Job =
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect(::onEvent)
        }

    fun refreshTracks() {
        refreshTracksInternal(expectedEpoch = null, expectedGeneration = null)
    }

    @Synchronized
    private fun refreshTracksInternal(expectedEpoch: Long?, expectedGeneration: Long?) {
        try {
            val count = bridge.getLong("track-list/count") ?: 0L
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            val activeSid = bridge.getLong("sid")?.toInt()?.takeIf { it > 0 }
            val secondary = _secondarySubId.value
            val trackList = (0 until count).map { index ->
                readTrackInfo(index = index, activeSid = activeSid, secondary = secondary)
            }
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            _tracks.value = trackList
            // 次字幕指向的轨道可能随换片/轨道刷新消失，或者变成当前主字幕轨，必须同步清掉，
            // 否则同一条字幕会被渲染两次，UI 也会显示一个不存在的次字幕。
            val subtitleIds = trackList
                .filter { it.type == TrackType.SUBTITLE }
                .mapTo(mutableSetOf()) { it.id }
            val primarySubId = activeSid
                ?: trackList.firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }?.id
                ?: 0
            // 次字幕只在“有主字幕且与主字幕不同”时才有意义；主字幕关闭或指向同一轨道都必须清掉。
            if (secondary > 0 &&
                (secondary !in subtitleIds || secondary == primarySubId || primarySubId == 0)
            ) {
                bridge.setPropertyString("secondary-sid", "no")
                // 不等 mpv 的属性回调（"no" 可能以 NONE 格式返回），先本地归零保持 UI 一致。
                _secondarySubId.value = 0
            }
            EngineLog.i(TAG, "Refreshed tracks: count=$count, tracks=$trackList")
        } catch (t: Throwable) {
            EngineLog.w(TAG, "Failed to refresh tracks: ${t.message}")
        }
    }

    private fun readTrackInfo(
        index: Long,
        activeSid: Int?,
        secondary: Int,
    ): TrackInfo {
        val id = bridge.getLong("track-list/$index/id")?.toInt() ?: (index.toInt() + 1)
        val rawType = bridge.getPropertyString("track-list/$index/type").orEmpty()
        val type = when (rawType.trim().lowercase()) {
            "video" -> TrackType.VIDEO
            "audio" -> TrackType.AUDIO
            "sub" -> TrackType.SUBTITLE
            else -> TrackType.UNKNOWN
        }
        val selected = bridge.getBoolean("track-list/$index/selected") ?: false
        val isPrimarySelected = if (type == TrackType.SUBTITLE) {
            when {
                activeSid != null -> id == activeSid
                secondary > 0 && id == secondary -> false
                else -> selected
            }
        } else {
            selected
        }
        return TrackInfo(
            id = id,
            type = type,
            title = bridge.getPropertyString("track-list/$index/title"),
            lang = bridge.getPropertyString("track-list/$index/lang"),
            isSelected = isPrimarySelected,
            codec = bridge.getPropertyString("track-list/$index/codec").orEmpty(),
            demuxDurationSec = bridge.getDouble("track-list/$index/demux-duration")
                ?.takeIf { it.isFinite() && it > 0.0 },
            demuxFps = bridge.getDouble("track-list/$index/demux-fps")
                ?.takeIf { it.isFinite() && it > 0.0 },
            demuxBitrate = bridge.getLong("track-list/$index/demux-bitrate")
                ?.takeIf { it > 0L },
            isExternal = bridge.getBoolean("track-list/$index/external") ?: false,
            externalFilename = bridge.getPropertyString("track-list/$index/external-filename")
                ?.trim()
                ?.takeIf { it.isNotEmpty() },
        )
    }

    override fun selectTrack(type: TrackType, id: Int) {
        when (type) {
            TrackType.VIDEO -> bridge.setPropertyString("vid", if (id <= 0) "no" else "$id")
            TrackType.AUDIO -> bridge.setPropertyString("aid", if (id <= 0) "no" else "$id")
            TrackType.SUBTITLE -> selectPrimarySubtitleTrack(id)
            TrackType.SECONDARY_SUBTITLE -> {
                selectSecondarySubtitleTrack(id)
                return
            }
            TrackType.UNKNOWN -> return
        }
        // 乐观同步内存中的选中状态，消除在 UI 主线程阻塞发起数十次同步 JNI 往返；
        // 底层 mpv 生效后会触发 TRACKS_CHANGED 事件在后台协程自动权威核实刷新。
        _tracks.value = _tracks.value.map { track ->
            if (track.type == type) track.copy(isSelected = id > 0 && track.id == id) else track
        }
    }

    private fun selectPrimarySubtitleTrack(id: Int) {
        val primaryOff = id <= 0
        bridge.setPropertyString("sid", if (primaryOff) "no" else "$id")
        clearMissingSubtitleFonts()
        // 主字幕关闭，或主字幕切到当前次字幕轨时，清掉次字幕：
        // 前者避免留下一个 UI 里已无法管理的次字幕，后者避免同一条字幕被渲染两次。
        if (_secondarySubId.value > 0 && (primaryOff || id == _secondarySubId.value)) {
            bridge.setPropertyString("secondary-sid", "no")
            _secondarySubId.value = 0
        }
    }

    private fun selectSecondarySubtitleTrack(id: Int) {
        // 次字幕（双语同屏）：必须有主字幕且不能与主字幕同轨，否则一律按关闭处理。
        val primaryId = bridge.getLong("sid")?.toInt()?.takeIf { it > 0 }
            ?: _tracks.value.firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }?.id
            ?: 0
        val effectiveId = if (id > 0 && primaryId > 0 && id != primaryId) id else 0
        bridge.setPropertyString("secondary-sid", if (effectiveId <= 0) "no" else "$effectiveId")
        _secondarySubId.value = effectiveId
    }

    override fun addSubtitle(path: String, select: Boolean, title: String?) {
        val flag = if (select) "select" else "auto"
        val args = if (!title.isNullOrBlank()) {
            arrayOf("sub-add", path, flag, title)
        } else {
            arrayOf("sub-add", path, flag)
        }
        bridge.command(args)
        // sub-add 命令由 mpv 执行后会发布 TRACKS_CHANGED 事件，自动触发后台权威刷新
    }

    override fun reloadSubtitle(id: Int?) {
        val args = if (id != null && id > 0) {
            arrayOf("sub-reload", id.toString())
        } else {
            arrayOf("sub-reload")
        }
        bridge.command(args)
    }

    override fun removeSubtitle(id: Int?) {
        val args = if (id != null && id > 0) {
            arrayOf("sub-remove", id.toString())
        } else {
            arrayOf("sub-remove")
        }
        bridge.command(args)
    }

    override fun addAudioTrack(path: String) {
        bridge.command(arrayOf("audio-add", path, "select"))
        // audio-add 命令由 mpv 执行后会发布 TRACKS_CHANGED 事件，自动触发后台权威刷新
    }

    fun refreshChapters() {
        refreshChaptersInternal(expectedEpoch = null, expectedGeneration = null)
    }

    @Synchronized
    private fun refreshChaptersInternal(expectedEpoch: Long?, expectedGeneration: Long?) {
        try {
            val count = bridge.getLong("chapter-list/count") ?: 0L
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            if (count <= 0L) {
                _chapters.value = emptyList()
                _currentChapter.value = -1
                return
            }

            val chapterList = ArrayList<ChapterInfo>(count.toInt())
            for (i in 0 until count) {
                val rawTitle = bridge.getPropertyString("chapter-list/$i/title")?.trim()
                val timeSec = bridge.getDouble("chapter-list/$i/time") ?: 0.0
                val timeMs = (timeSec * 1000.0).toLong().coerceAtLeast(0L)
                val title = if (!rawTitle.isNullOrBlank()) rawTitle else "Chapter ${i + 1}"
                chapterList.add(ChapterInfo(index = i.toInt(), title = title, timeMs = timeMs))
            }
            val activeChapter = bridge.getLong("chapter")?.toInt() ?: -1
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            _chapters.value = chapterList
            _currentChapter.value = activeChapter
            EngineLog.i(TAG, "Refreshed chapters: count=$count, activeChapter=$activeChapter")
        } catch (t: Throwable) {
            EngineLog.w(TAG, "Failed to refresh chapters: ${t.message}")
        }
    }

    fun onChapterPropertyChanged(index: Int) {
        _currentChapter.value = index
    }

    fun refreshEditions() {
        refreshEditionsInternal(expectedEpoch = null, expectedGeneration = null)
    }

    @Synchronized
    private fun refreshEditionsInternal(expectedEpoch: Long?, expectedGeneration: Long?) {
        try {
            val count = bridge.getLong("edition-list/count") ?: 0L
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            if (count <= 0L) {
                _editions.value = emptyList()
                return
            }
            val currentId = (bridge.getLong("current-edition") ?: bridge.getLong("edition"))?.toInt()
            val editionList = ArrayList<EditionInfo>(count.toInt())
            for (i in 0 until count) {
                val id = bridge.getLong("edition-list/$i/id")?.toInt() ?: i.toInt()
                val rawTitle = bridge.getPropertyString("edition-list/$i/title")?.trim()
                val isDefault = bridge.getBoolean("edition-list/$i/default") ?: false
                val title = if (!rawTitle.isNullOrBlank()) rawTitle else "Edition ${id + 1}"
                val isSelected = if (currentId != null && currentId >= 0) {
                    id == currentId
                } else {
                    isDefault
                }
                editionList.add(
                    EditionInfo(
                        id = id,
                        title = title,
                        isDefault = isDefault,
                        isSelected = isSelected,
                    )
                )
            }
            if (isStaleRefresh(expectedEpoch, expectedGeneration)) return
            _editions.value = editionList
            EngineLog.i(
                TAG,
                "Refreshed editions: count=$count, currentId=$currentId, " +
                    "editions=${editionList.map { "${it.id}:${it.title}" }}",
            )
        } catch (t: Throwable) {
            EngineLog.w(TAG, "Failed to refresh editions: ${t.message}")
        }
    }

    override fun selectEdition(id: Int) {
        if (id < 0) return
        bridge.setPropertyLong("edition", id.toLong())
        _editions.value = _editions.value.map { it.copy(isSelected = it.id == id) }
    }

    fun onEditionPropertyChanged(editionId: Int) {
        if (_editions.value.isEmpty()) {
            refreshEditions()
            return
        }
        _editions.value = _editions.value.map { it.copy(isSelected = it.id == editionId) }
    }

    fun clearEditions() {
        _editions.value = emptyList()
    }

    fun clearChapters() {
        _chapters.value = emptyList()
        _currentChapter.value = -1
    }

    fun clearTracks() {
        _tracks.value = emptyList()
    }

    override fun clearMissingSubtitleFonts() {
        _missingSubtitleFonts.value = emptyList()
    }

    private fun onMissingSubtitleFont(fontFamily: String) {
        val trimmed = fontFamily.trim()
        if (trimmed.isEmpty()) return
        val current = _missingSubtitleFonts.value
        if (current.size >= MAX_MISSING_FONTS || current.any { it.equals(trimmed, ignoreCase = true) }) {
            return
        }
        _missingSubtitleFonts.value = current + trimmed
        EngineLog.w(TAG, "libass missing subtitle font: $trimmed")
    }

    fun clearTracksAndChapters() {
        clearChapters()
        clearTracks()
        clearEditions()
        clearMissingSubtitleFonts()
        // 换片/销毁后旧的次字幕 id 不再有意义，避免把上一条视频的次字幕带到下一条的 UI 上。
        if (_secondarySubId.value > 0) {
            bridge.setPropertyString("secondary-sid", "no")
        }
        _secondarySubId.value = 0
    }
}
