package dev.gyro.core.domain.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import kotlin.math.abs

/**
 * 线程安全的 AI 字幕时间区间缓存：
 * 1. 记录已完成分析的 `[startMs, endMs]` 区间（含纯音乐/静音），Seek 回看时直接命中缓存、避免重复识别或扣费；
 * 2. 按时间有序保存 [LiveSubtitleCue]，供实时渲染查询当前字幕、提取翻译上下文滑窗及导出完整 SRT。
 */
class LiveSubtitleTimelineCache {

    private data class TimeInterval(val startMs: Long, val endMs: Long)

    private val lock = Any()
    private val covered = mutableListOf<TimeInterval>()
    private val cues = mutableListOf<LiveSubtitleCue>()

    fun markCovered(startMs: Long, endMs: Long) {
        if (endMs <= startMs) return
        val s = startMs.coerceAtLeast(0L)
        synchronized(lock) {
            covered.add(TimeInterval(s, endMs))
            covered.sortBy { it.startMs }
            val merged = mutableListOf<TimeInterval>()
            for (interval in covered) {
                val last = merged.lastOrNull()
                if (last != null && interval.startMs <= last.endMs) {
                    merged[merged.lastIndex] = last.copy(endMs = maxOf(last.endMs, interval.endMs))
                } else {
                    merged.add(interval)
                }
            }
            covered.clear()
            covered.addAll(merged)
        }
    }

    fun upsertCues(incoming: List<LiveSubtitleCue>) {
        if (incoming.isEmpty()) return
        synchronized(lock) {
            for (rawCue in incoming) {
                if (rawCue.endMs <= rawCue.startMs) continue
                val previousTranslation = cues.firstOrNull { existing ->
                    abs(existing.startMs - rawCue.startMs) <= SAME_CUE_START_TOLERANCE_MS &&
                        existing.originalText == rawCue.originalText && !existing.translatedText.isNullOrBlank()
                }?.translatedText
                var cue = if (rawCue.translatedText.isNullOrBlank() && previousTranslation != null) {
                    rawCue.copy(translatedText = previousTranslation)
                } else rawCue
                cues.removeAll { existing ->
                    abs(existing.startMs - cue.startMs) <= SAME_CUE_START_TOLERANCE_MS ||
                        (existing.startMs >= cue.startMs && existing.endMs <= cue.endMs)
                }
                for (i in cues.indices) {
                    val existing = cues[i]
                    if (existing.startMs < cue.startMs && existing.endMs > cue.startMs) {
                        val trimmedEnd = (cue.startMs - OVERLAP_GAP_MS).coerceAtLeast(existing.startMs + 1L)
                        cues[i] = existing.copy(endMs = trimmedEnd)
                    } else if (existing.startMs > cue.startMs && existing.startMs < cue.endMs) {
                        val trimmedEnd = (existing.startMs - OVERLAP_GAP_MS).coerceAtLeast(cue.startMs + 1L)
                        cue = cue.copy(endMs = minOf(cue.endMs, trimmedEnd))
                    }
                }
                if (cue.endMs > cue.startMs) {
                    cues.add(cue)
                }
            }
            cues.sortWith(compareBy<LiveSubtitleCue> { it.startMs }.thenBy { it.endMs })
        }
    }

    /** Apply late translations without changing cue timing or replacing newer source text. */
    fun applyTranslations(translated: List<LiveSubtitleCue>): Int = synchronized(lock) {
        val updates = translated.filter { !it.translatedText.isNullOrBlank() }
            .associateBy { it.startMs to it.originalText }
        var changed = 0
        for (i in cues.indices) {
            val cue = cues[i]
            val update = updates[cue.startMs to cue.originalText] ?: continue
            if (cue.translatedText.isNullOrBlank()) {
                cues[i] = cue.copy(translatedText = update.translatedText)
                changed++
            }
        }
        changed
    }

    private companion object {
        const val SAME_CUE_START_TOLERANCE_MS = 200L
        const val OVERLAP_GAP_MS = 50L
    }

    /**
     * 查找 `[fromMs, horizonMs)` 内首个尚未分析的时间起点；若该窗口已全覆盖则返回 null。
     */
    fun nextUncoveredPositionMs(fromMs: Long, horizonMs: Long): Long? {
        val start = fromMs.coerceAtLeast(0L)
        if (horizonMs <= start) return null
        synchronized(lock) {
            var cursor = start
            for (interval in covered) {
                if (interval.endMs <= cursor) continue
                if (interval.startMs > cursor) break
                cursor = interval.endMs
                if (cursor >= horizonMs) return null
            }
            return if (cursor < horizonMs) cursor else null
        }
    }

    /** 从 [fromMs] 起连续已覆盖到的最远时间点（用于 UI 显示缓冲超前水位）。 */
    fun bufferedUntil(fromMs: Long): Long {
        val start = fromMs.coerceAtLeast(0L)
        synchronized(lock) {
            var cursor = start
            for (interval in covered) {
                if (interval.endMs <= cursor) continue
                if (interval.startMs > cursor) break
                cursor = interval.endMs
            }
            return cursor
        }
    }

    fun activeCueAt(positionMs: Long): LiveSubtitleCue? {
        synchronized(lock) {
            return cues.lastOrNull { positionMs in it.startMs until it.endMs }
        }
    }

    fun recentCommittedBefore(positionMs: Long, limit: Int): List<LiveSubtitleCue> {
        if (limit <= 0) return emptyList()
        synchronized(lock) {
            return cues
                .asSequence()
                .filter { !it.isProvisional && it.endMs <= positionMs }
                .toList()
                .takeLast(limit)
        }
    }

    fun committedCount(): Int = synchronized(lock) {
        cues.count { !it.isProvisional }
    }

    fun snapshotCommittedCues(): List<LiveSubtitleCue> = synchronized(lock) {
        cues.filter { !it.isProvisional }
    }

    fun snapshotCoveredIntervals(): List<Pair<Long, Long>> = synchronized(lock) {
        covered.map { it.startMs to it.endMs }
    }

    fun hydrate(
        cues: List<LiveSubtitleCue>,
        coveredIntervals: List<Pair<Long, Long>>,
    ) {
        upsertCues(cues)
        for ((startMs, endMs) in coveredIntervals) {
            markCovered(startMs, endMs)
        }
    }

    fun clear() {
        synchronized(lock) {
            covered.clear()
            cues.clear()
        }
    }
}
