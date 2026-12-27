package dev.gyro.core.data.download

import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.HlsByteRange
import dev.gyro.core.model.HlsEncryptionKey
import dev.gyro.core.model.HlsInitMap
import dev.gyro.core.model.HlsMediaTrack
import dev.gyro.core.model.HlsPlaylist
import dev.gyro.core.model.HlsPlaylistParser
import dev.gyro.core.model.HlsProbeResult
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.model.HlsSegment
import dev.gyro.core.model.HlsVariant
import dev.gyro.core.network.di.BaseHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class HlsDownloadProgress(
    val downloadedBytes: Long,
    val estimatedTotalBytes: Long,
    val completedSegments: Int,
    val totalSegments: Int,
)

data class HlsDownloadOutcome(
    val finalFile: File,
    val totalBytes: Long,
    val downloadedBytes: Long,
)

/**
 * Zero-dependency concurrent HLS (`.m3u8`) VOD downloader backed by `OkHttp`, coroutines, and
 * `javax.crypto.Cipher` AES-128-CBC decryption.
 *
 * - Pure `.ts` single-track streams are concatenated sequentially into one `.ts` file.
 * - fMP4 (`.m4s` / `#EXT-X-MAP`) or separate `#EXT-X-MEDIA` audio/subtitle tracks are stored
 *   under `hls/` alongside rewritten relative-path manifests (`index.m3u8`).
 */
@Singleton
class HlsDownloadEngine @Inject constructor(
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) {

    suspend fun probe(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): HlsProbeResult = withContext(ioDispatcher) {
        try {
            val manifestText = fetchText(url, headers)
            when (val parsed = HlsPlaylistParser.parse(url, manifestText)) {
                is HlsPlaylist.Media -> probeMedia(url, url, parsed)
                is HlsPlaylist.Master -> probeMaster(url, parsed, headers)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            HlsProbeResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        }
    }

    fun saveSelectedVariant(taskDir: File, variantUrl: String) {
        val hlsDir = File(taskDir, HLS_DIR).apply { mkdirs() }
        val file = File(hlsDir, VARIANT_FILE_NAME)
        file.writeText(variantUrl.trim(), Charsets.UTF_8)
    }

    fun readSelectedVariant(taskDir: File): String? {
        val file = File(File(taskDir, HLS_DIR), VARIANT_FILE_NAME)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8).trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun measureDownloadedBytes(taskDir: File): Long {
        val hlsDir = File(taskDir, HLS_DIR)
        if (!hlsDir.isDirectory) return 0L
        return hlsDir.listFiles()
            ?.asSequence()
            ?.filter { file ->
                file.isFile &&
                    file.extension.lowercase(Locale.US) in MEASURABLE_SEGMENT_EXTENSIONS
            }
            ?.sumOf { it.length() }
            ?: 0L
    }

    suspend fun download(
        taskDir: File,
        playlistUrl: String,
        displayName: String?,
        headers: Map<String, String>,
        initialEstimatedBytes: Long = -1L,
        rateLimiter: DownloadRateLimiter? = null,
        onProgress: suspend (HlsDownloadProgress) -> Unit = {},
    ): HlsDownloadOutcome = withContext(ioDispatcher) {
        val hlsDir = File(taskDir, HLS_DIR).apply { mkdirs() }
        val variantOverride = readSelectedVariant(taskDir)
        val plan = resolveDownloadPlan(playlistUrl, variantOverride, headers)

        val progressState = ProgressTracker(
            totalSegments = plan.totalSegmentCount,
            initialEstimatedBytes = initialEstimatedBytes,
            onProgress = onProgress,
        )
        val semaphore = Semaphore(MAX_CONCURRENT_SEGMENTS)
        val keyCache = HlsKeyCache(httpClient, headers)

        val videoMaps = downloadInitMaps(plan.video.segments, "vmap", hlsDir, headers, semaphore)
        downloadTrackSegments(
            prefix = "v",
            segments = plan.video.segments,
            hlsDir = hlsDir,
            headers = headers,
            semaphore = semaphore,
            keyCache = keyCache,
            progress = progressState,
            rateLimiter = rateLimiter,
        )

        val audioMaps = plan.audio?.let { audio ->
            downloadInitMaps(audio.playlist.segments, "amap", hlsDir, headers, semaphore)
        }.orEmpty()
        plan.audio?.let { audio ->
            downloadTrackSegments(
                prefix = "a",
                segments = audio.playlist.segments,
                hlsDir = hlsDir,
                headers = headers,
                semaphore = semaphore,
                keyCache = keyCache,
                progress = progressState,
                rateLimiter = rateLimiter,
            )
        }

        plan.subtitles?.let { subs ->
            downloadTrackSegments(
                prefix = "s",
                segments = subs.playlist.segments,
                hlsDir = hlsDir,
                headers = headers,
                semaphore = semaphore,
                keyCache = keyCache,
                progress = progressState,
                rateLimiter = rateLimiter,
            )
        }

        val hasSeparateTracks = plan.audio != null || plan.subtitles != null
        val useDirectoryOutput = plan.video.hasFmp4 || hasSeparateTracks
        val outcome = if (useDirectoryOutput) {
            finalizeDirectoryOutput(taskDir, hlsDir, plan, videoMaps, audioMaps)
        } else {
            finalizeMergedTsOutput(taskDir, hlsDir, plan.video.segments, displayName)
        }
        progressState.emitComplete(outcome.downloadedBytes)
        outcome
    }

    private suspend fun probeMaster(
        playlistUrl: String,
        master: HlsPlaylist.Master,
        headers: Map<String, String>,
    ): HlsProbeResult {
        if (master.variants.isEmpty()) {
            return HlsProbeResult.Failed("Master playlist contains no variants")
        }
        val firstVariant = master.variants.first()
        val firstMedia = fetchMediaPlaylist(firstVariant.url, headers)
        validateMediaPlaylist(firstMedia)?.let { return it }

        val durationSec = firstMedia.totalDurationSec
        if (master.variants.size == 1) {
            val hasSeparate = hasSeparateMediaTracks(master, firstVariant)
            return HlsProbeResult.ReadySingle(
                playlistUrl = playlistUrl,
                targetUrl = firstVariant.url,
                durationSec = durationSec,
                estimatedBytes = firstVariant.estimatedBytes(durationSec),
                hasFmp4 = firstMedia.hasFmp4,
                hasSeparateTracks = hasSeparate,
            )
        }

        val distinctAudioGroups = master.variants.mapNotNull { it.audioGroupId }.distinct()
        val showAudioLabel = distinctAudioGroups.size > 1
        val resolved = master.variants.map { variant ->
            val audioLabel = if (showAudioLabel) {
                selectRendition(master.mediaTracks, MEDIA_TYPE_AUDIO, variant.audioGroupId)
                    ?.let { it.name.takeIf(String::isNotBlank) ?: it.language ?: it.groupId }
            } else {
                null
            }
            HlsResolvedVariant(
                variant = variant,
                durationSec = durationSec,
                estimatedBytes = variant.estimatedBytes(durationSec),
                hasFmp4 = firstMedia.hasFmp4,
                hasSeparateTracks = hasSeparateMediaTracks(master, variant),
                audioLabel = audioLabel,
            )
        }
        return HlsProbeResult.ReadyMaster(playlistUrl = playlistUrl, variants = resolved)
    }

    private fun probeMedia(
        playlistUrl: String,
        targetUrl: String,
        media: HlsPlaylist.Media,
    ): HlsProbeResult {
        validateMediaPlaylist(media)?.let { return it }
        return HlsProbeResult.ReadySingle(
            playlistUrl = playlistUrl,
            targetUrl = targetUrl,
            durationSec = media.totalDurationSec,
            estimatedBytes = null,
            hasFmp4 = media.hasFmp4,
            hasSeparateTracks = false,
        )
    }

    private fun validateMediaPlaylist(media: HlsPlaylist.Media): HlsProbeResult? = when {
        !media.isVod -> HlsProbeResult.LiveNotSupported
        media.hasUnsupportedEncryption ->
            HlsProbeResult.UnsupportedEncryption(media.unsupportedEncryptionMethod ?: "DRM")
        media.segments.isEmpty() -> HlsProbeResult.Failed("HLS playlist has no segments")
        else -> null
    }

    private fun hasSeparateMediaTracks(master: HlsPlaylist.Master, variant: HlsVariant): Boolean {
        val hasAudio = variant.audioGroupId != null && master.mediaTracks.any {
            it.type.equals(MEDIA_TYPE_AUDIO, ignoreCase = true) &&
                it.groupId == variant.audioGroupId &&
                !it.uri.isNullOrBlank()
        }
        val hasSubs = variant.subtitleGroupId != null && master.mediaTracks.any {
            it.type.equals(MEDIA_TYPE_SUBTITLES, ignoreCase = true) &&
                it.groupId == variant.subtitleGroupId &&
                !it.uri.isNullOrBlank()
        }
        return hasAudio || hasSubs
    }

    private suspend fun resolveDownloadPlan(
        playlistUrl: String,
        variantOverride: String?,
        headers: Map<String, String>,
    ): DownloadPlan {
        val rootText = fetchText(playlistUrl, headers)
        val rootPlaylist = HlsPlaylistParser.parse(playlistUrl, rootText)
        return when (rootPlaylist) {
            is HlsPlaylist.Media -> {
                assertPlayableVod(rootPlaylist)
                DownloadPlan(video = rootPlaylist, variant = null, audio = null, subtitles = null)
            }
            is HlsPlaylist.Master -> {
                if (rootPlaylist.variants.isEmpty()) {
                    throw IOException("Master playlist contains no variants")
                }
                val selectedVariant = if (variantOverride != null) {
                    rootPlaylist.variants.firstOrNull { it.url == variantOverride }
                        ?: HlsVariant(url = variantOverride, bandwidth = 0L)
                } else {
                    rootPlaylist.variants.first()
                }
                val videoMedia = fetchMediaPlaylist(selectedVariant.url, headers)
                assertPlayableVod(videoMedia)
                val audioTrack = selectRendition(rootPlaylist.mediaTracks, MEDIA_TYPE_AUDIO, selectedVariant.audioGroupId)
                val audioMedia = audioTrack?.uri?.let { uri ->
                    fetchMediaPlaylist(uri, headers).takeIf {
                        it.isVod && !it.hasUnsupportedEncryption && it.segments.isNotEmpty()
                    }
                }
                val subTrack = selectRendition(
                    rootPlaylist.mediaTracks,
                    MEDIA_TYPE_SUBTITLES,
                    selectedVariant.subtitleGroupId,
                )
                val subMedia = subTrack?.uri?.let { uri ->
                    fetchMediaPlaylist(uri, headers).takeIf {
                        it.isVod && !it.hasUnsupportedEncryption && it.segments.isNotEmpty()
                    }
                }
                DownloadPlan(
                    video = videoMedia,
                    variant = selectedVariant,
                    audio = if (audioTrack != null && audioMedia != null) RenditionPlan(audioTrack, audioMedia) else null,
                    subtitles = if (subTrack != null && subMedia != null) RenditionPlan(subTrack, subMedia) else null,
                )
            }
        }
    }

    private fun selectRendition(
        tracks: List<HlsMediaTrack>,
        type: String,
        groupId: String?,
    ): HlsMediaTrack? {
        if (groupId.isNullOrBlank()) return null
        val candidates = tracks.filter {
            it.type.equals(type, ignoreCase = true) && it.groupId == groupId && !it.uri.isNullOrBlank()
        }
        return candidates.firstOrNull { it.isDefault }
            ?: candidates.firstOrNull { it.isAutoSelect }
            ?: candidates.firstOrNull()
    }

    private fun assertPlayableVod(media: HlsPlaylist.Media) {
        if (!media.isVod) {
            throw IOException("Live HLS streams are not supported for offline download")
        }
        if (media.hasUnsupportedEncryption) {
            throw IOException("Unsupported HLS encryption: ${media.unsupportedEncryptionMethod ?: "DRM"}")
        }
        if (media.segments.isEmpty()) {
            throw IOException("HLS playlist has no segments")
        }
    }

    private suspend fun downloadInitMaps(
        segments: List<HlsSegment>,
        prefix: String,
        hlsDir: File,
        headers: Map<String, String>,
        semaphore: Semaphore,
    ): Map<HlsInitMap, String> {
        val uniqueMaps = segments.mapNotNull { it.map }.distinct()
        val result = linkedMapOf<HlsInitMap, String>()
        uniqueMaps.forEachIndexed { index, initMap ->
            val fileName = String.format(Locale.US, "%s_%03d.mp4", prefix, index)
            val target = File(hlsDir, fileName)
            if (!target.isFile || target.length() == 0L) {
                semaphore.withPermit {
                    retryWithBackoff {
                        val bytes = fetchBytes(initMap.uri, headers, initMap.byteRange)
                        writeAtomically(target, bytes)
                    }
                }
            }
            result[initMap] = fileName
        }
        return result
    }

    private suspend fun downloadTrackSegments(
        prefix: String,
        segments: List<HlsSegment>,
        hlsDir: File,
        headers: Map<String, String>,
        semaphore: Semaphore,
        keyCache: HlsKeyCache,
        progress: ProgressTracker,
        rateLimiter: DownloadRateLimiter?,
    ) = coroutineScope {
        segments.mapIndexed { index, segment ->
            async(ioDispatcher) {
                val segFile = segmentFile(hlsDir, prefix, index, segment)
                if (segFile.isFile && segFile.length() > 0L) {
                    progress.onSegmentComplete(segmentBytes = segFile.length())
                    return@async
                }
                semaphore.withPermit {
                    val result = retryWithBackoff {
                        currentCoroutineContext().ensureActive()
                        downloadSegmentToFile(
                            segment = segment,
                            segFile = segFile,
                            headers = headers,
                            keyCache = keyCache,
                            rateLimiter = rateLimiter,
                            onBytesDelta = progress::onBytesDelta,
                        )
                    }
                    progress.onSegmentComplete(
                        segmentBytes = result.writtenBytes,
                        streamedBytes = result.streamedBytes,
                    )
                }
            }
        }.awaitAll()
    }

    private suspend fun downloadSegmentToFile(
        segment: HlsSegment,
        segFile: File,
        headers: Map<String, String>,
        keyCache: HlsKeyCache,
        rateLimiter: DownloadRateLimiter?,
        onBytesDelta: suspend (Long) -> Unit,
    ): SegmentDownloadResult {
        val request = buildSegmentRequest(segment.uri, headers, segment.byteRange)
        val call = httpClient.newCall(request)
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        var streamed = 0L
        try {
            return call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} for ${resp.request.url}")
                }
                val body = resp.body ?: throw IOException("Empty response body")
                val canStreamDirect = segment.byteRange == null &&
                    segment.key?.isNone != false
                if (canStreamDirect) {
                    streamDirectToSegmentFile(body.byteStream(), segFile, rateLimiter) { delta ->
                        streamed += delta
                        onBytesDelta(delta)
                    }
                    SegmentDownloadResult(writtenBytes = streamed, streamedBytes = streamed)
                } else {
                    val rawBytes = readStreamBytes(body.byteStream(), rateLimiter) { delta ->
                        streamed += delta
                        onBytesDelta(delta)
                    }
                    val sliced = sliceIfFullResponseForByteRange(resp.code, rawBytes, segment.byteRange)
                    val plainBytes = decryptIfNeeded(sliced, segment, keyCache)
                    writeAtomically(segFile, plainBytes)
                    SegmentDownloadResult(writtenBytes = plainBytes.size.toLong(), streamedBytes = streamed)
                }
            }
        } catch (t: Throwable) {
            if (streamed > 0L) {
                runCatching { onBytesDelta(-streamed) }
            }
            throw t
        } finally {
            cancelHandle.dispose()
        }
    }

    private suspend fun streamDirectToSegmentFile(
        input: InputStream,
        target: File,
        rateLimiter: DownloadRateLimiter?,
        onDelta: suspend (Long) -> Unit,
    ) {
        val part = File(target.parentFile, "${target.name}.part")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        try {
            input.use { stream ->
                FileOutputStream(part).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = stream.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            rateLimiter?.acquire(read)
                            out.write(buffer, 0, read)
                            onDelta(read.toLong())
                        }
                    }
                    out.fd.sync()
                }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                throw IOException("Failed to commit segment file ${target.name}")
            }
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    private suspend fun readStreamBytes(
        input: InputStream,
        rateLimiter: DownloadRateLimiter?,
        onDelta: suspend (Long) -> Unit,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                if (read > 0) {
                    rateLimiter?.acquire(read)
                    out.write(buffer, 0, read)
                    onDelta(read.toLong())
                }
            }
        }
        return out.toByteArray()
    }

    private fun buildSegmentRequest(
        url: String,
        headers: Map<String, String>,
        byteRange: HlsByteRange?,
    ): Request = Request.Builder()
        .url(url)
        .header("Accept-Encoding", "identity")
        .apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (byteRange != null) {
                header("Range", byteRange.rangeHeaderValue)
            }
        }
        .build()

    private suspend fun decryptIfNeeded(
        rawBytes: ByteArray,
        segment: HlsSegment,
        keyCache: HlsKeyCache,
    ): ByteArray {
        val keySpec = segment.key ?: return rawBytes
        if (keySpec.isNone) return rawBytes
        if (!keySpec.isAes128) {
            throw IOException("Unsupported HLS encryption method: ${keySpec.method}")
        }
        val keyUri = keySpec.uri ?: throw IOException("AES-128 key URI missing")
        val keyBytes = keyCache.get(keyUri)
        val ivBytes = buildIv(keySpec, segment.sequence)
        return decryptAes128Cbc(rawBytes, keyBytes, ivBytes)
    }

    private suspend fun finalizeMergedTsOutput(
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
                currentCoroutineContext().ensureActive()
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

    private fun finalizeDirectoryOutput(
        taskDir: File,
        hlsDir: File,
        plan: DownloadPlan,
        videoMaps: Map<HlsInitMap, String>,
        audioMaps: Map<HlsInitMap, String>,
    ): HlsDownloadOutcome {
        File(hlsDir, VARIANT_FILE_NAME).delete()
        val indexFile = File(taskDir, INDEX_MANIFEST_NAME)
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
                    appendLine("#EXT-X-MAP:URI=\"$HLS_DIR/$localMapName\"")
                }
                lastMap = map
            }
            appendLine(String.format(Locale.US, "#EXTINF:%.6f,", segment.durationSec))
            appendLine("$HLS_DIR/${segmentFileName(prefix, index, segment)}")
        }
        appendLine("#EXT-X-ENDLIST")
    }

    private fun buildLocalMasterManifest(plan: DownloadPlan): String = buildString {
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

    private suspend fun fetchMediaPlaylist(
        url: String,
        headers: Map<String, String>,
    ): HlsPlaylist.Media {
        val text = fetchText(url, headers)
        return when (val parsed = HlsPlaylistParser.parse(url, text)) {
            is HlsPlaylist.Media -> parsed
            is HlsPlaylist.Master -> throw IOException("Nested HLS master playlist is not supported")
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>): String {
        val bytes = fetchBytes(url, headers, byteRange = null)
        return bytes.toString(Charsets.UTF_8)
    }

    private suspend fun fetchBytes(
        url: String,
        headers: Map<String, String>,
        byteRange: HlsByteRange?,
    ): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .apply {
                headers.forEach { (name, value) -> header(name, value) }
                if (byteRange != null) {
                    header("Range", byteRange.rangeHeaderValue)
                }
            }
            .build()
        return httpClient.newCall(request).awaitBytes(byteRange)
    }

    private suspend fun Call.awaitBytes(byteRange: HlsByteRange?): ByteArray =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            try {
                                if (!resp.isSuccessful) {
                                    throw IOException("HTTP ${resp.code} for ${resp.request.url}")
                                }
                                val body = resp.body?.bytes() ?: throw IOException("Empty response body")
                                val sliced = sliceIfFullResponseForByteRange(resp.code, body, byteRange)
                                if (cont.isActive) cont.resume(sliced)
                            } catch (e: Exception) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }
                        }
                    }
                },
            )
        }

    private fun sliceIfFullResponseForByteRange(
        code: Int,
        body: ByteArray,
        byteRange: HlsByteRange?,
    ): ByteArray {
        if (byteRange == null || code != 200) return body
        val start = byteRange.offset.toInt()
        val endExclusive = (byteRange.offset + byteRange.length).toInt()
        if (start < 0 || endExclusive > body.size || start >= endExclusive) {
            throw IOException("Server ignored Range header and response size ${body.size} does not cover $byteRange")
        }
        return body.copyOfRange(start, endExclusive)
    }

    private suspend fun <T> retryWithBackoff(block: suspend () -> T): T {
        var lastError: Exception? = null
        for (attempt in 0 until MAX_RETRIES) {
            try {
                return block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
                if (attempt < MAX_RETRIES - 1) {
                    delay(RETRY_BASE_DELAY_MS shl attempt)
                }
            }
        }
        throw lastError ?: IOException("HLS segment download failed")
    }

    private fun writeAtomically(target: File, data: ByteArray) {
        val part = File(target.parentFile, "${target.name}.part")
        FileOutputStream(part).use { out ->
            out.write(data)
            out.fd.sync()
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("Failed to commit segment file ${target.name}")
        }
    }

    private fun segmentFile(hlsDir: File, prefix: String, index: Int, segment: HlsSegment): File =
        File(hlsDir, segmentFileName(prefix, index, segment))

    private fun segmentFileName(prefix: String, index: Int, segment: HlsSegment): String =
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

    private class HlsKeyCache(
        private val httpClient: OkHttpClient,
        private val headers: Map<String, String>,
    ) {
        private val mutex = Mutex()
        private val keys = mutableMapOf<String, ByteArray>()

        suspend fun get(keyUri: String): ByteArray = mutex.withLock {
            keys[keyUri]?.let { return it }
            val request = Request.Builder()
                .url(keyUri)
                .header("Accept-Encoding", "identity")
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .build()
            val bytes = suspendCancellableCoroutine<ByteArray> { cont ->
                val call = httpClient.newCall(request)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) cont.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use { resp ->
                                try {
                                    if (!resp.isSuccessful) {
                                        throw IOException("HTTP ${resp.code} fetching AES-128 key")
                                    }
                                    val data = resp.body?.bytes() ?: throw IOException("Empty AES-128 key response")
                                    if (cont.isActive) cont.resume(data)
                                } catch (e: Exception) {
                                    if (cont.isActive) cont.resumeWithException(e)
                                }
                            }
                        }
                    },
                )
            }
            if (bytes.size != AES_KEY_BYTES) {
                throw IOException("Invalid AES-128 key length: ${bytes.size} bytes")
            }
            keys[keyUri] = bytes
            bytes
        }
    }

    private data class SegmentDownloadResult(
        val writtenBytes: Long,
        val streamedBytes: Long,
    )

    private class ProgressTracker(
        private val totalSegments: Int,
        private val initialEstimatedBytes: Long,
        private val onProgress: suspend (HlsDownloadProgress) -> Unit,
    ) {
        private val completed = AtomicInteger(0)
        private val committedBytes = AtomicLong(0L)
        private val inFlightBytes = AtomicLong(0L)
        private val lastEmitMs = AtomicLong(0L)
        private val emitMutex = Mutex()

        suspend fun onBytesDelta(delta: Long) {
            inFlightBytes.addAndGet(delta)
            if (delta <= 0L) return
            val now = System.nanoTime() / 1_000_000L
            if (now - lastEmitMs.get() < PROGRESS_THROTTLE_MS) return
            if (!emitMutex.tryLock()) return
            try {
                val done = completed.get()
                val totalDownloaded = (committedBytes.get() + inFlightBytes.get()).coerceAtLeast(0L)
                lastEmitMs.set(now)
                onProgress(
                    HlsDownloadProgress(
                        downloadedBytes = totalDownloaded,
                        estimatedTotalBytes = estimateTotal(done, totalDownloaded),
                        completedSegments = done,
                        totalSegments = totalSegments,
                    ),
                )
            } finally {
                emitMutex.unlock()
            }
        }

        suspend fun onSegmentComplete(segmentBytes: Long, streamedBytes: Long = 0L) {
            if (streamedBytes > 0L) {
                inFlightBytes.addAndGet(-streamedBytes)
            }
            val done = completed.incrementAndGet()
            val committed = committedBytes.addAndGet(segmentBytes)
            val totalDownloaded = (committed + inFlightBytes.get()).coerceAtLeast(committed)
            val now = System.nanoTime() / 1_000_000L
            val prev = lastEmitMs.get()
            if (done < totalSegments && now - prev < PROGRESS_THROTTLE_MS) return
            emitMutex.withLock {
                val estimatedTotal = estimateTotal(done, totalDownloaded)
                lastEmitMs.set(now)
                onProgress(
                    HlsDownloadProgress(
                        downloadedBytes = totalDownloaded,
                        estimatedTotalBytes = estimatedTotal,
                        completedSegments = done,
                        totalSegments = totalSegments,
                    ),
                )
            }
        }

        suspend fun emitComplete(finalBytes: Long) {
            emitMutex.withLock {
                onProgress(
                    HlsDownloadProgress(
                        downloadedBytes = finalBytes,
                        estimatedTotalBytes = finalBytes,
                        completedSegments = totalSegments,
                        totalSegments = totalSegments,
                    ),
                )
            }
        }

        private fun estimateTotal(done: Int, totalDownloaded: Long): Long {
            val baseline = initialEstimatedBytes.takeIf { it > 0L } ?: 0L
            if (totalSegments <= 0) return maxOf(totalDownloaded, baseline)
            if (done <= 0) return maxOf(totalDownloaded, baseline)
            val extrapolated = (totalDownloaded.toDouble() / done * totalSegments).toLong()
            return if (done >= totalSegments) {
                totalDownloaded
            } else {
                maxOf(extrapolated, totalDownloaded, baseline)
            }
        }
    }

    private data class RenditionPlan(
        val track: HlsMediaTrack,
        val playlist: HlsPlaylist.Media,
    )

    private data class DownloadPlan(
        val video: HlsPlaylist.Media,
        val variant: HlsVariant?,
        val audio: RenditionPlan?,
        val subtitles: RenditionPlan?,
    ) {
        val totalSegmentCount: Int
            get() = video.segments.size +
                (audio?.playlist?.segments?.size ?: 0) +
                (subtitles?.playlist?.segments?.size ?: 0)
    }

    companion object {
        const val HLS_DIR = "hls"
        const val INDEX_MANIFEST_NAME = "index.m3u8"
        private const val VIDEO_MANIFEST_NAME = "video.m3u8"
        private const val AUDIO_MANIFEST_NAME = "audio.m3u8"
        private const val SUBS_MANIFEST_NAME = "subs.m3u8"
        private const val VARIANT_FILE_NAME = "variant.url"
        private const val DEFAULT_TS_BASE_NAME = "video"
        private val ALLOWED_SEGMENT_EXTENSIONS = setOf(
            "m4s", "mp4", "m4a", "m4v", "ts", "mts", "m2ts",
            "aac", "vtt", "webvtt", "srt", "ass", "ssa",
            "ac3", "eac3", "ec3",
        )
        private val MEASURABLE_SEGMENT_EXTENSIONS = ALLOWED_SEGMENT_EXTENSIONS + "seg"
        private const val MEDIA_TYPE_AUDIO = "AUDIO"
        private const val MEDIA_TYPE_SUBTITLES = "SUBTITLES"
        private const val MAX_CONCURRENT_SEGMENTS = 5
        private const val MAX_RETRIES = 3
        private const val RETRY_BASE_DELAY_MS = 500L
        private const val PROGRESS_THROTTLE_MS = 400L
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MERGE_BUFFER_BYTES = 128 * 1024
        private const val AES_KEY_BYTES = 16
        private const val DEFAULT_LOCAL_BANDWIDTH = 1_000_000L

        internal fun buildIv(key: HlsEncryptionKey, sequence: Long): ByteArray {
            val rawHex = key.ivHex?.trim()
                ?.removePrefix("0x")
                ?.removePrefix("0X")
                ?.takeIf { it.isNotEmpty() }
            if (rawHex != null) {
                val padded = rawHex.padStart(AES_KEY_BYTES * 2, '0').takeLast(AES_KEY_BYTES * 2)
                return ByteArray(AES_KEY_BYTES) { idx ->
                    padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
                }
            }
            val bytes = BigInteger.valueOf(sequence).toByteArray()
            val iv = ByteArray(AES_KEY_BYTES)
            val copyLen = minOf(bytes.size, AES_KEY_BYTES)
            System.arraycopy(bytes, bytes.size - copyLen, iv, AES_KEY_BYTES - copyLen, copyLen)
            return iv
        }

        internal fun decryptAes128Cbc(
            cipherText: ByteArray,
            keyBytes: ByteArray,
            ivBytes: ByteArray,
        ): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                IvParameterSpec(ivBytes),
            )
            return cipher.doFinal(cipherText)
        }
    }
}
