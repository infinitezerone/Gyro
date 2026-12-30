package dev.gyro.engine

import android.content.Context
import android.graphics.Bitmap
import android.view.Surface
import dev.gyro.engine.trace.EngineLog

/**
 * Native JNI bridge to `libgyro_engine.so`.
 *
 * All rendering loops and frame synchronization are sunk completely into Rust:
 * - [attachSurface]: passes ANativeWindow to native render thread (EGLContext is persistent)
 * - [detachSurface]: signals native render thread to swap to EGL_NO_SURFACE without destroying EGLContext
 * - Native callbacks publish typed [events] to independent domain subscribers.
 */
internal object GyroNative {
    private const val TAG = "GyroNative"

    init {
        try {
            System.loadLibrary("gyro_engine")
        } catch (e: UnsatisfiedLinkError) {
            EngineLog.w(TAG, "Native library gyro_engine not loaded: ${e.message}")
        }
    }

    @Volatile
    private var librariesPreloaded = false

    /**
     * Statelessly maps native shared libraries (`libgyro_engine.so` via `init` and `libmpv.so`)
     * into process memory without creating or initializing an mpv context.
     */
    fun preload() {
        if (librariesPreloaded) return
        librariesPreloaded = true
        try {
            System.loadLibrary("mpv")
        } catch (e: UnsatisfiedLinkError) {
            EngineLog.d(TAG, "Native library mpv preload skipped: ${e.message}")
        }
    }

    private val eventPipeline = MpvEventPipeline()
    val events = eventPipeline.events

    val currentEpoch: Long get() = eventPipeline.currentEpoch

    fun nextEpoch(): Long {
        val next = try {
            nativeNextEpoch()
        } catch (e: UnsatisfiedLinkError) {
            EngineLog.d(TAG, "Native nextEpoch unavailable (${e.message}), using Kotlin counter")
            eventPipeline.nextEpoch()
        }
        eventPipeline.updateEpoch(next)
        return next
    }

    private external fun nativeNextEpoch(): Long
    private external fun nativeCurrentEpoch(): Long

    // ---------- JNI Native Methods ----------

    external fun create(appctx: Context)
    external fun init()
    external fun destroy()

    external fun attachSurface(surface: Surface)
    external fun detachSurface()
    external fun redraw()
    external fun rebuildSurface()
    external fun setRenderBackend(backend: Int)
    external fun getActiveRenderBackend(): Int
    external fun isRenderContextReady(): Boolean
    external fun getRenderBackendFailure(): Int

    /** One packed read of every render-backend fact; layout documented in Rust `jni.rs`. */
    external fun getRenderBackendSnapshot(): Long
    external fun captureFrameIntoBitmap(bitmap: Bitmap, includeSubtitles: Boolean): Boolean
    external fun setContentTransform(matrix: FloatArray, isIdentity: Boolean)
    external fun setAmbientMode(enabled: Boolean)

    external fun command(cmd: Array<out String>)
    external fun setOptionString(name: String, value: String): Int

    /**
     * EGL window-surface colours-space support, as a bitmask: bit 0 BT.2020/PQ, bit 1 BT.2020/HLG.
     * `-1` means the render thread has not probed yet.
     */
    external fun hdrColorSpaceSupport(): Int

    private external fun getPropertyLong(name: String): Long
    private external fun getPropertyDouble(name: String): Double
    private external fun getPropertyBoolean(name: String): Byte
    external fun getPropertyString(name: String): String?

    fun getLong(name: String): Long? = normalizeLong(getPropertyLong(name))
    fun getDouble(name: String): Double? = normalizeDouble(getPropertyDouble(name))
    fun getBoolean(name: String): Boolean? = normalizeBoolean(getPropertyBoolean(name))

    external fun setPropertyLong(name: String, value: Long)
    external fun setPropertyDouble(name: String, value: Double)
    external fun setPropertyBoolean(name: String, value: Boolean)
    external fun setPropertyString(name: String, value: String)

    external fun observeProperty(name: String, format: Int)
    external fun unobserveProperty(name: String)

    // ---------- Driver Probe Diagnostics ----------
    external fun isZeroCopySafe(): Boolean
    external fun getGpuRenderer(): String

    // ---------- Demuxer Audio Packet Tap (AI Subtitles) ----------
    external fun isMpvAudioTapAvailable(): Boolean
    external fun openMpvAudioTap(startMs: Long): Long
    external fun readMpvAudioTap(handle: Long, maxSamples: Int): ByteArray?
    external fun cancelMpvAudioTap(handle: Long)
    external fun closeMpvAudioTap(handle: Long)

    // ---------- Native FFmpeg Thumbnail Frame Extraction ----------
    external fun extractVideoFrameRgba(
        path: String,
        maxWidth: Int,
        maxHeight: Int
    ): ByteArray?

    external fun extractVideoFrameAtRgba(
        path: String,
        timeMs: Long,
        maxWidth: Int,
        maxHeight: Int
    ): ByteArray?

    external fun releaseVideoFrameExtractor()

    // ---------- Native FFmpeg Text Subtitle Track Extraction ----------
    /** Extracts the [subtitleOrdinal]-th text subtitle stream (0-based, -1 = first) to an SRT file. */
    external fun extractSubtitleTrackToSrt(inputPath: String, subtitleOrdinal: Int, outSrtPath: String): Int

    /** Lists embedded text subtitle streams as TSV lines (`ordinal\tcodec\tlang\ttitle`), or null on error. */
    external fun listTextSubtitleTracks(inputPath: String): String?

    // ---------- Diagnostic Log Ring Buffer ----------
    external fun getNativeLogs(): String
    external fun clearNativeLogs()
    external fun setNativeLogLevel(level: String)

    // ---------- Native Callback Dispatchers (Called from Rust) ----------

    @JvmStatic
    @JvmOverloads
    fun onEvent(eventId: Int, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.Lifecycle(eventId, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onEndFile(reason: Int, error: Int = 0, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.EndFile(reason = reason, epoch = epoch, error = error))
    }

    @JvmStatic
    @JvmOverloads
    fun onPropertyNone(name: String, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.PropertyChanged(name, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onPropertyLong(name: String, value: Long, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.LongProperty(name, value, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onPropertyDouble(name: String, value: Double, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.DoubleProperty(name, value, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onPropertyFlag(name: String, value: Boolean, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.FlagProperty(name, value, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onPropertyString(name: String, value: String, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.StringProperty(name, value, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onMissingSubtitleFont(fontFamily: String, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.MissingSubtitleFont(fontFamily, epoch))
    }

    @JvmStatic
    @JvmOverloads
    fun onStreamError(detail: String, epoch: Long = 0L) {
        eventPipeline.publish(MpvEvent.StreamError(detail, epoch))
    }
}

/**
 * Translates the sentinel values the native bridge returns when a property read fails.
 *
 * Rust cannot throw across the JNI boundary, so each getter encodes failure in its own return
 * value: [Long.MIN_VALUE] for INT64, NaN for DOUBLE, and `2` for FLAG (a `jboolean` is only ever
 * 0 or 1, so any other value means "unknown"). These three functions are the single translation
 * point from that convention to Kotlin nullable types, so a new sentinel only has to be taught
 * once and every call site inherits it.
 *
 * The boolean case matches exhaustively instead of testing `!= 2` on purpose: an unexpected value
 * has to read as "unknown", never as `true`.
 */
internal fun normalizeLong(raw: Long): Long? = raw.takeUnless { it == Long.MIN_VALUE }

internal fun normalizeDouble(raw: Double): Double? = raw.takeUnless { it.isNaN() }

internal fun normalizeBoolean(raw: Byte): Boolean? =
    when (raw.toInt()) {
        0 -> false
        1 -> true
        else -> null
    }
