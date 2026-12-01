package dev.gyro.engine.config

import android.os.Build
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.media.VideoDecodeCapability

/**
 * Why a load ended up on the decoder it did.
 *
 * Recorded next to every decision so the reported decoder is never guessed from the value: `no`
 * coming from the user's own settings and `no` forced by the codec table mean different things to
 * the recovery policy, and to whoever reads the log.
 */
enum class HwdecReason {
    /** Hardware decoding already wedged the core on this build of this device. */
    DEVICE_WEDGED,

    /** No hardware decoder in the platform table claims this container's codecs at this size. */
    NO_HARDWARE_CLAIM,

    /** The configured default (including its zero-copy fallback). */
    CONFIGURED,
}

/**
 * The decoder one load must run with, plus why.
 *
 * [needsPerFileOption] is the only thing callers should branch on: a decision that only restates
 * the engine-wide configuration must not be pushed as a per-file `loadfile` option, or it would
 * pin the decoder for that file and outlive the reason it was made.
 */
data class HwdecDecision(
    val value: String,
    val reason: HwdecReason,
) {
    val needsPerFileOption: Boolean get() = reason == HwdecReason.NO_HARDWARE_CLAIM
}

/**
 * Read-only facts about what this device can decode.
 *
 * Kept behind an interface so the resolution rules stay testable off-device and so nothing else in
 * the engine grows a second copy of the codec-table query.
 */
interface DeviceDecoderFacts {

    /** Build fingerprint, used to scope a remembered wedge to one build. */
    val fingerprint: String?

    fun capability(mime: String?, width: Int, height: Int): VideoDecodeCapability.Verdict
}

/** Facts of the device the process is actually running on. */
class PlatformDeviceDecoderFacts(
    private val capability: VideoDecodeCapability = VideoDecodeCapability(),
    private val fingerprintProvider: () -> String? = { Build.FINGERPRINT },
) : DeviceDecoderFacts {

    override val fingerprint: String? get() = fingerprintProvider()

    override fun capability(mime: String?, width: Int, height: Int): VideoDecodeCapability.Verdict =
        // The table query is a binder round trip that vendor codecs are known to fail; a probe
        // must never be able to break a load, so "no opinion" is the answer for any surprise.
        runCatching { capability.verdict(mime, width, height) }
            .getOrDefault(VideoDecodeCapability.Verdict.UNKNOWN)
}

/**
 * The single place that answers "which decoder does this run ask for".
 *
 * Device capability, the remembered wedge and the user's configured default all meet here, so
 * neither the option configurator nor the load coordinator has to piece them together. The engine
 * owns this resolution; what to do *after* a decoder fails is the session layer's call.
 */
class DecoderResolver(
    private val facts: DeviceDecoderFacts = PlatformDeviceDecoderFacts(),
) {

    /**
     * The decoder the engine-wide `hwdec` option should carry.
     *
     * A wedge recorded for this exact build wins over the configured value: there is no in-process
     * recovery from it (see docs/playback_wedge_recovery.md), so the restarted process must not
     * walk into the same decoder again.
     */
    fun forConfiguration(settings: UserSettings, zeroCopySafe: Boolean): HwdecDecision {
        val wedgedHere = settings.hardwareDecodeWedgedOn.isNotBlank() &&
            settings.hardwareDecodeWedgedOn == facts.fingerprint
        if (wedgedHere) return HwdecDecision(HWDEC_SOFTWARE, HwdecReason.DEVICE_WEDGED)

        return HwdecDecision(
            value = HwdecValues.forPersisted(settings.defaultHwdec, zeroCopySafe),
            reason = HwdecReason.CONFIGURED,
        )
    }

    /**
     * Narrows [configured] down to what this particular source can actually run on.
     *
     * There is no "the user pinned it" branch: the GUI settings layer is applied last and always
     * overwrites an `hwdec` written in mpv.conf, so such a value can never be what the engine runs
     * with. Pretending otherwise only created a fact nobody could observe.
     *
     * @param mime container MIME reported by the provider (or inferred from the extension)
     */
    fun forLoad(
        configured: HwdecDecision,
        mime: String?,
        width: Int,
        height: Int,
    ): HwdecDecision {
        if (facts.capability(mime, width, height) != VideoDecodeCapability.Verdict.NO_HARDWARE) {
            return configured
        }
        return HwdecDecision(HWDEC_SOFTWARE, HwdecReason.NO_HARDWARE_CLAIM)
    }
}
