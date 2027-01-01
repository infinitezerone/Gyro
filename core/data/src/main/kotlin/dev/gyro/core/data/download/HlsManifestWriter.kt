package dev.gyro.core.data.download

import dev.gyro.core.model.HlsInitMap
import dev.gyro.core.model.HlsMediaTrack
import dev.gyro.core.model.HlsPlaylist
import dev.gyro.core.model.HlsSegment
import dev.gyro.core.model.HlsVariant
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

internal data class HlsRenditionPlan(
    val track: HlsMediaTrack,
    val playlist: HlsPlaylist.Media,
)

internal data class HlsDownloadPlan(
    val video: HlsPlaylist.Media,
    val variant: HlsVariant?,
    val audio: HlsRenditionPlan?,
    val subtitles: HlsRenditionPlan?,
) {
    val totalSegmentCount: Int
        get() = video.segments.size +
            (audio?.playlist?.segments?.size ?: 0) +
            (subtitles?.playlist?.segments?.size ?: 0)
}

internal object HlsManifestWriter {
    const val VARIANT_FILE_NAME = "variant.url"
    private const val VIDEO_MANIFEST_NAME = "video.m3u8"
    private const val AUDIO_MANIFEST_NAME = "audio.m3u8"
    private const val SUBS_MANIFEST_NAME = "subs.m3u8"
    private const val DEFAULT_TS_BASE_NAME = "video"
    private const val MERGE_BUFFER_BYTES = 128 * 1024
    private const val DEFAULT_LOCAL_BANDWIDTH = 1_000_000L

    val ALLOWED_SEGMENT_EXTENSIONS = setOf(
        "m4s", "mp4", "m4a", "m4v", "ts", "mts", "m2ts",
        "aac", "vtt", "webvtt", "srt", "ass", "ssa",
        "ac3", "eac3", "ec3",
    )
    val MEASURABLE_SEGMENT_EXTENSIONS = ALLOWED_SEGMENT_EXTENSIONS + "seg"

    suspend fun finalizeMergedTsOutput(
        taskDir: File,
        hlsDir: File,
        segments: List<HlsSegment>,
        displayName: String?,
    ): HlsDownloadOutcome {
        val fileName = resolveTsFileName(displayName)
        val partFile = File(taskDir, "$fileName.part")
        val finalFile = File(taskDir, fileName)
        val buffer = ByteArray(MERGE_BUFFER_BYTES)

        FileOutputStream(partFile).use { output ->
            for (index in segments.indices) {
                coroutineContext.ensureActive()
                val segFile = segmentFile(hlsDir, "v", index, segments[index])
                if (!segFile.isFile) {
                    throw IOException("Missing HLS segment file: ${segFile.name}")
                }
                segFile.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            output.fd.sync()
        }
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            throw IOException("Failed to finalize merged TS file")
        }
        hlsDir.deleteRecursively()
        val size = finalFile.length()
        return HlsDownloadOutcome(finalFile = finalFile, totalBytes = size, downloadedBytes = size)
    }

    fun finalizeDirectoryOutput(
        taskDir: File,
        hlsDir: File,
        plan: HlsDownloadPlan,
        videoMaps: Map<HlsInitMap, String>,
        audioMaps: Map<HlsInitMap, String>,
    ): HlsDownloadOutcome {
        File(hlsDir, VARIANT_FILE_NAME).delete()
        val indexFile = File(taskDir, HlsDownloadEngine.INDEX_MANIFEST_NAME)
        val hasSeparateTracks = plan.audio != null || plan.subtitles != null

        if (!hasSeparateTracks) {
            indexFile.writeText(
                buildLocalMediaManifest(plan.video, "v", videoMaps),
                Charsets.UTF_8,
            )
        } else {
            File(taskDir, VIDEO_MANIFEST_NAME).writeText(
                buildLocalMediaManifest(plan.video, "v", videoMaps),
                Charsets.UTF_8,
            )
            plan.audio?.let { audio ->
                File(taskDir, AUDIO_MANIFEST_NAME).writeText(
                    buildLocalMediaManifest(audio.playlist, "a", audioMaps),
                    Charsets.UTF_8,
                )
            }
            plan.subtitles?.let { subs ->
                File(taskDir, SUBS_MANIFEST_NAME).writeText(
                    buildLocalMediaManifest(subs.playlist, "s", emptyMap()),
                    Charsets.UTF_8,
                )
            }
            indexFile.writeText(buildLocalMasterManifest(plan), Charsets.UTF_8)
        }

        val totalSize = taskDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return HlsDownloadOutcome(finalFile = indexFile, totalBytes = totalSize, downloadedBytes = totalSize)
    }

    fun segmentFile(hlsDir: File, prefix: String, index: Int, segment: HlsSegment): File =
        File(hlsDir, segmentFileName(prefix, index, segment))

    fun segmentFileName(prefix: String, index: Int, segment: HlsSegment): String =
        String.format(Locale.US, "%s_%05d.%s", prefix, index, segmentExtension(segment, prefix))

    private fun segmentExtension(segment: HlsSegment, prefix: String): String {
        val pathOnly = segment.uri.substringBefore('#').substringBefore('?')
        val ext = pathOnly.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext in ALLOWED_SEGMENT_EXTENSIONS) return ext
        return when {
            prefix == "s" -> "vtt"
            segment.map != null -> "m4s"
            else -> "ts"
        }
    }

    private fun resolveTsFileName(displayName: String?): String {
        val raw = displayName?.trim().orEmpty()
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
            .trimEnd('.')
        val stripped = when {
            raw.endsWith(".m3u8", ignoreCase = true) -> raw.dropLast(5)
            raw.endsWith(".ts", ignoreCase = true) -> raw.dropLast(3)
            else -> raw
        }.trim().trimEnd('.').take(160)
        return "${stripped.ifBlank { DEFAULT_TS_BASE_NAME }}.ts"
    }

    private fun buildLocalMediaManifest(
        media: HlsPlaylist.Media,
        prefix: String,
        mapFileNames: Map<HlsInitMap, String>,
    ): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:7")
        val targetDuration = kotlin.math.ceil(media.targetDurationSec.coerceAtLeast(1.0)).toInt()
        appendLine("#EXT-X-TARGETDURATION:$targetDuration")
        appendLine("#EXT-X-MEDIA-SEQUENCE:0")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")

        var lastMap: HlsInitMap? = null
        media.segments.forEachIndexed { index, segment ->
            if (segment.discontinuity) {
                appendLine("#EXT-X-DISCONTINUITY")
            }
            val map = segment.map
            if (map != null && map != lastMap) {
                val localMapName = mapFileNames[map]
                if (localMapName != null) {
                    appendLine("#EXT-X-MAP:URI=\"${HlsDownloadEngine.HLS_DIR}/$localMapName\"")
                }
                lastMap = map
            }
            appendLine(String.format(Locale.US, "#EXTINF:%.6f,", segment.durationSec))
            appendLine("${HlsDownloadEngine.HLS_DIR}/${segmentFileName(prefix, index, segment)}")
        }
        appendLine("#EXT-X-ENDLIST")
    }

    private fun buildLocalMasterManifest(plan: HlsDownloadPlan): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:7")
        val audioGroup = if (plan.audio != null) "aud" else null
        val subsGroup = if (plan.subtitles != null) "subs" else null

        plan.audio?.let { audio ->
            val langAttr = audio.track.language?.let { ",LANGUAGE=\"$it\"" }.orEmpty()
            val name = audio.track.name.ifBlank { "Audio" }.replace('"', '\'')
            appendLine(
                "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"$audioGroup\",NAME=\"$name\"" +
                    "$langAttr,DEFAULT=YES,AUTOSELECT=YES,URI=\"$AUDIO_MANIFEST_NAME\"",
            )
        }
        plan.subtitles?.let { subs ->
            val langAttr = subs.track.language?.let { ",LANGUAGE=\"$it\"" }.orEmpty()
            val name = subs.track.name.ifBlank { "Subtitles" }.replace('"', '\'')
            appendLine(
                "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"$subsGroup\",NAME=\"$name\"" +
                    "$langAttr,DEFAULT=YES,AUTOSELECT=YES,URI=\"$SUBS_MANIFEST_NAME\"",
            )
        }

        val attrs = mutableListOf<String>()
        val bandwidth = plan.variant?.bandwidth?.takeIf { it > 0L } ?: DEFAULT_LOCAL_BANDWIDTH
        attrs += "BANDWIDTH=$bandwidth"
        val w = plan.variant?.width
        val h = plan.variant?.height
        if (w != null && h != null && w > 0 && h > 0) {
            attrs += "RESOLUTION=${w}x$h"
        }
        plan.variant?.frameRate?.takeIf { it > 0.0 }?.let { fps ->
            attrs += String.format(Locale.US, "FRAME-RATE=%.3f", fps)
        }
        if (audioGroup != null) attrs += "AUDIO=\"$audioGroup\""
        if (subsGroup != null) attrs += "SUBTITLES=\"$subsGroup\""
        appendLine("#EXT-X-STREAM-INF:${attrs.joinToString(",")}")
        appendLine(VIDEO_MANIFEST_NAME)
    }
}
