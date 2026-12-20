package dev.gyro.engine.media

import android.content.ContentResolver
import android.media.MediaCodecList
import android.net.Uri
import android.webkit.MimeTypeMap

/**
 * Asks the platform whether *any* hardware decoder claims it can handle this format.
 *
 * This is the standard first line of defence (the same idea as Media3's `MediaCodecSelector`):
 * decide from the codec tables, before handing the file to mpv, instead of discovering afterwards
 * that the chosen decoder cannot do the job. It catches the common case — a profile, level or
 * resolution that no hardware codec supports — without opening the file or touching mpv.
 *
 * It deliberately does **not** claim to catch a decoder that says "supported" and then fails
 * during playback; frame-level fallback is delegated to mpv's `hwdec-software-fallback`, and
 * manual software retry remains available on the player error card.
 */
class VideoDecodeCapability(
    private val codecs: () -> List<Codec> = ::platformCodecs,
) {

    /**
     * One decoder as the platform describes it, flattened so the decision is testable off-device.
     *
     * [supportsSize] is a predicate rather than a maximum pair on purpose: a codec table entry is a
     * range with alignment requirements, and a 4096x2160 decoder may still refuse a width that is
     * not a multiple of 64. Asking the platform's own answer is the only way to know.
     */
    class Codec(
        val name: String,
        val mime: String,
        val hardware: Boolean,
        val supportsSize: (width: Int, height: Int) -> Boolean = { _, _ -> true },
    )

    private companion object {
        /** MIME types that name a codec rather than a container, so the table can be queried. */
        val CODEC_MIMES = setOf(
            "video/avc", "video/hevc", "video/mp4v-es", "video/mpeg2", "video/vp8", "video/vp9",
            "video/av1", "video/av01", "video/dolby-vision", "video/3gpp",
        )

        /**
         * Which codecs each container can carry.
         *
         * Deliberately short: a container missing from this table yields UNKNOWN and leaves the
         * configured decoder alone, which is always safer than a large table of guesses. The verdict
         * is NO_HARDWARE only when *every* codec a container might hold lacks one, so an unusual file
         * never costs a device its hardware decoder.
         */
        val CODECS_BY_CONTAINER = mapOf(
            "video/mp4" to listOf("video/avc", "video/hevc", "video/av1", "video/mp4v-es"),
            "video/quicktime" to listOf("video/avc", "video/hevc"),
            "video/x-matroska" to listOf("video/avc", "video/hevc", "video/vp9", "video/av1"),
            "video/webm" to listOf("video/vp8", "video/vp9", "video/av1"),
            "video/x-flv" to listOf("video/avc"),
            "video/mp2t" to listOf("video/avc", "video/hevc", "video/mpeg2"),
            "video/x-msvideo" to listOf("video/mp4v-es", "video/mpeg2"),
            "video/mpeg" to listOf("video/mpeg2", "video/mp4v-es"),
            "video/3gpp" to listOf("video/avc", "video/mp4v-es"),
        )
    }

    enum class Verdict {
        /** At least one hardware decoder claims support; leave the configured mode alone. */
        CLAIMED,

        /** Codecs exist for this MIME but none is hardware, or none can take this size. */
        NO_HARDWARE,

        /** Not enough information (no MIME, no size): never gate on a guess. */
        UNKNOWN,
    }

    fun verdict(mime: String?, width: Int, height: Int): Verdict {
        val normalized = mime?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty() || !normalized.startsWith("video/")) return Verdict.UNKNOWN

        // The provider answers with the *container* MIME ("video/mp4"), while the codec table is
        // keyed by the *codec* MIME ("video/avc"). Matching those directly finds nothing on any
        // device, which is how a real phone got software decoding forced onto it.
        val table = codecs()
        if (table.isEmpty()) return Verdict.UNKNOWN

        // Either a known container, or a MIME that names a codec directly. Anything else holds an
        // unknown codec, and forming an opinion about the device from that would be guessing.
        val codecMimes = CODECS_BY_CONTAINER[normalized]
            ?: if (normalized in CODEC_MIMES) listOf(normalized) else null
            ?: return Verdict.UNKNOWN

        val candidates = table.filter { codec -> codecMimes.any { it.equals(codec.mime, ignoreCase = true) } }
        // A populated table with nothing for these codecs is real evidence: this device has no
        // decoder for the codecs the file can carry.
        if (candidates.isEmpty()) return Verdict.NO_HARDWARE

        val hardware = candidates.filter { it.hardware }
        if (hardware.isEmpty()) return Verdict.NO_HARDWARE

        // Without a known size, any hardware codec for these codecs is good enough: guessing "too
        // big" from a zero would disable hardware decoding for every load lacking scan metadata.
        if (width <= 0 || height <= 0) return Verdict.CLAIMED
        return if (hardware.any { codec ->
                runCatching { codec.supportsSize(width, height) }.getOrDefault(false)
            }
        ) {
            Verdict.CLAIMED
        } else {
            Verdict.NO_HARDWARE
        }
    }
}

/**
 * Snapshot of the platform's decoder table, restricted to decoders that report a size limit for a
 * video MIME. A decoder that throws from `getCapabilitiesForType` is skipped rather than failing the
 * whole query: vendor codecs do throw on MIME types they only partially declare.
 */
private fun platformCodecs(): List<VideoDecodeCapability.Codec> {
    // The codec table cannot change while the process lives, and enumerating it costs a binder
    // round-trip per codec. Built once, shared by every load.
    cachedPlatformCodecs?.let { return it }
    return buildPlatformCodecs().also { cachedPlatformCodecs = it }
}

private var cachedPlatformCodecs: List<VideoDecodeCapability.Codec>? = null

private fun buildPlatformCodecs(): List<VideoDecodeCapability.Codec> {
    val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    val result = ArrayList<VideoDecodeCapability.Codec>()
    for (info in list.codecInfos) {
        if (info.isEncoder) continue
        val types = runCatching { info.supportedTypes }.getOrNull().orEmpty()
        for (mime in types) {
            if (!mime.startsWith("video/", ignoreCase = true)) continue
            val video = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
                ?: continue
            result += VideoDecodeCapability.Codec(
                name = info.name,
                mime = mime,
                hardware = runCatching { info.isHardwareAccelerated }.getOrDefault(false),
                // The platform's own verdict covers range limits and alignment; a codec that only
                // claims the MIME but cannot take this size is not usable for this file.
                supportsSize = { width, height ->
                    runCatching { video.isSizeSupported(width, height) }.getOrDefault(false)
                },
            )
        }
    }
    return result
}

/** MIME for a source: what the provider declares, else what the extension implies. Both are cheap. */
fun resolveVideoMimeType(
    uri: Uri?,
    resolver: ContentResolver?,
): String? {
    if (uri == null) return null
    val fromProvider = resolver?.let { runCatching { it.getType(uri) }.getOrNull() }
    if (!fromProvider.isNullOrBlank()) return fromProvider
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
    if (extension.isEmpty()) return null
    // Null in plain JVM tests and on any platform without webkit: absence is information, not a bug.
    return runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(extension) }.getOrNull()
}
