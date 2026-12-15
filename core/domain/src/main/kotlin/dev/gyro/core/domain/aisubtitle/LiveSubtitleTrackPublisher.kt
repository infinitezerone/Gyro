package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SrtFormatter
import dev.gyro.engine.api.controller.TrackController
import dev.gyro.engine.model.TrackType
import java.io.File
import java.security.MessageDigest

/**
 * 将 AI 实时字幕增量持久化为确定性 `.srt` 缓存文件并挂载为 `libmpv` 原生字幕轨：
 * - 首次产出台词时通过 `sub-add` 挂载并选中；
 * - 后续增量更新按节流间隔原子写入 `.srt` 并触发 `sub-reload`，避免频繁磁盘 IO 与闪烁；
 * - 同片同音轨二刷时直接复用本地 `.srt` 与已覆盖区间，零重复识别。
 */
class LiveSubtitleTrackPublisher(
    private val cacheRootDir: File,
    private val trackController: TrackController,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    data class CachedSubtitleSnapshot(
        val cues: List<LiveSubtitleCue>,
        val coveredIntervals: List<Pair<Long, Long>>,
    )

    private val lock = Any()
    private val cacheDir: File = File(cacheRootDir, CACHE_SUBDIR)

    private var activeHash: String? = null
    private var activeSrtFile: File? = null
    private var activeCoveredFile: File? = null
    private var lastPublishedSrtText: String? = null

    @Volatile
    var isMounted: Boolean = false
        private set

    fun prepareSession(
        sessionKey: String,
        bilingual: Boolean,
    ): CachedSubtitleSnapshot? {
        val hash = sha256Hex(sessionKey)
        synchronized(lock) {
            if (activeHash != null && activeHash != hash) {
                detachLocked()
            }
            cacheDir.mkdirs()
            val srtFile = File(cacheDir, "$hash.srt")
            val coveredFile = File(cacheDir, "$hash.covered")
            activeHash = hash
            activeSrtFile = srtFile
            activeCoveredFile = coveredFile
            lastPublishedSrtText = null

            if (!srtFile.isFile || srtFile.length() <= 0L) {
                isMounted = false
                return null
            }

            val parsedCues = runCatching {
                SrtFormatter.parse(srtFile.readText(Charsets.UTF_8), bilingual = bilingual)
            }.getOrDefault(emptyList())
            val coveredIntervals = readCoveredIntervals(coveredFile)
            if (parsedCues.isEmpty() && coveredIntervals.isEmpty()) {
                isMounted = false
                return null
            }

            if (parsedCues.isNotEmpty()) {
                mountTrackLocked(srtFile)
            }
            return CachedSubtitleSnapshot(
                cues = parsedCues,
                coveredIntervals = coveredIntervals,
            )
        }
    }

    fun publish(
        cues: List<LiveSubtitleCue>,
        coveredIntervals: List<Pair<Long, Long>>,
        bilingual: Boolean,
        forceReload: Boolean = false,
    ) {
        synchronized(lock) {
            val srtFile = activeSrtFile ?: return
            val coveredFile = activeCoveredFile ?: return
            cacheDir.mkdirs()

            writeCoveredIntervals(coveredFile, coveredIntervals)
            val srtText = SrtFormatter.format(cues, bilingual = bilingual)
            if (srtText.isBlank()) return
            if (isMounted && !forceReload && srtText == lastPublishedSrtText) return

            writeAtomically(srtFile, srtText)
            lastPublishedSrtText = srtText
            if (!isMounted) {
                mountTrackLocked(srtFile)
            } else {
                val trackId = findMountedTrackId()
                trackController.reloadSubtitle(trackId)
            }
        }
    }

    fun detach() {
        synchronized(lock) {
            detachLocked()
        }
    }

    private fun mountTrackLocked(srtFile: File) {
        trackController.addSubtitle(
            path = srtFile.absolutePath,
            select = true,
            title = AI_TRACK_TITLE,
        )
        isMounted = true
    }

    private fun detachLocked() {
        if (isMounted) {
            val trackId = findMountedTrackId()
            if (trackId != null) {
                trackController.removeSubtitle(trackId)
            }
        }
        isMounted = false
        activeHash = null
        activeSrtFile = null
        activeCoveredFile = null
        lastPublishedSrtText = null
    }

    private fun findMountedTrackId(): Int? {
        val fileName = activeSrtFile?.name
        return trackController.tracks.value.firstOrNull { track ->
            track.type == TrackType.SUBTITLE && (
                track.title == AI_TRACK_TITLE ||
                    (fileName != null && track.title?.contains(fileName) == true)
                )
        }?.id
    }

    private fun writeAtomically(target: File, content: String) {
        val tempFile = File(target.parentFile, "${target.name}.tmp")
        tempFile.writeText(content, Charsets.UTF_8)
        if (!tempFile.renameTo(target)) {
            tempFile.copyTo(target, overwrite = true)
            tempFile.delete()
        }
    }

    private fun writeCoveredIntervals(file: File, intervals: List<Pair<Long, Long>>) {
        if (intervals.isEmpty()) return
        val content = intervals.joinToString("\n") { (s, e) -> "$s,$e" }
        writeAtomically(file, content)
    }

    private fun readCoveredIntervals(file: File): List<Pair<Long, Long>> {
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                val parts = line.trim().split(',')
                if (parts.size != 2) return@mapNotNull null
                val start = parts[0].toLongOrNull() ?: return@mapNotNull null
                val end = parts[1].toLongOrNull() ?: return@mapNotNull null
                if (end > start) start to end else null
            }
        }.getOrDefault(emptyList())
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        const val AI_TRACK_TITLE = "Gyro AI"
        private const val CACHE_SUBDIR = "ai_live_subtitles"
    }
}
