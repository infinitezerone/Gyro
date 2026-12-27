package dev.gyro.core.playback.session

import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType

/**
 * Remembers explicit audio/subtitle track choices within an active session so multi-episode
 * playback automatically carries over the user's preferred language/track instead of reverting to
 * container defaults on every episode transition.
 */
internal class SessionTrackPreferenceHolder {

    private sealed interface TrackPreference {
        data class Match(val lang: String?, val title: String?) : TrackPreference
        data object Disabled : TrackPreference
    }

    private val lock = Any()
    private var audioPref: TrackPreference? = null
    private var subtitlePref: TrackPreference? = null
    private var lastSourceUriKey: String? = null

    fun hasPreferences(): Boolean = synchronized(lock) {
        audioPref != null || subtitlePref != null
    }

    fun recordSelection(
        type: TrackType,
        id: Int,
        tracks: List<TrackInfo>,
        uriKey: String?,
    ) {
        if (type != TrackType.AUDIO && type != TrackType.SUBTITLE) return
        val pref: TrackPreference = if (id <= 0) {
            if (type == TrackType.SUBTITLE) TrackPreference.Disabled else return
        } else {
            val chosen = tracks.firstOrNull { it.type == type && it.id == id } ?: return
            val lang = chosen.lang?.trim()?.takeIf { it.isNotBlank() }
            val title = chosen.title?.trim()?.takeIf { it.isNotBlank() }
            if (lang == null && title == null) return
            TrackPreference.Match(lang = lang, title = title)
        }
        synchronized(lock) {
            lastSourceUriKey = uriKey
            if (type == TrackType.AUDIO) {
                audioPref = pref
            } else {
                subtitlePref = pref
            }
        }
    }

    fun resolveTrackId(
        type: TrackType,
        tracks: List<TrackInfo>,
        currentUriKey: String? = null,
    ): Int? {
        if (type != TrackType.AUDIO && type != TrackType.SUBTITLE) return null
        val pref = synchronized(lock) {
            if (currentUriKey != null && currentUriKey == lastSourceUriKey) return null
            if (type == TrackType.AUDIO) audioPref else subtitlePref
        } ?: return null

        val candidates = tracks.filter { it.type == type }
        return when (pref) {
            TrackPreference.Disabled -> {
                if (candidates.any { it.isSelected }) -1 else null
            }
            is TrackPreference.Match -> {
                val matched = findBestMatch(pref, candidates) ?: return null
                if (matched.isSelected) null else matched.id
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            audioPref = null
            subtitlePref = null
            lastSourceUriKey = null
        }
    }

    private fun findBestMatch(pref: TrackPreference.Match, candidates: List<TrackInfo>): TrackInfo? {
        val prefLang = pref.lang
        val prefTitle = pref.title
        if (prefLang != null && prefTitle != null) {
            candidates.firstOrNull {
                it.lang?.trim().equals(prefLang, ignoreCase = true) &&
                    it.title?.trim().equals(prefTitle, ignoreCase = true)
            }?.let { return it }
        }
        if (prefLang != null) {
            candidates.firstOrNull {
                it.lang?.trim().equals(prefLang, ignoreCase = true)
            }?.let { return it }
        }
        if (prefTitle != null) {
            candidates.firstOrNull {
                it.title?.trim().equals(prefTitle, ignoreCase = true)
            }?.let { return it }
        }
        return null
    }
}
