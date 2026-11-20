package dev.gyro.engine.config

import android.content.Context
import dev.gyro.engine.trace.EngineLog
import java.io.File

/**
 * Installs the CA bundle mpv verifies TLS against.
 *
 * The native build uses curl with mbedtls, and mbedtls ships no default trust store: with no
 * `tls-ca-file` every https load fails the handshake with "SSL peer certificate ... was not OK"
 * before a single byte of media is read. Android's system store cannot be used either, because it
 * is a directory of hashed certificates rather than the single PEM file the option expects, so the
 * bundle travels with the app (assets/cacert.pem, the same one mpv-android ships) and is copied to
 * app storage on first use.
 */
internal object TlsCaBundle {

    private const val TAG = "TlsCaBundle"

    private const val ASSET_NAME = "cacert.pem"
    private const val INSTALLED_NAME = "cacert.pem"

    /**
     * Returns the absolute path of the installed bundle, copying it out of assets when it is
     * missing or a different size than the packaged one. Null when the bundle cannot be installed,
     * which degrades to mpv's own (failing) defaults instead of crashing playback.
     */
    fun ensureInstalled(context: Context): String? = runCatching {
        val target = File(context.filesDir, INSTALLED_NAME)
        val packagedSize = context.assets.open(ASSET_NAME).use { it.available().toLong() }
        if (target.isFile && target.length() == packagedSize) {
            return target.absolutePath
        }
        context.assets.open(ASSET_NAME).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        EngineLog.i(TAG, "installed CA bundle (${target.length()} bytes)")
        target.absolutePath
    }.getOrElse { throwable ->
        EngineLog.w(TAG, "cannot install the CA bundle, https will fail to verify", throwable)
        null
    }
}
