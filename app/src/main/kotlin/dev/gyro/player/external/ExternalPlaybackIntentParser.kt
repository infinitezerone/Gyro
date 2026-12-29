package dev.gyro.player.external

import android.content.Intent
import android.net.Uri
import android.os.Parcelable
import androidx.core.content.IntentCompat
import dev.gyro.core.playback.model.ExternalSubtitle
import dev.gyro.core.model.MediaUrlTitleExtractor
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.isSupportedPlaylistFilename

data class ExternalPlaybackRequest(
    val primaryUri: Uri,
    val title: String? = null,
    val startPositionMs: Long? = null,
    val httpHeaders: Map<String, String> = emptyMap(),
    val subtitles: List<ExternalSubtitle> = emptyList(),
    val playlist: List<VideoMediaItem> = emptyList(),
    val targetItemIndex: Int = 0,
    val mimeType: String? = null,
)

object ExternalPlaybackIntentParser {

    const val EXTRA_TITLE = "title"
    const val EXTRA_POSITION = "position"
    const val EXTRA_HEADERS = "headers"
    const val EXTRA_SUBS = "subs"
    const val EXTRA_SUBS_NAME = "subs.name"
    const val EXTRA_SUBS_ENABLE = "subs.enable"
    const val EXTRA_VIDEO_LIST = "video_list"
    const val EXTRA_VIDEO_LIST_NAME = "video_list.name"

    fun parse(intent: Intent?): ExternalPlaybackRequest? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null

        val clipUris = buildList {
            val clipData = intent.clipData ?: return@buildList
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let(::add)
            }
        }

        val streamUris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: emptyList()
            }
            else -> emptyList()
        }

        @Suppress("DEPRECATION")
        val rawPosition = (intent.extras?.get(EXTRA_POSITION) as? Number)?.toLong()

        val headersArray = intent.getStringArrayExtra(EXTRA_HEADERS)
            ?: intent.getStringArrayListExtra(EXTRA_HEADERS)?.toTypedArray()

        val subUris = readUriListExtra(intent, EXTRA_SUBS)
        val subNames = intent.getStringArrayExtra(EXTRA_SUBS_NAME)?.toList()
            ?: intent.getStringArrayListExtra(EXTRA_SUBS_NAME)
            ?: emptyList()
        val enabledSubUris = readUriListExtra(intent, EXTRA_SUBS_ENABLE)

        val videoListUris = readUriListExtra(intent, EXTRA_VIDEO_LIST)
        val videoListNames = intent.getStringArrayExtra(EXTRA_VIDEO_LIST_NAME)?.toList()
            ?: intent.getStringArrayListExtra(EXTRA_VIDEO_LIST_NAME)
            ?: emptyList()

        val resolvedTitle = listOf(
            intent.getStringExtra(EXTRA_TITLE),
            intent.getStringExtra(Intent.EXTRA_TITLE),
            intent.getStringExtra("filename"),
            intent.getStringExtra("name"),
        ).firstOrNull { !it.isNullOrBlank() }

        return parseRaw(
            action = intent.action,
            dataUri = intent.data,
            flags = intent.flags,
            mimeType = intent.type,
            streamUris = streamUris,
            clipUris = clipUris,
            title = resolvedTitle,
            positionMs = rawPosition,
            headersArray = headersArray,
            subUris = subUris,
            subNames = subNames,
            enabledSubUris = enabledSubUris,
            videoListUris = videoListUris,
            videoListNames = videoListNames,
        )
    }

    internal fun parseRaw(
        action: String?,
        dataUri: Uri?,
        flags: Int = 0,
        mimeType: String? = null,
        streamUris: List<Uri> = emptyList(),
        clipUris: List<Uri> = emptyList(),
        title: String? = null,
        positionMs: Long? = null,
        headersArray: Array<String>? = null,
        subUris: List<Uri> = emptyList(),
        subNames: List<String> = emptyList(),
        enabledSubUris: List<Uri> = emptyList(),
        videoListUris: List<Uri> = emptyList(),
        videoListNames: List<String> = emptyList(),
    ): ExternalPlaybackRequest? {
        if ((flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null
        val candidateStreams = when (action) {
            Intent.ACTION_SEND -> streamUris.ifEmpty { clipUris.take(1) }
            Intent.ACTION_SEND_MULTIPLE -> streamUris.ifEmpty { clipUris }
            else -> listOfNotNull(dataUri ?: clipUris.firstOrNull())
        }

        val primaryUri = candidateStreams.firstOrNull()
            ?: videoListUris.firstOrNull()
            ?: return null

        val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: MediaUrlTitleExtractor.extractFromUrl(primaryUri.toString())
        val startPositionMs = positionMs?.takeIf { it >= 0L }
        val httpHeaders = parseHeaders(headersArray)
        val subtitles = parseSubtitles(subUris, subNames, enabledSubUris)

        val (playlist, targetIndex) = buildPlaylist(
            action = action,
            primaryUri = primaryUri,
            primaryTitle = cleanTitle,
            sendMultipleUris = if (action == Intent.ACTION_SEND_MULTIPLE) candidateStreams else emptyList(),
            videoListUris = videoListUris,
            videoListNames = videoListNames,
        )

        return ExternalPlaybackRequest(
            primaryUri = primaryUri,
            title = cleanTitle,
            startPositionMs = startPositionMs,
            httpHeaders = httpHeaders,
            subtitles = subtitles,
            playlist = playlist,
            targetItemIndex = targetIndex,
            mimeType = mimeType?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private val m3uMimeTypes = setOf(
        "audio/x-mpegurl",
        "audio/mpegurl",
        "application/mpegurl",
        "application/x-mpegurl",
        "application/vnd.apple.mpegurl",
        "audio/x-scpls",
        "application/pls+xml",
    )

    fun isExternalM3uRequest(request: ExternalPlaybackRequest): Boolean {
        if (request.playlist.size > 1) return false
        val mime = request.mimeType?.substringBefore(';')?.trim()?.lowercase()
        if (mime != null && mime in m3uMimeTypes) return true
        val candidates = listOfNotNull(
            request.title,
            request.primaryUri.lastPathSegment,
            request.primaryUri.toString().substringBefore('?').substringBefore('#'),
        )
        return candidates.any { raw ->
            isSupportedPlaylistFilename(raw)
        }
    }


    private fun parseHeaders(headersArray: Array<String>?): Map<String, String> {
        if (headersArray == null || headersArray.size < 2) return emptyMap()
        val result = linkedMapOf<String, String>()
        var i = 0
        while (i + 1 < headersArray.size) {
            val key = headersArray[i].replace("\r", "").replace("\n", "").trim()
            val value = headersArray[i + 1].replace("\r", "").replace("\n", "").trim()
            if (key.isNotEmpty()) {
                result[key] = value
            }
            i += 2
        }
        return result
    }

    private fun parseSubtitles(
        subUris: List<Uri>,
        subNames: List<String>,
        enabledSubUris: List<Uri>,
    ): List<ExternalSubtitle> {
        val enabledKeys = enabledSubUris.mapTo(HashSet()) { it.toString() }
        val seenKeys = HashSet<String>()
        val result = mutableListOf<ExternalSubtitle>()

        subUris.forEachIndexed { index, uri ->
            val key = uri.toString()
            if (!seenKeys.add(key)) return@forEachIndexed
            val title = subNames.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
            result += ExternalSubtitle(
                uri = uri,
                title = title,
                select = key in enabledKeys,
            )
        }

        for (enabledUri in enabledSubUris) {
            val key = enabledUri.toString()
            if (seenKeys.add(key)) {
                result += ExternalSubtitle(
                    uri = enabledUri,
                    title = null,
                    select = true,
                )
            }
        }
        return result
    }

    private fun buildPlaylist(
        action: String?,
        primaryUri: Uri,
        primaryTitle: String?,
        sendMultipleUris: List<Uri>,
        videoListUris: List<Uri>,
        videoListNames: List<String>,
    ): Pair<List<VideoMediaItem>, Int> {
        val primaryKey = primaryUri.toString()
        val entries: List<Pair<Uri, String?>> = when {
            videoListUris.isNotEmpty() -> {
                val base = videoListUris.mapIndexed { index, uri ->
                    uri to videoListNames.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (base.any { it.first.toString() == primaryKey }) {
                    base
                } else {
                    listOf(primaryUri to primaryTitle) + base
                }
            }
            action == Intent.ACTION_SEND_MULTIPLE && sendMultipleUris.size > 1 -> {
                sendMultipleUris.mapIndexed { index, uri ->
                    uri to if (index == 0) primaryTitle else null
                }
            }
            else -> return emptyList<VideoMediaItem>() to 0
        }

        val items = entries.mapIndexed { index, (uri, explicitName) ->
            val fallbackName = explicitName
                ?: uri.lastPathSegment?.takeIf { it.isNotBlank() }
                ?: "Video ${index + 1}"
            VideoMediaItem(
                id = -(index + 1L),
                uriString = uri.toString(),
                displayName = fallbackName,
                durationMs = 0L,
                sizeBytes = 0L,
                width = 0,
                height = 0,
                dateModified = 0L,
                folderName = "",
            )
        }
        val targetIndex = items.indexOfFirst { it.uriString == primaryKey }.coerceAtLeast(0)
        return items to targetIndex
    }

    private fun readUriListExtra(intent: Intent, name: String): List<Uri> {
        IntentCompat.getParcelableArrayExtra(intent, name, Uri::class.java)
            ?.filterIsInstance<Uri>()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        IntentCompat.getParcelableArrayListExtra(intent, name, Uri::class.java)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        val single: Parcelable? = IntentCompat.getParcelableExtra(intent, name, Uri::class.java)
        return (single as? Uri)?.let(::listOf) ?: emptyList()
    }
}
