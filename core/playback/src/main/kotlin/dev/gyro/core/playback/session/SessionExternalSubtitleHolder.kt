package dev.gyro.core.playback.session

import android.net.Uri
import dev.gyro.core.model.PersistedExternalSubtitle
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks manually loaded external subtitles for the active media item in memory so
 * [dev.gyro.core.playback.usecase.SavePlaybackProgressUseCase] can persist them alongside the
 * playback checkpoint and [MediaLoadOrchestrator] can re-seed them on reopen.
 */
@Singleton
class SessionExternalSubtitleHolder @Inject constructor() {

    private val lock = Any()
    private var activeUriKey: String? = null
    private val subtitles = mutableListOf<PersistedExternalSubtitle>()

    fun setForUri(uri: Uri, list: List<PersistedExternalSubtitle>) {
        val key = uri.toString()
        synchronized(lock) {
            activeUriKey = key
            subtitles.clear()
            val seen = HashSet<String>(list.size)
            for (item in list) {
                if (PersistedExternalSubtitle.isValidFileName(item.fileName) && seen.add(item.fileName)) {
                    subtitles.add(item)
                }
            }
        }
    }

    fun addForUri(uri: Uri, subtitle: PersistedExternalSubtitle) {
        if (!PersistedExternalSubtitle.isValidFileName(subtitle.fileName)) return
        val key = uri.toString()
        synchronized(lock) {
            if (activeUriKey != key) {
                activeUriKey = key
                subtitles.clear()
            }
            if (subtitles.none { it.fileName == subtitle.fileName }) {
                subtitles.add(subtitle)
            }
        }
    }

    fun getForUri(uri: Uri): List<PersistedExternalSubtitle> {
        val key = uri.toString()
        synchronized(lock) {
            return if (activeUriKey == key) subtitles.toList() else emptyList()
        }
    }

    fun clear() {
        synchronized(lock) {
            activeUriKey = null
            subtitles.clear()
        }
    }
}
