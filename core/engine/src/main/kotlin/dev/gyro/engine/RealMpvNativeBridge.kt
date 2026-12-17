package dev.gyro.engine

import android.content.Context
import android.graphics.Bitmap
import android.view.Surface
import dev.gyro.engine.trace.MpvCallTrace
import dev.gyro.engine.video.HdrColorSpaceSupport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Bit 0 / bit 1 of the native EGL colours-space probe result. */
private const val PQ_COLORSPACE_BIT = 1
private const val HLG_COLORSPACE_BIT = 2

open class RealMpvNativeBridge : MpvNativeBridge {

    init {
        MpvCallTrace.epochProvider = { GyroNative.currentEpoch }
    }

    companion object : RealMpvNativeBridge()

    private val writeQueue by lazy { SerialTaskQueue("MpvWrite") }

    /** Only set once `mpv_initialize()` returned; before that options must be written inline. */
    @Volatile
    private var mpvInitialized = false

    /**
     * Runs a mutating call on the single write queue once mpv is initialized.
     *
     * Writes issued before `init()` are option setup and have to land synchronously, in order, on
     * the caller. Afterwards every write is queued so no delivery thread can be parked inside mpv;
     * the queue keeps FIFO order, and a call made by the queue itself runs inline.
     */
    private fun deferWrite(block: () -> Unit) {
        if (!mpvInitialized || writeQueue.isWorkerThread) block() else writeQueue.execute(block)
    }

    override val events
        get() = GyroNative.events

    override fun preloadLibraries() {
        GyroNative.preload()
    }

    override fun create(appctx: Context?) {
        requireNotNull(appctx) { "Context is required to initialize native mpv instance" }
        MpvCallTrace.enableIfDebuggable(appctx)
        MpvCallTrace.write("create", null, null) { GyroNative.create(appctx) }
    }

    override fun init() {
        MpvCallTrace.write("init", null, null) { GyroNative.init() }
        mpvInitialized = true
    }

    override fun destroy() {
        mpvInitialized = false
        writeQueue.clear()
        MpvCallTrace.write("destroy", null, null) { GyroNative.destroy() }
    }

    override fun nextEpoch(): Long {
        return GyroNative.nextEpoch()
    }

    override fun currentEpoch(): Long {
        return GyroNative.currentEpoch
    }

    override fun attachSurface(surface: Surface) {
        MpvCallTrace.write("attachSurface", null, null) { GyroNative.attachSurface(surface) }
    }

    override fun detachSurface() {
        MpvCallTrace.write("detachSurface", null, null) { GyroNative.detachSurface() }
    }

    override fun redraw() {
        MpvCallTrace.write("redraw", null, null) { GyroNative.redraw() }
    }

    override fun rebuildSurface() {
        MpvCallTrace.write("rebuildSurface", null, null) { GyroNative.rebuildSurface() }
    }

    override fun captureFrameIntoBitmap(bitmap: Bitmap, includeSubtitles: Boolean): Boolean {
        if (!mpvInitialized) return false
        return runCatching { GyroNative.captureFrameIntoBitmap(bitmap, includeSubtitles) }
            .getOrDefault(false)
    }

    override fun hdrColorSpaceSupport(): HdrColorSpaceSupport {
        val mask = GyroNative.hdrColorSpaceSupport()
        // -1 is the native "not probed yet" sentinel; the bits only mean anything after a probe.
        if (mask < 0) return HdrColorSpaceSupport.Unknown
        return HdrColorSpaceSupport(
            pq = mask and PQ_COLORSPACE_BIT != 0,
            hlg = mask and HLG_COLORSPACE_BIT != 0,
        )
    }

    override fun command(cmd: Array<out String>) {
        deferWrite { MpvCallTrace.command(cmd) { GyroNative.command(cmd) } }
    }

    override fun commandSync(cmd: Array<out String>): Boolean {
        if (!mpvInitialized) return false
        val done = CountDownLatch(1)
        deferWrite {
            try {
                MpvCallTrace.command(cmd) { GyroNative.command(cmd) }
            } finally {
                done.countDown()
            }
        }
        return runCatching { done.await(5_000L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }

    override fun commandIfEpoch(expectedEpoch: Long, cmd: Array<out String>) {
        deferWrite {
            if (currentEpoch() == expectedEpoch) {
                MpvCallTrace.command(cmd) { GyroNative.command(cmd) }
            }
        }
    }

    override fun setOptionString(name: String, value: String): Int {
        if (!mpvInitialized) {
            return MpvCallTrace.write("setOption", name, value) { GyroNative.setOptionString(name, value) }
        }
        // No mpv return code crosses the queue hop; runtime option writes never read it.
        deferWrite { MpvCallTrace.write("setOption", name, value) { GyroNative.setOptionString(name, value) } }
        return 0
    }

    override fun getPropertyString(name: String): String? {
        return MpvCallTrace.read(name) { GyroNative.getPropertyString(name) }
    }

    override fun getPropertyLong(name: String): Long? {
        return MpvCallTrace.read(name) { GyroNative.getLong(name) }
    }

    override fun getPropertyDouble(name: String): Double? {
        return MpvCallTrace.read(name) { GyroNative.getDouble(name) }
    }

    override fun getPropertyBoolean(name: String): Boolean? {
        return MpvCallTrace.read(name) { GyroNative.getBoolean(name) }
    }

    override fun setPropertyString(name: String, value: String) {
        deferWrite { MpvCallTrace.write("setProperty", name, value) { GyroNative.setPropertyString(name, value) } }
    }

    override fun setPropertyLong(name: String, value: Long) {
        deferWrite { MpvCallTrace.write("setProperty", name, value) { GyroNative.setPropertyLong(name, value) } }
    }

    override fun setPropertyDouble(name: String, value: Double) {
        deferWrite { MpvCallTrace.write("setProperty", name, value) { GyroNative.setPropertyDouble(name, value) } }
    }

    override fun setPropertyBoolean(name: String, value: Boolean) {
        deferWrite { MpvCallTrace.write("setProperty", name, value) { GyroNative.setPropertyBoolean(name, value) } }
    }

    override fun observeProperty(name: String, format: Int) {
        deferWrite { MpvCallTrace.write("observe", name, format) { GyroNative.observeProperty(name, format) } }
    }

    override fun isZeroCopySafe(): Boolean {
        return GyroNative.isZeroCopySafe()
    }

    override fun getGpuRenderer(): String {
        return runCatching { GyroNative.getGpuRenderer() }.getOrDefault("unknown")
    }

    override fun getNativeLogs(): String {
        return runCatching { GyroNative.getNativeLogs() }.getOrDefault("")
    }

    override fun clearNativeLogs() {
        runCatching { GyroNative.clearNativeLogs() }
    }

    override fun setNativeLogLevel(level: String) {
        runCatching { GyroNative.setNativeLogLevel(level) }
    }

    override fun setRenderBackend(backendCode: Int) {
        GyroNative.setRenderBackend(backendCode)
    }

    override fun getActiveRenderBackend(): Int {
        return GyroNative.getActiveRenderBackend()
    }

    override fun isRenderContextReady(): Boolean {
        return GyroNative.isRenderContextReady()
    }

    override fun getRenderBackendFailure(): Int {
        return GyroNative.getRenderBackendFailure()
    }

    override fun getRenderBackendFacts(): RenderBackendFacts {
        // 打包格式见 native `getRenderBackendSnapshot`：低 32 位是四个档位/标志，高 32 位是
        // mpv 错误码（i32 按位保留符号，所以整块要先无符号右移再截断成 Int）。
        val packed = GyroNative.getRenderBackendSnapshot()
        return RenderBackendFacts(
            desired = (packed and 0xFFL).toInt(),
            active = ((packed ushr 8) and 0xFFL).toInt(),
            attempted = ((packed ushr 16) and 0xFFL).toInt(),
            errorCode = (packed ushr 32).toInt(),
            fellBack = ((packed ushr 24) and 1L) == 1L,
            contextReady = ((packed ushr 25) and 1L) == 1L,
        )
    }

    override fun probeCoreResponsive(timeoutMs: Long): Boolean {
        if (!mpvInitialized) return true
        val answered = CountDownLatch(1)
        Thread(
            {
                runCatching { getPropertyBoolean("idle-active") }
                answered.countDown()
            },
            "mpv-liveness-probe",
        ).apply { isDaemon = true }.start()
        return runCatching { answered.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }
}
