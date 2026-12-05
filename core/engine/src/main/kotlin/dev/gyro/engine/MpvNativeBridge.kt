package dev.gyro.engine

import android.content.Context
import android.view.Surface
import dev.gyro.engine.video.HdrColorSpaceSupport
import kotlinx.coroutines.flow.SharedFlow

/**
 * Abstraction bridge over libmpv native operations, decoupling [GyroPlayerEngine]
 * from static JNI invocation ([GyroNative]) for complete JVM unit testability.
 */
interface MpvNativeBridge {

    val events: SharedFlow<MpvEvent>

    // ---------- Lifecycle Operations ----------

    /**
     * Statelessly preloads native shared libraries (`libgyro_engine.so`, `libmpv.so`) without
     * allocating an mpv context or starting threads.
     */
    fun preloadLibraries() {}

    /**
     * Creates and initializes the underlying mpv instance context.
     *
     * No default for [appctx]: a silent null would only surface as a runtime failure inside
     * [RealMpvNativeBridge], invisible to the compiler. Call sites without a context
     * (headless tests against fakes) pass null explicitly.
     */
    fun create(appctx: Context?)

    /**
     * Initializes the mpv core after setting pre-init options.
     */
    fun init()

    /**
     * Terminates and frees the mpv instance.
     */
    fun destroy()

    // ---------- Epoch Generational Gating ----------

    /**
     * Advances and returns the monotonically increasing epoch generation ID.
     */
    fun nextEpoch(): Long = 0L

    /**
     * Returns the current epoch generation ID.
     */
    fun currentEpoch(): Long = 0L

    // ---------- Surface Rendering Operations ----------

    /**
     * Attaches an Android [Surface] for GPU rendering via ANativeWindow.
     */
    fun attachSurface(surface: Surface)

    /**
     * Detaches the active [Surface], switching to headless rendering.
     */
    fun detachSurface()

    /**
     * Forces immediate redraw of the current frame on the active surface.
     */
    fun redraw()

    /**
     * Recreates the EGL window surface on the current window.
     *
     * The surface colourspace (SDR vs BT.2020/PQ) is fixed when the surface is created, so the
     * view calls this after it changed the window's buffer format for HDR output. No-op when
     * nothing is attached.
     */
    fun rebuildSurface() {}

    /**
     * Window-surface colours spaces the EGL implementation can create.
     *
     * `Unknown` until the render thread probes, which keeps a missed probe from taking HDR away;
     * only a definitive `false` is treated as "this path is unavailable".
     */
    fun hdrColorSpaceSupport(): HdrColorSpaceSupport = HdrColorSpaceSupport.Unknown

    // ---------- Commands and Options ----------

    /**
     * Dispatches an mpv command array (e.g. `["loadfile", url, "replace"]`, `["seek", sec, "absolute"]`).
     */
    fun command(cmd: Array<out String>)

    /**
     * Dispatches an mpv command synchronously and waits for completion.
     * Used by callers that observe side effects on disk (e.g. `screenshot-to-file`).
     */
    fun commandSync(cmd: Array<out String>): Boolean {
        command(cmd)
        return true
    }

    /**
     * Captures the current rendered video frame into [bitmap] (`ARGB_8888`) via an offscreen FBO,
     * optionally excluding subtitles and OSD when [includeSubtitles] is `false`.
     */
    fun captureFrameIntoBitmap(bitmap: android.graphics.Bitmap, includeSubtitles: Boolean): Boolean = false

    /**
     * Executes [cmd] only if the native epoch still matches [expectedEpoch] when dispatched.
     */
    fun commandIfEpoch(expectedEpoch: Long, cmd: Array<out String>) {
        if (currentEpoch() == expectedEpoch) command(cmd)
    }

    /**
     * Sets an mpv configuration option string prior to [init].
     * @return 0 on success, negative error code on failure.
     */
    fun setOptionString(name: String, value: String): Int

    // ---------- Property Queries ----------

    /**
     * Queries an mpv property as [String], or null if unset or error.
     */
    fun getPropertyString(name: String): String?

    /**
     * Queries an mpv property as [Long] (INT64), or null if unset or error.
     */
    fun getPropertyLong(name: String): Long?

    /**
     * Queries an mpv property as [Double], or null if unset or error.
     */
    fun getPropertyDouble(name: String): Double?

    /**
     * Queries an mpv property as [Boolean] (FLAG), or null if unset or error.
     */
    fun getPropertyBoolean(name: String): Boolean?

    // Convenience aliases matching historical GyroNative query names:
    fun getLong(name: String): Long? = getPropertyLong(name)
    fun getDouble(name: String): Double? = getPropertyDouble(name)
    fun getBoolean(name: String): Boolean? = getPropertyBoolean(name)

    // ---------- Property Mutations ----------

    /**
     * Sets an mpv property as [String].
     */
    fun setPropertyString(name: String, value: String)

    /**
     * Sets an mpv property as [Long] (INT64).
     */
    fun setPropertyLong(name: String, value: Long)

    /**
     * Sets an mpv property as [Double].
     */
    fun setPropertyDouble(name: String, value: Double)

    /**
     * Sets an mpv property as [Boolean] (FLAG).
     */
    fun setPropertyBoolean(name: String, value: Boolean)

    // ---------- Observation ----------

    /**
     * Registers observation for an mpv property with the specified format code.
     */
    fun observeProperty(name: String, format: Int)

    // ---------- Driver Probe Diagnostics ----------

    /**
     * Returns true if zero-copy hardware decoding (direct ANativeWindow Surface) is safe on current GPU.
     */
    fun isZeroCopySafe(): Boolean

    /**
     * Returns GPU renderer description string from GL driver probe.
     */
    fun getGpuRenderer(): String

    /**
     * Switches the requested libmpv vo_libmpv backend (`0 = gpu`, `1 = gpu-next`).
     */
    fun setRenderBackend(backendCode: Int) {}

    /**
     * Returns the currently active native vo_libmpv backend (`0 = gpu`, `1 = gpu-next`).
     */
    fun getActiveRenderBackend(): Int = 0

    /**
     * `mpv_render_context` 是否已建成。mpv 的 render API 要求 vo 初始化时 context 已存在：
     * attach 是异步的，`gpu-next` 建 context 要 20+ms，loadfile 必须等它。
     */
    fun isRenderContextReady(): Boolean = false

    /**
     * Returns the mpv error code of the last attempt to create the configured backend's render
     * context; `0` means it succeeded (or nothing failed).
     */
    fun getRenderBackendFailure(): Int = 0

    /**
     * Returns the config value the last render-context creation attempt used (`0 = gpu`,
     * `1 = gpu-next`, `3 = auto`, `2 = never attempted`).
     *
     * Paired with [getRenderBackendFailure]: read the failure first, then this one, so the two
     * values describe the same attempt (native writes this field before the error code).
     */
    fun getAttemptedRenderBackend(): Int = 2
    fun isRenderBackendFallback(): Boolean = false

    /**
     * One consistent read of every render-backend fact.
     *
     * These six values are six sides of one fact and used to be read through five separate calls.
     * The reader had to rely on a write order to avoid stitching a half-new snapshot; the native
     * side now publishes them under one lock, so a single call is enough.
     */
    fun getRenderBackendFacts(): RenderBackendFacts = RenderBackendFacts()

    /**
     * Checks whether the native mpv core can still answer a lightweight property read within
     * [timeoutMs]. Returns false when mpv's dispatch lock is wedged (e.g. a stuck MediaCodec).
     */
    fun probeCoreResponsive(timeoutMs: Long): Boolean = true

    // ---------- Format & Event Constants ----------

    object Format {
        const val NONE: Int = 0
        const val STRING: Int = 1
        const val FLAG: Int = 3
        const val INT64: Int = 4
        const val DOUBLE: Int = 5
    }

    object Event {
        const val SHUTDOWN: Int = 1
        const val END_FILE: Int = 7
        const val FILE_LOADED: Int = 8
        const val TRACKS_CHANGED: Int = 10
        const val PLAYBACK_RESTART: Int = 21
        const val PROPERTY_CHANGE: Int = 22

        /**
         * Emitted from the render thread once the first frame of a newly loaded file has
         * been presented. The surface keeps the previous file's last buffer until then, so
         * this is what lets the UI drop the cover over it.
         */
        const val FIRST_FRAME: Int = 1002

        /**
         * Emitted from the render thread right after `mpv_render_context` is created, carrying the
         * backend that actually got created (`getActiveRenderBackend`) and whether `gpu-next`
         * turned out to be unavailable.
         */
        const val RENDER_BACKEND: Int = 1003
    }

    object EndReason {
        const val EOF: Int = 0
        const val STOP: Int = 2
        const val QUIT: Int = 3
        const val ERROR: Int = 4
        const val REDIRECT: Int = 5
    }
}

/**
 * Native 渲染后端事实的一次性快照（`0 = gpu`、`1 = gpu-next`、`2 = 从未尝试`）。
 *
 * 与 domain 层的 `RenderBackendState` 分开命名：这一层只搬运 native 说了什么，不做任何
 * "回退算不算失败"之类的判断。
 */
data class RenderBackendFacts(
    val desired: Int = 0,
    val active: Int = 0,
    val attempted: Int = 2,
    val errorCode: Int = 0,
    val fellBack: Boolean = false,
    val contextReady: Boolean = false,
)
