package dev.gyro.core.model

import java.net.URI

/**
 * Byte-range slice specification from `#EXT-X-BYTERANGE` or `#EXT-X-MAP` (`BYTERANGE="..."`).
 */
data class HlsByteRange(
    val length: Long,
    val offset: Long,
) {
    /** HTTP `Range` request header value covering this slice. */
    val rangeHeaderValue: String
        get() = "bytes=$offset-${offset + length - 1}"
}

/**
 * Encryption descriptor parsed from `#EXT-X-KEY`.
 */
data class HlsEncryptionKey(
    val method: String,
    val uri: String? = null,
    val ivHex: String? = null,
    val keyFormat: String? = null,
) {
    val isNone: Boolean
        get() = method.equals(METHOD_NONE, ignoreCase = true)

    val isIdentityKeyFormat: Boolean
        get() = keyFormat.isNullOrBlank() || keyFormat.equals(KEY_FORMAT_IDENTITY, ignoreCase = true)

    val isAes128: Boolean
        get() = method.equals(METHOD_AES_128, ignoreCase = true) && isIdentityKeyFormat && !uri.isNullOrBlank()

    val isSupported: Boolean
        get() = isNone || isAes128

    companion object {
        const val METHOD_NONE = "NONE"
        const val METHOD_AES_128 = "AES-128"
        const val KEY_FORMAT_IDENTITY = "identity"
    }
}

/**
 * Media initialization segment descriptor parsed from `#EXT-X-MAP`.
 */
data class HlsInitMap(
    val uri: String,
    val byteRange: HlsByteRange? = null,
)

/**
 * Alternative audio/subtitle/video rendition declared via `#EXT-X-MEDIA`.
 */
data class HlsMediaTrack(
    val type: String,
    val groupId: String,
    val name: String,
    val language: String? = null,
    val uri: String? = null,
    val isDefault: Boolean = false,
    val isAutoSelect: Boolean = false,
)

/**
 * Stream variant declared via `#EXT-X-STREAM-INF` in a Master Playlist.
 */
data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val averageBandwidth: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Double? = null,
    val codecs: String? = null,
    val audioGroupId: String? = null,
    val subtitleGroupId: String? = null,
) {
    val effectiveBandwidth: Long
        get() = averageBandwidth?.takeIf { it > 0L } ?: bandwidth

    val resolutionLabel: String?
        get() = height?.takeIf { it > 0 }?.let { "${it}p" }

    val videoCodecLabel: String?
        get() = parseVideoCodecLabel(codecs)

    fun estimatedBytes(durationSec: Double): Long? {
        if (durationSec <= 0.0 || effectiveBandwidth <= 0L) return null
        return (durationSec * effectiveBandwidth / BITS_PER_BYTE).toLong()
    }

    companion object {
        private const val BITS_PER_BYTE = 8.0

        val QUALITY_DESC: Comparator<HlsVariant> = compareByDescending<HlsVariant> { it.height ?: 0 }
            .thenByDescending { it.width ?: 0 }
            .thenByDescending { it.bandwidth }

        private fun parseVideoCodecLabel(codecs: String?): String? {
            val tokens = codecs?.split(',')?.map { it.trim().lowercase() }.orEmpty()
            for (token in tokens) {
                val label = when {
                    token.startsWith("dvh1") || token.startsWith("dvhe") -> "DV"
                    token.startsWith("av01") -> "AV1"
                    token.startsWith("hvc1") || token.startsWith("hev1") -> "HEVC"
                    token.startsWith("avc1") || token.startsWith("avc3") -> "H.264"
                    token.startsWith("vp09") || token.startsWith("vp9") -> "VP9"
                    token.startsWith("vp08") || token.startsWith("vp8") -> "VP8"
                    else -> null
                }
                if (label != null) return label
            }
            return null
        }
    }
}

/**
 * Single media segment within an HLS Media Playlist.
 */
data class HlsSegment(
    val uri: String,
    val durationSec: Double,
    val sequence: Long,
    val byteRange: HlsByteRange? = null,
    val key: HlsEncryptionKey? = null,
    val map: HlsInitMap? = null,
    val discontinuity: Boolean = false,
)

/**
 * Parsed RFC 8216 HLS playlist.
 */
sealed interface HlsPlaylist {
    data class Master(
        val variants: List<HlsVariant>,
        val mediaTracks: List<HlsMediaTrack> = emptyList(),
    ) : HlsPlaylist

    data class Media(
        val segments: List<HlsSegment>,
        val isVod: Boolean,
        val targetDurationSec: Double,
        val mediaSequence: Long,
        val totalDurationSec: Double,
        val hasUnsupportedEncryption: Boolean,
        val hasFmp4: Boolean,
        val unsupportedEncryptionMethod: String? = null,
    ) : HlsPlaylist
}

/**
 * Variant enriched with probed Media Playlist duration/size info for UI display.
 */
data class HlsResolvedVariant(
    val variant: HlsVariant,
    val durationSec: Double,
    val estimatedBytes: Long?,
    val hasFmp4: Boolean,
    val hasSeparateTracks: Boolean,
    val audioLabel: String? = null,
)

/**
 * Result of probing an HLS `.m3u8` URL before enqueueing an offline download.
 */
sealed interface HlsProbeResult {
    data class ReadySingle(
        val playlistUrl: String,
        val targetUrl: String,
        val durationSec: Double,
        val estimatedBytes: Long?,
        val hasFmp4: Boolean,
        val hasSeparateTracks: Boolean,
    ) : HlsProbeResult

    data class ReadyMaster(
        val playlistUrl: String,
        val variants: List<HlsResolvedVariant>,
    ) : HlsProbeResult

    data object LiveNotSupported : HlsProbeResult

    data class UnsupportedEncryption(
        val method: String,
    ) : HlsProbeResult

    data class Failed(
        val reason: String,
    ) : HlsProbeResult
}

/**
 * Lightweight RFC 8216 HLS playlist parser implemented in pure Kotlin (zero extra dependencies).
 */
object HlsPlaylistParser {

    private const val TAG_EXTM3U = "#EXTM3U"
    private const val TAG_STREAM_INF = "#EXT-X-STREAM-INF:"
    private const val TAG_MEDIA = "#EXT-X-MEDIA:"
    private const val TAG_EXTINF = "#EXTINF:"
    private const val TAG_TARGET_DURATION = "#EXT-X-TARGETDURATION:"
    private const val TAG_MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
    private const val TAG_ENDLIST = "#EXT-X-ENDLIST"
    private const val TAG_BYTERANGE = "#EXT-X-BYTERANGE:"
    private const val TAG_KEY = "#EXT-X-KEY:"
    private const val TAG_MAP = "#EXT-X-MAP:"
    private const val TAG_DISCONTINUITY = "#EXT-X-DISCONTINUITY"

    private val FMP4_EXTENSIONS = setOf(".m4s", ".mp4", ".m4a", ".cmfv", ".cmfa")
    private val ATTRIBUTE_REGEX = Regex("""([A-Z0-9-]+)=("([^"]*)"|[^,]*)""")

    fun isHlsManifest(text: String): Boolean {
        val normalized = stripBom(text).trimStart()
        return normalized.startsWith(TAG_EXTM3U)
    }

    fun parse(baseUrl: String, text: String): HlsPlaylist {
        val cleaned = stripBom(text)
        val lines = cleaned.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        require(lines.isNotEmpty() && lines.first().startsWith(TAG_EXTM3U)) {
            "Missing #EXTM3U header"
        }

        val isMaster = lines.any { it.startsWith(TAG_STREAM_INF) }
        return if (isMaster) {
            parseMasterPlaylist(baseUrl, lines)
        } else {
            parseMediaPlaylist(baseUrl, lines)
        }
    }

    fun resolveUrl(baseUrl: String, reference: String): String {
        val ref = reference.trim()
        if (ref.isEmpty()) return baseUrl
        if (ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true)) {
            return ref
        }
        return runCatching {
            URI(baseUrl).resolve(ref).toString()
        }.getOrElse {
            fallbackResolveUrl(baseUrl, ref)
        }
    }

    internal fun parseAttributes(raw: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        for (match in ATTRIBUTE_REGEX.findAll(raw)) {
            val key = match.groupValues[1]
            val value = if (match.groups[3] != null) match.groupValues[3] else match.groupValues[2]
            map[key] = value
        }
        return map
    }

    internal fun parseByteRange(spec: String, previousEnd: Long): HlsByteRange? {
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('@', limit = 2)
        val length = parts[0].trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
        val offset = if (parts.size == 2) {
            parts[1].trim().toLongOrNull()?.takeIf { it >= 0L } ?: return null
        } else {
            previousEnd
        }
        return HlsByteRange(length = length, offset = offset)
    }

    private fun parseMasterPlaylist(baseUrl: String, lines: List<String>): HlsPlaylist.Master {
        val variants = mutableListOf<HlsVariant>()
        val mediaTracks = mutableListOf<HlsMediaTrack>()
        var pendingAttrs: Map<String, String>? = null

        for (line in lines) {
            when {
                line.startsWith(TAG_MEDIA) -> {
                    parseMediaTrack(baseUrl, line.removePrefix(TAG_MEDIA))?.let(mediaTracks::add)
                }
                line.startsWith(TAG_STREAM_INF) -> {
                    pendingAttrs = parseAttributes(line.removePrefix(TAG_STREAM_INF))
                }
                line.startsWith('#') -> Unit
                pendingAttrs != null -> {
                    val variantUrl = resolveUrl(baseUrl, line)
                    variants += buildVariant(variantUrl, pendingAttrs)
                    pendingAttrs = null
                }
            }
        }

        val byUrl = variants.distinctBy { it.url }
        val deduped = byUrl.distinctBy { variant ->
            listOf(
                variant.width,
                variant.height,
                variant.frameRate,
                variant.bandwidth,
                variant.codecs?.lowercase(),
                variant.audioGroupId,
                variant.subtitleGroupId,
            )
        }
        val sorted = deduped.sortedWith(HlsVariant.QUALITY_DESC)
        return HlsPlaylist.Master(variants = sorted, mediaTracks = mediaTracks)
    }

    private fun parseMediaTrack(baseUrl: String, attrSpec: String): HlsMediaTrack? {
        val attrs = parseAttributes(attrSpec)
        val type = attrs["TYPE"]?.takeIf { it.isNotBlank() } ?: return null
        val groupId = attrs["GROUP-ID"]?.takeIf { it.isNotBlank() } ?: return null
        val name = attrs["NAME"].orEmpty()
        val uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
        return HlsMediaTrack(
            type = type,
            groupId = groupId,
            name = name,
            language = attrs["LANGUAGE"]?.takeIf { it.isNotBlank() },
            uri = uri,
            isDefault = attrs["DEFAULT"].equals("YES", ignoreCase = true),
            isAutoSelect = attrs["AUTOSELECT"].equals("YES", ignoreCase = true),
        )
    }

    private fun buildVariant(url: String, attrs: Map<String, String>): HlsVariant {
        val resolution = attrs["RESOLUTION"]?.let(::parseResolution)
        return HlsVariant(
            url = url,
            bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L,
            averageBandwidth = attrs["AVERAGE-BANDWIDTH"]?.toLongOrNull(),
            width = resolution?.first,
            height = resolution?.second,
            frameRate = attrs["FRAME-RATE"]?.toDoubleOrNull(),
            codecs = attrs["CODECS"]?.takeIf { it.isNotBlank() },
            audioGroupId = attrs["AUDIO"]?.takeIf { it.isNotBlank() },
            subtitleGroupId = attrs["SUBTITLES"]?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseResolution(spec: String): Pair<Int, Int>? {
        val parts = spec.lowercase().split('x', limit = 2)
        if (parts.size != 2) return null
        val width = parts[0].trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val height = parts[1].trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        return width to height
    }

    private fun parseMediaPlaylist(baseUrl: String, lines: List<String>): HlsPlaylist.Media {
        val state = MediaParseState()
        for (line in lines) {
            state.consume(baseUrl, line)
        }
        return state.toMediaPlaylist()
    }

    private class MediaParseState {
        private val segments = mutableListOf<HlsSegment>()
        private var isVod = false
        private var targetDurationSec = 0.0
        private var mediaSequence = 0L
        private var currentKey: HlsEncryptionKey? = null
        private var currentMap: HlsInitMap? = null
        private var pendingDuration: Double? = null
        private var pendingByteRangeSpec: String? = null
        private var pendingDiscontinuity = false
        private var lastByteRangeEndByUri = mutableMapOf<String, Long>()
        private var lastMapByteRangeEndByUri = mutableMapOf<String, Long>()
        private var hasUnsupportedEncryption = false
        private var unsupportedEncryptionMethod: String? = null
        private var hasFmp4 = false
        private var totalDurationSec = 0.0

        fun consume(baseUrl: String, line: String) {
            when {
                line == TAG_ENDLIST -> isVod = true
                line == TAG_DISCONTINUITY -> pendingDiscontinuity = true
                line.startsWith(TAG_TARGET_DURATION) -> {
                    targetDurationSec = line.removePrefix(TAG_TARGET_DURATION).trim().toDoubleOrNull() ?: targetDurationSec
                }
                line.startsWith(TAG_MEDIA_SEQUENCE) -> {
                    mediaSequence = line.removePrefix(TAG_MEDIA_SEQUENCE).trim().toLongOrNull() ?: mediaSequence
                }
                line.startsWith(TAG_KEY) -> handleKeyTag(baseUrl, line.removePrefix(TAG_KEY))
                line.startsWith(TAG_MAP) -> handleMapTag(baseUrl, line.removePrefix(TAG_MAP))
                line.startsWith(TAG_BYTERANGE) -> pendingByteRangeSpec = line.removePrefix(TAG_BYTERANGE)
                line.startsWith(TAG_EXTINF) -> {
                    val value = line.removePrefix(TAG_EXTINF).substringBefore(',').trim()
                    pendingDuration = value.toDoubleOrNull() ?: 0.0
                }
                line.startsWith('#') -> Unit
                pendingDuration != null -> handleSegmentUri(baseUrl, line)
            }
        }

        private fun handleKeyTag(baseUrl: String, attrSpec: String) {
            val attrs = parseAttributes(attrSpec)
            val method = attrs["METHOD"]?.trim().orEmpty()
            if (method.isEmpty() || method.equals(HlsEncryptionKey.METHOD_NONE, ignoreCase = true)) {
                currentKey = null
                return
            }
            val uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) }
            val key = HlsEncryptionKey(
                method = method,
                uri = uri,
                ivHex = attrs["IV"]?.takeIf { it.isNotBlank() },
                keyFormat = attrs["KEYFORMAT"]?.takeIf { it.isNotBlank() },
            )
            if (!key.isSupported) {
                hasUnsupportedEncryption = true
                if (unsupportedEncryptionMethod == null) {
                    unsupportedEncryptionMethod = if (!key.isIdentityKeyFormat) {
                        key.keyFormat ?: method
                    } else {
                        method
                    }
                }
            }
            currentKey = key
        }

        private fun handleMapTag(baseUrl: String, attrSpec: String) {
            val attrs = parseAttributes(attrSpec)
            val rawUri = attrs["URI"]?.takeIf { it.isNotBlank() } ?: return
            val resolvedUri = resolveUrl(baseUrl, rawUri)
            val prevEnd = lastMapByteRangeEndByUri[resolvedUri] ?: 0L
            val byteRange = attrs["BYTERANGE"]?.let { parseByteRange(it, prevEnd) }
            if (byteRange != null) {
                lastMapByteRangeEndByUri[resolvedUri] = byteRange.offset + byteRange.length
            }
            currentMap = HlsInitMap(uri = resolvedUri, byteRange = byteRange)
            hasFmp4 = true
        }

        private fun handleSegmentUri(baseUrl: String, rawLine: String) {
            val duration = pendingDuration ?: return
            val resolvedUri = resolveUrl(baseUrl, rawLine)
            val byteRange = pendingByteRangeSpec?.let { spec ->
                val prevEnd = lastByteRangeEndByUri[resolvedUri] ?: 0L
                parseByteRange(spec, prevEnd)?.also { range ->
                    lastByteRangeEndByUri[resolvedUri] = range.offset + range.length
                }
            }
            if (isFmp4SegmentUri(resolvedUri)) {
                hasFmp4 = true
            }
            val sequence = mediaSequence + segments.size
            segments += HlsSegment(
                uri = resolvedUri,
                durationSec = duration,
                sequence = sequence,
                byteRange = byteRange,
                key = currentKey,
                map = currentMap,
                discontinuity = pendingDiscontinuity,
            )
            totalDurationSec += duration
            pendingDuration = null
            pendingByteRangeSpec = null
            pendingDiscontinuity = false
        }

        fun toMediaPlaylist(): HlsPlaylist.Media = HlsPlaylist.Media(
            segments = segments,
            isVod = isVod,
            targetDurationSec = targetDurationSec,
            mediaSequence = mediaSequence,
            totalDurationSec = totalDurationSec,
            hasUnsupportedEncryption = hasUnsupportedEncryption,
            hasFmp4 = hasFmp4,
            unsupportedEncryptionMethod = unsupportedEncryptionMethod,
        )
    }

    private fun isFmp4SegmentUri(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return FMP4_EXTENSIONS.any { path.endsWith(it) }
    }

    private fun stripBom(text: String): String =
        if (text.startsWith('\uFEFF')) text.substring(1) else text

    private fun fallbackResolveUrl(baseUrl: String, reference: String): String {
        val withoutFragment = baseUrl.substringBefore('#').substringBefore('?')
        val scheme = withoutFragment.substringBefore("://", "")
        val authorityAndPath = withoutFragment.substringAfter("://", "")
        val authority = authorityAndPath.substringBefore('/')
        return when {
            reference.startsWith("//") && scheme.isNotEmpty() -> "$scheme:$reference"
            reference.startsWith('/') && scheme.isNotEmpty() && authority.isNotEmpty() ->
                "$scheme://$authority$reference"
            else -> {
                val baseDir = withoutFragment.substringBeforeLast('/')
                "$baseDir/$reference"
            }
        }
    }
}
