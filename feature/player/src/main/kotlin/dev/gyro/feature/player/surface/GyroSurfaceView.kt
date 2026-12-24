package dev.gyro.feature.player.surface

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.AttributeSet
import android.view.Display
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.gyro.engine.api.controller.RenderController
import dev.gyro.engine.trace.SwitchTrace

/**
 * High-performance, zero-overhead SurfaceView for Gyro playback engines.
 *
 * All rendering loops, EGL context lifecycles, and frame swaps execute inside the engine backend;
 * this SurfaceView acts strictly as the Android window handle provider communicating solely via
 * [RenderController].
 */
class GyroSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    companion object {
        private const val TAG = "GyroSurfaceView"
    }

    var renderController: RenderController? = null

    /**
     * Buffer dims actually applied by the platform, as of the last [surfaceChanged].
     * The shutter-reveal policy consumes this to ensure the live BufferQueue matches
     * the layout's target aspect before uncovering a new video.
     */
    var appliedBufferWidth by mutableIntStateOf(0)
        private set
    var appliedBufferHeight by mutableIntStateOf(0)
        private set

    /**
     * Pixel format the platform last reported through [surfaceChanged], 0 before the first call.
     */
    private var appliedFormat = 0
    private var requestedFormat = 0
    private var appliedHdrHeadroom = 0f

    private val frameRateController = ContentFrameRateController(
        currentSurface = { attachedSurface ?: holder.surface },
        gateOpen = { frameRateGateOpen },
        supportedDisplayRates = { resolveSupportedDisplayRates() },
    )

    private fun resolveSupportedDisplayRates(): List<Float> {
        val d = display ?: return emptyList()
        val currentMode = d.mode ?: return emptyList()
        return d.supportedModes
            .filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            .map { it.refreshRate }
            .distinct()
    }

    /**
     * 帧率投票闸门：与 Media3 `VideoFrameReleaseHelper` 一致，等首帧真正渲染后再调
     * `Surface.setFrameRate()`，避免在尚无视频帧的空 Surface 上提前触发显示模式切换。
     *
     * 实测在空 Surface 上抢跑投票会导致部分合成器（如 ColorOS）把 RenderThread 挂在秒级
     * GPU fence（`waitForever`）并连带阻塞 UI 线程。因此这里不设超时兜底：即使慢启动/
     * 异常流长时间不出首帧，不切刷新率的代价也远小于误投引发的卡顿。
     */
    @Volatile
    private var frameRateGateOpen = false

    /** 引擎首帧已渲染：放行被闸门暂存的帧率投票。由 [GyroPlayerSurface] 转发。 */
    fun notifyFirstVideoFrame() {
        if (frameRateGateOpen) return
        frameRateGateOpen = true
        SurfaceLog.i(TAG, "notifyFirstVideoFrame -> open frame-rate vote gate")
        frameRateController.onGateOpen()
    }

    /** Surface whose window the engine currently holds, for the ownership check in `surfaceDestroyed`. */
    private var attachedSurface: Surface? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val myDisplay = display ?: return
            if (displayId == myDisplay.displayId) {
                val refreshRate = myDisplay.refreshRate
                SurfaceLog.i(TAG, "onDisplayChanged: displayId=$displayId, refreshRate=$refreshRate")
                renderController?.updateDisplayRefreshRate(refreshRate)
            }
        }
    }

    private val panelSupportsHdr: Boolean = context.displayHdrCapabilities().supportsHdr

    init {
        holder?.addCallback(this)
        // 格式必须在 surface 创建「之前」定下来。支持 HDR 的面板直接从构造期就使用
        // 10-bit RGBA_1010102（与 Rust EGL 层的 prefer_10bit 保持一致），这样无论 SDR
        // 还是 HDR 视频都不会在首帧前后拆建 BufferQueue、不会黑闪；不支持 HDR 的面板
        // 始终保持 RGBA_8888。
        val initialFormat = selectInitialSurfaceFormat(panelSupportsHdr)
        requestedFormat = initialFormat
        holder?.setFormat(initialFormat)
    }

    /**
     * Ensures the buffer format is 10-bit RGBA_1010102 when HDR output is enabled (or already
     * fixed to 10-bit on an HDR-capable panel so SDR <-> HDR switches never tear down the
     * BufferQueue).
     *
     * Recreating the render surface for a *colours space* change is deliberately not done here:
     * the native render thread compares its surface's colours space against the requested one on
     * every frame and rebuilds itself when they differ, which also covers PQ <-> HLG swaps that
     * keep the buffer format at 10-bit.
     */
    private fun isEffectiveSdrAlreadyApplied(enabled: Boolean): Boolean =
        !enabled && requestedFormat == 0 && (appliedFormat == 0 || appliedFormat == PixelFormat.RGBA_8888)

    fun setHdrOutput(enabled: Boolean) {
        val format = selectInitialSurfaceFormat(panelSupportsHdr || enabled)
        if (format == requestedFormat || isEffectiveSdrAlreadyApplied(enabled)) {
            requestedFormat = format
            return
        }
        requestedFormat = format
        holder?.setFormat(format)
        SurfaceLog.i(TAG, "setHdrOutput: enabled=$enabled, format=$format")
    }

    /**
     * Clamps/ramps desired HDR headroom on this SurfaceView's own SurfaceControl (API 35+) so
     * hardware HDR brightness rises smoothly alongside the window instead of jumping to peak.
     */
    fun applyHdrHeadroom(headroom: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        if (headroom == appliedHdrHeadroom) return
        val sc = surfaceControl
        if (sc == null || !sc.isValid) return
        runCatching {
            SurfaceControl.Transaction().setDesiredHdrHeadroom(sc, headroom).apply()
            appliedHdrHeadroom = headroom
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        SurfaceLog.i(
            TAG,
            "surfaceCreated -> attachSurface (renderController=$renderController)"
        )
        attach(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        appliedBufferWidth = width
        appliedBufferHeight = height
        val formatChanged = appliedFormat != 0 && appliedFormat != format
        appliedFormat = format
        SwitchTrace.log("SURFACE_CHANGED", "buffer=${width}x$height format=$format")
        SurfaceLog.d(TAG, "surfaceChanged: buffer=${width}x$height format=$format")

        val target = renderController ?: return
        target.updateSurfaceSize(width, height)
        if (!target.isSurfaceAttached && holder.surface?.isValid == true) {
            SurfaceLog.i(TAG, "surfaceChanged -> re-attach unbound surface")
            attach(holder.surface)
            return
        }
        if (formatChanged) {
            SurfaceLog.i(TAG, "surfaceChanged -> buffer format changed to $format, rebuilding render surface")
            target.requestSurfaceRebuild()
            return
        }
        if (target.isFirstFrameRendered) {
            target.redraw()
        }
    }

    /**
     * Captures the current visible frame straight from the hardware surface. See
     * [captureSurfaceBitmap] for the pixel-copy mechanics and failure semantics.
     */
    suspend fun captureBitmap(): Bitmap? = captureSurfaceBitmap(
        surface = holder.surface,
        viewWidth = width,
        viewHeight = height,
        bufferWidth = appliedBufferWidth,
        bufferHeight = appliedBufferHeight
    )

    fun applyContentFrameRate(fps: Float) = frameRateController.apply(fps)

    fun setYieldFrameRateToUi(yield: Boolean) = frameRateController.setYieldToUiAnimation(yield)

    private fun attach(surface: Surface?) {
        if (surface == null || !surface.isValid) return
        attachedSurface = surface
        val rate = display?.refreshRate
        if (rate != null) {
            renderController?.updateDisplayRefreshRate(rate)
        }
        // 初次进页时 frameRateGateOpen == false，reapplyCurrent() 会安全把投票暂存在闸门后等首帧；
        // 切后台回来 / HDR 切格式重建新 Surface 时闸门已开，这里会为新 Surface 重投当前内容帧率。
        renderController?.attachSurface(surface)
        frameRateController.reapplyCurrent()
    }

    /**
     * Releases surface ownership if this view's surface is currently attached to [targetRender],
     * without unconditionally detaching a newer surface owned by another [GyroSurfaceView].
     */
    fun releaseSurfaceOwnership(targetRender: RenderController? = renderController) {
        val surfaceToDetach = attachedSurface ?: holder.surface
        attachedSurface = null
        if (surfaceToDetach != null) {
            targetRender?.detachSurface(surfaceToDetach)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        dm?.registerDisplayListener(displayListener, handler)
        val rate = display?.refreshRate ?: dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        if (rate != null) {
            renderController?.updateDisplayRefreshRate(rate)
        }
        val surface = holder.surface
        if (surface != null && surface.isValid && attachedSurface !== surface) {
            SurfaceLog.i(TAG, "onAttachedToWindow -> re-attach existing surface")
            attach(surface)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        dm?.unregisterDisplayListener(displayListener)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        val current = attachedSurface
        if (current != null && current !== holder.surface) {
            SurfaceLog.i(TAG, "surfaceDestroyed ignored: surface is no longer the attached one")
            return
        }
        val surfaceToDetach = current ?: holder.surface
        attachedSurface = null
        appliedHdrHeadroom = 0f
        SurfaceLog.i(TAG, "surfaceDestroyed -> detachSurface")
        if (surfaceToDetach != null) {
            renderController?.detachSurface(surfaceToDetach)
        }
    }
}

internal fun selectInitialSurfaceFormat(panelSupportsHdr: Boolean): Int =
    if (panelSupportsHdr) PixelFormat.RGBA_1010102 else PixelFormat.RGBA_8888
