package dev.gyro.engine.config

import dev.gyro.core.model.HWDEC_HARDWARE
import dev.gyro.core.model.HWDEC_HARDWARE_COPY
import dev.gyro.core.model.HWDEC_SOFTWARE
import dev.gyro.core.model.HwdecMode

/**
 * Single source of truth for the `hwdec` value handed to mpv.
 *
 * The pre-init option write and every runtime switch must resolve identically: the direct decoder
 * is only offered when the EGL probe reports zero-copy as safe, so a device without
 * `GL_OES_EGL_image_external` never starts on a path that mpv would reject per file.
 *
 * The probe only runs once a render context exists, so the first session may still guess
 * direct-first (mpv's own `hwdec` list then falls back to copy); every later session reads the
 * probed result. Keeping both call sites on this function is what makes the two values agree.
 */
internal object HwdecValues {

    fun forMode(mode: HwdecMode, zeroCopySafe: Boolean): String = when (mode) {
        HwdecMode.HARDWARE_DIRECT ->
            if (zeroCopySafe) "$HWDEC_HARDWARE,$HWDEC_HARDWARE_COPY" else HWDEC_HARDWARE_COPY
        HwdecMode.HARDWARE_COPY -> HWDEC_HARDWARE_COPY
        HwdecMode.SOFTWARE -> HWDEC_SOFTWARE
    }

    /**
     * The value for this specific device.
     *
     * Hardware decoding that wedges the core once leaves no room for a second attempt in this
     * process, so a build that has already done it gets software decoding until the fingerprint
     * changes (a new ROM may well carry a fixed decoder).
     */
    fun forDevice(
        persisted: String,
        zeroCopySafe: Boolean,
        wedgedOn: String,
        fingerprint: String?,
    ): String {
        val wedgedHere = wedgedOn.isNotBlank() && wedgedOn == fingerprint
        return forPersisted(if (wedgedHere) HWDEC_SOFTWARE else persisted, zeroCopySafe)
    }

    /** Resolves the persisted settings value; explicit non-default choices pass through. */
    fun forPersisted(persisted: String, zeroCopySafe: Boolean): String {
        val value = persisted.trim()
        if (value.isEmpty() || value == HWDEC_HARDWARE) {
            return if (zeroCopySafe) "$HWDEC_HARDWARE,$HWDEC_HARDWARE_COPY" else HWDEC_HARDWARE_COPY
        }
        return value
    }
}
