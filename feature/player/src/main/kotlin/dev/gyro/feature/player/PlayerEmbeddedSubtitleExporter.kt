package dev.gyro.feature.player

import android.content.Context
import android.net.Uri
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.playback.session.PlaybackSession
import dev.gyro.engine.model.SubtitleTrackKind
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File

sealed interface EmbeddedSubtitleExportResult {
    data class Success(val cueCount: Int) : EmbeddedSubtitleExportResult
    data object Failed : EmbeddedSubtitleExportResult
}

internal fun findEmbeddedTextSubtitleOrdinal(
    tracks: List<TrackInfo>,
    trackId: Int,
): Int = tracks.filter {
    it.type == TrackType.SUBTITLE && !it.isExternal && it.subtitleKind != SubtitleTrackKind.BITMAP
}.indexOfFirst { it.id == trackId }

internal fun resolveReadableExternalSubtitleFile(track: TrackInfo): File? =
    track.externalFilename
        ?.takeIf { track.isExternal && it.isNotBlank() }
        ?.let(::File)
        ?.takeIf { it.isFile && it.canRead() }

internal fun buildEmbeddedSubtitleExportFilename(
    mediaTitle: String,
    trackLang: String?,
    trackTitle: String?,
    extension: String,
): String {
    val sanitizedBase = SubtitleQueryParser.stripVideoExtension(mediaTitle)
        .replace(Regex("""[\\/:*?"<>|]+"""), "_")
        .trim()
        .ifBlank { "subtitle" }
        .take(64)
    val rawSuffix = trackLang?.trim()?.takeIf { it.isNotBlank() }?.lowercase()
        ?: trackTitle?.trim()?.takeIf { it.isNotBlank() }?.take(24)
    val sanitizedSuffix = rawSuffix
        ?.replace(Regex("""[\\/:*?"<>|]+"""), "_")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    val cleanExt = extension.trimStart('.').ifBlank { "srt" }
    return if (sanitizedSuffix != null) {
        "$sanitizedBase.$sanitizedSuffix.$cleanExt"
    } else {
        "$sanitizedBase.$cleanExt"
    }
}

/**
 * Stateless helper for naming and extracting embedded text subtitle tracks to user-selected URIs.
 */
internal class PlayerEmbeddedSubtitleExporter(
    private val session: PlaybackSession,
    private val mediaTitleProvider: () -> String,
    private val ioDispatcher: CoroutineDispatcher? = null,
) {
    fun suggestFilename(preferAss: Boolean): String {
        val snapshot = session.state.value
        val primaryTrack = snapshot.tracks.firstOrNull {
            it.type == TrackType.SUBTITLE &&
                it.isSelected &&
                !it.isExternal &&
                it.subtitleKind != SubtitleTrackKind.BITMAP
        }
        val mediaTitle = mediaTitleProvider().ifBlank { snapshot.mediaTitle }
        val ext = if (preferAss && primaryTrack?.subtitleKind == SubtitleTrackKind.TEXT_STYLED) {
            "ass"
        } else {
            "srt"
        }
        return buildEmbeddedSubtitleExportFilename(
            mediaTitle = mediaTitle,
            trackLang = primaryTrack?.lang,
            trackTitle = primaryTrack?.title,
            extension = ext,
        )
    }

    suspend fun exportToUri(
        context: Context,
        targetUri: Uri,
        preferAss: Boolean,
    ): EmbeddedSubtitleExportResult {
        val startUri = session.currentUri.value ?: return EmbeddedSubtitleExportResult.Failed
        if (startUri.scheme?.lowercase() !in setOf(null, "file", "content")) {
            return EmbeddedSubtitleExportResult.Failed
        }
        val tracks = session.state.value.tracks
        val primaryTrack = tracks.firstOrNull {
            it.type == TrackType.SUBTITLE &&
                it.isSelected &&
                !it.isExternal &&
                it.subtitleKind != SubtitleTrackKind.BITMAP
        } ?: return EmbeddedSubtitleExportResult.Failed

        val embeddedOrdinal = findEmbeddedTextSubtitleOrdinal(tracks, primaryTrack.id)
        if (embeddedOrdinal < 0) return EmbeddedSubtitleExportResult.Failed

        val ext = if (preferAss && primaryTrack.subtitleKind == SubtitleTrackKind.TEXT_STYLED) "ass" else "srt"
        val block: suspend () -> EmbeddedSubtitleExportResult = {
            writeExtractedSubtitleToUri(context, startUri, embeddedOrdinal, ext, targetUri)
        }
        return if (ioDispatcher != null) {
            withContext(ioDispatcher) { block() }
        } else {
            block()
        }
    }

    private suspend fun writeExtractedSubtitleToUri(
        context: Context,
        startUri: Uri,
        embeddedOrdinal: Int,
        ext: String,
        targetUri: Uri,
    ): EmbeddedSubtitleExportResult {
        val exportDir = File(context.cacheDir, "sub_export").apply { mkdirs() }
        val tempFile = File(exportDir, "export_${System.currentTimeMillis()}.$ext")
        return try {
            val cueCount = session.extractSubtitleTrackToSrt(startUri, embeddedOrdinal, tempFile.absolutePath)
            if (cueCount <= 0 || !tempFile.isFile || tempFile.length() == 0L) {
                EmbeddedSubtitleExportResult.Failed
            } else {
                val copied = context.contentResolver.openOutputStream(targetUri, "wt")?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                    true
                } ?: false
                if (copied) EmbeddedSubtitleExportResult.Success(cueCount) else EmbeddedSubtitleExportResult.Failed
            }
        } catch (_: Throwable) {
            EmbeddedSubtitleExportResult.Failed
        } finally {
            runCatching { tempFile.delete() }
        }
    }
}
