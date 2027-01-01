package dev.gyro.core.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import kotlin.math.abs

/**
 * Thread-safe AI subtitle time-range cache:
 * 1. Records analyzed `[startMs, endMs]` ranges (including pure music/silence) so seeking back hits the cache directly, avoiding duplicate recognition or billing;
 * 2. Stores [LiveSubtitleCue] ordered by time for live rendering lookups, translation context windows and full SRT export.
 */
class LiveSubtitleTimelineCache {

    private data class TimeInterval(val startMs: Long, val endMs: Long)

    private val lock = Any()
    private val covered = mutableListOf<TimeInterval>()
    private val cues = mutableListOf<LiveSubtitleCue>()
    private val pendingTranslationIndices = mutableMapOf<Pair<Long, String>, Int>()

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
                upsertCueLocked(rawCue)
            }
            cues.sortWith(compareBy<LiveSubtitleCue> { it.startMs }.thenBy { it.endMs })
            rebuildPendingTranslationsLocked()
        }
    }

    private fun rebuildPendingTranslationsLocked() {
        pendingTranslationIndices.clear()
        cues.forEachIndexed { index, cue ->
            if (!cue.isProvisional && cue.translatedText.isNullOrBlank() &&
                SubtitleTextPreprocessor.isTranslatable(cue.originalText)
            ) {
                pendingTranslationIndices[cue.startMs to cue.originalText] = index
            }
        }
    }

    fun pendingTranslations(): List<LiveSubtitleCue> = synchronized(lock) {
        pendingTranslationIndices.values.map { cues[it] }
    }

    private fun upsertCueLocked(rawCue: LiveSubtitleCue) {
        if (rawCue.endMs <= rawCue.startMs) return
        val previousTranslation = cues.firstOrNull { existing ->
            sameSourceCue(existing, rawCue) && !existing.translatedText.isNullOrBlank()
        }?.translatedText
        val previousCue = cues.firstOrNull { sameSourceCue(it, rawCue) }
        val alignedCue = if (previousCue != null &&
            previousCue.startMs - rawCue.startMs > SAME_CUE_START_TOLERANCE_MS &&
            previousCue.startMs < rawCue.endMs
        ) {
            rawCue.copy(startMs = previousCue.startMs)
        } else rawCue
        var cue = if (alignedCue.translatedText.isNullOrBlank() && previousTranslation != null) {
            alignedCue.copy(translatedText = previousTranslation)
        } else alignedCue
        cues.removeAll { existing ->
            val replacesDraft = existing.isProvisional && !cue.isProvisional &&
                existing.startMs < cue.endMs && cue.startMs < existing.endMs
            sameSourceCue(existing, cue) || replacesDraft
        }
        for (i in cues.indices) {
            val existing = cues[i]
            if (existing.startMs == cue.startMs && existing.endMs > cue.startMs) {
                // Distinct finalized lines can share a timestamp. Give each a visible
                // interval instead of discarding one based on its start time.
                val overlapEnd = minOf(existing.endMs, cue.endMs)
                val split = cue.startMs + ((overlapEnd - cue.startMs) / 2).coerceAtLeast(1L)
                cues[i] = existing.copy(endMs = split)
                cue = cue.copy(startMs = split, endMs = maxOf(cue.endMs, split + 1L))
            } else if (existing.startMs < cue.startMs && existing.endMs > cue.startMs) {
                val gap = minOf(OVERLAP_GAP_MS, (cue.startMs - existing.startMs) / 2)
                val trimmedEnd = (cue.startMs - gap).coerceAtLeast(existing.startMs + 1L)
                cues[i] = existing.copy(endMs = trimmedEnd)
            } else if (existing.startMs > cue.startMs && existing.startMs < cue.endMs) {
                val gap = minOf(OVERLAP_GAP_MS, (existing.startMs - cue.startMs) / 2)
                val trimmedEnd = (existing.startMs - gap).coerceAtLeast(cue.startMs + 1L)
                cue = cue.copy(endMs = minOf(cue.endMs, trimmedEnd))
            }
        }
        if (cue.endMs > cue.startMs) {
            cues.add(cue)
        }
    }

    /** Apply late translations without changing cue timing or replacing newer source text. */
    fun applyTranslations(translated: List<LiveSubtitleCue>): Int = synchronized(lock) {
        val updates = translated.filter { !it.translatedText.isNullOrBlank() }
            .associateBy { it.startMs to it.originalText }
        var changed = 0
        for ((key, update) in updates) {
            val i = pendingTranslationIndices[key] ?: continue
            val cue = cues[i]
            if (cue.translatedText.isNullOrBlank()) {
                cues[i] = cue.copy(translatedText = update.translatedText)
                pendingTranslationIndices.remove(key)
                changed++
            }
        }
        changed
    }

    private companion object {
        const val SAME_CUE_START_TOLERANCE_MS = 200L
        const val OVERLAP_GAP_MS = 50L
        const val DEFAULT_LINGER_MS = 1_800L

        fun sameSourceCue(first: LiveSubtitleCue, second: LiveSubtitleCue): Boolean =
            first.originalText == second.originalText &&
                (abs(first.startMs - second.startMs) <= SAME_CUE_START_TOLERANCE_MS ||
                    (first.startMs < second.endMs && second.startMs < first.endMs))
    }

    /** Finds the first unanalyzed timestamp in `[fromMs, horizonMs)`; returns null when the window is fully covered. */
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

    /** Farthest continuously covered timestamp from [fromMs] (drives the lookahead buffer watermark in the UI). */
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
            var low = 0
            var high = cues.lastIndex
            var candidate = -1
            while (low <= high) {
                val mid = low + (high - low) / 2
                if (cues[mid].startMs <= positionMs) {
                    candidate = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            return cues.getOrNull(candidate)?.takeIf { positionMs < it.endMs }
        }
    }

        /**
     * When nothing is active at [positionMs], returns the most recent non-empty cue that just ended and is still within the [lingerMs] window.
     * Prevents subtitles from flashing away with zero lookahead or a late translation.
     */
    fun recentCueWithin(positionMs: Long, lingerMs: Long = DEFAULT_LINGER_MS): LiveSubtitleCue? {
        if (lingerMs <= 0L) return null
        synchronized(lock) {
            if (activeCueAt(positionMs) != null) return null
            var candidate = -1
            for (i in cues.indices) {
                val cue = cues[i]
                if (cue.startMs > positionMs) break
                val hasText = cue.originalText.isNotBlank() || !cue.translatedText.isNullOrBlank()
                if (!hasText) continue
                val ageMs = positionMs - cue.endMs
                if (ageMs in 0L..lingerMs) {
                    candidate = i
                }
            }
            return cues.getOrNull(candidate)
        }
    }

    fun recentCommittedBefore(positionMs: Long, limit: Int): List<LiveSubtitleCue> {
        if (limit <= 0) return emptyList()
        synchronized(lock) {
            val index = cues.binarySearch { it.startMs.compareTo(positionMs) }
            var cursor = if (index >= 0) index else -index - 2
            val result = mutableListOf<LiveSubtitleCue>()
            while (cursor >= 0 && result.size < limit) {
                val cue = cues[cursor--]
                if (!cue.isProvisional && cue.endMs <= positionMs) result += cue
            }
            return result.asReversed()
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

    fun clear() {
        synchronized(lock) {
            covered.clear()
            cues.clear()
            pendingTranslationIndices.clear()
        }
    }
}
