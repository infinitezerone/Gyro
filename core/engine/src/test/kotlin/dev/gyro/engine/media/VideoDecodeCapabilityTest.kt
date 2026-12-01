package dev.gyro.engine.media

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoDecodeCapabilityTest {

    private fun capability(vararg codecs: VideoDecodeCapability.Codec) =
        VideoDecodeCapability { codecs.toList() }

    private fun hardware(
        mime: String = "video/avc",
        maxWidth: Int = 3840,
        maxHeight: Int = 2160,
        alignment: Int = 1,
    ) = VideoDecodeCapability.Codec("c2.vendor.avc", mime, hardware = true) { w, h ->
        w <= maxWidth && h <= maxHeight && w % alignment == 0 && h % alignment == 0
    }

    private fun software(mime: String = "video/avc") =
        VideoDecodeCapability.Codec("c2.android.avc.decoder", mime, hardware = false) { w, h ->
            w <= 1920 && h <= 1080
        }

    @Test
    fun `no information means no gating`() {
        val cap = capability(hardware())
        // Without a MIME or a size, guessing would disable hardware decode for every unknown source.
        assertEquals(VideoDecodeCapability.Verdict.UNKNOWN, cap.verdict(null, 1920, 1080))
        assertEquals(VideoDecodeCapability.Verdict.UNKNOWN, cap.verdict("", 1920, 1080))
        assertEquals(VideoDecodeCapability.Verdict.UNKNOWN, cap.verdict("audio/mp4", 0, 0))
    }

    @Test
    fun `an audio only device falls back instead of trying hardware`() {
        // The case this exists for: only the vendor's software decoder knows the MIME.
        assertEquals(
            VideoDecodeCapability.Verdict.NO_HARDWARE,
            capability(software()).verdict("video/avc", 1920, 1080),
        )
        // An empty table means the query told us nothing, which is not the same as "no hardware".
        assertEquals(
            VideoDecodeCapability.Verdict.UNKNOWN,
            capability().verdict("video/avc", 1920, 1080),
        )
    }

    @Test
    fun `a hardware decoder within its size limit keeps the configured mode`() {
        assertEquals(
            VideoDecodeCapability.Verdict.CLAIMED,
            capability(software(), hardware()).verdict("video/avc", 1920, 1080),
        )
    }

    @Test
    fun `a decoder that claims the codec but not the size is not usable`() {
        // Alignment is the case a max-width comparison misses: 1080 wide is smaller than 3840 but a
        // codec requiring multiples of 64 cannot take it.
        assertEquals(
            VideoDecodeCapability.Verdict.NO_HARDWARE,
            capability(hardware(maxWidth = 3840, maxHeight = 2160, alignment = 64))
                .verdict("video/avc", 1080, 720),
        )
    }

    @Test
    fun `a resolution past every hardware limit falls back`() {
        assertEquals(
            VideoDecodeCapability.Verdict.NO_HARDWARE,
            capability(hardware(maxWidth = 1920, maxHeight = 1080)).verdict("video/avc", 3840, 2160),
        )
    }

    @Test
    fun `a container mime is matched through the codecs it can carry`() {
        // What a phone actually passes in: the provider reports the container, not the codec.
        assertEquals(
            VideoDecodeCapability.Verdict.CLAIMED,
            capability(hardware(mime = "video/avc")).verdict("video/mp4", 1280, 720),
        )
        // No hardware decoder for anything an mp4 can hold: this is the emulator's shape.
        assertEquals(
            VideoDecodeCapability.Verdict.NO_HARDWARE,
            capability(software(mime = "video/avc"), software(mime = "video/hevc"))
                .verdict("video/mp4", 1280, 720),
        )
        // A container nobody has heard of is not evidence against the device.
        assertEquals(
            VideoDecodeCapability.Verdict.UNKNOWN,
            capability(hardware(mime = "video/avc")).verdict("video/x-unknown", 1280, 720),
        )
    }

    @Test
    fun `a codec for another mime is not a candidate`() {
        assertEquals(
            VideoDecodeCapability.Verdict.NO_HARDWARE,
            capability(hardware(mime = "video/hevc")).verdict("video/avc", 1920, 1080),
        )
        assertEquals(
            VideoDecodeCapability.Verdict.CLAIMED,
            capability(hardware(mime = "video/hevc")).verdict("video/hevc", 1920, 1080),
        )
    }

    @Test
    fun `a known mime with unknown size trusts the table`() {
        // Scan metadata often lacks dimensions; that alone must not disable hardware decoding.
        assertEquals(
            VideoDecodeCapability.Verdict.CLAIMED,
            capability(hardware()).verdict("video/avc", 0, 0),
        )
    }
}
