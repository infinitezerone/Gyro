package dev.gyro.feature.player.surface

import android.os.Build
import android.view.Surface
import dev.gyro.engine.model.normalizeContentFps

/**
 * Votes the display's refresh rate towards the playing content's frame rate.
 *
 * Votes on the Surface itself (Android 11+). Uses CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS so the
 * display compositor adapts smoothly without disruptive hardware mode switches, flickering, or
 * panel clock resyncs. The vote must be re-applied on every fresh surface: a new surface starts
 * at the platform default rate, so the last content rate is replayed on attach.
 *
 * **Gate**: the vote is withheld until [gateOpen] turns true — i.e. the engine's first video
 * frame has landed. Voting on a freshly attached, still-empty surface right before the display
 * switches frame-rate modes makes some ROM compositors (measured on ColorOS) hold the
 * RenderThread on a GPU fence for seconds ("waitForever"), which in turn freezes the UI thread
 * via SurfaceView sync-draw (`postAndWait`) — the visible "entering player stutters" hang.
 * Votes that arrive while the gate is closed are parked and flushed on gate-open, so the
 * content rate is never lost.
 *
 * [currentSurface] is provided by the owning view so the controller stays decoupled from the
 * SurfaceView lifecycle while always voting on the surface the engine actually holds.
 */
internal class ContentFrameRateController(
    private val currentSurface: () -> Surface?,
    private val gateOpen: () -> Boolean = { true },
    private val voteSink: ((Float) -> Unit)? = null,
) {
    private var contentFrameRate = 0f
    private var parkedNormalized: Float? = null
    private var yieldToUiAnimation = false

    private fun normalizeRequested(fps: Float): Float {
        val requested = if (fps > 1f && fps < 1000f) fps else 0f
        return normalizeContentFps(requested)
    }

    /** Applies [fps], normalizing it to a nominal broadcast rate within the 3.5% window. */
    fun apply(fps: Float) {
        SurfaceLog.i(TAG, "applyContentFrameRate: ENTER fps=$fps (current contentFrameRate=$contentFrameRate)")
        contentFrameRate = fps
        val normalized = normalizeRequested(fps)
        if (gateOpen()) {
            parkedNormalized = null
            if (!yieldToUiAnimation) {
                vote(normalized)
            } else {
                SurfaceLog.i(TAG, "vote deferred while yielding to UI animation: pending=$normalized")
            }
        } else {
            parkedNormalized = normalized
            SurfaceLog.i(TAG, "vote parked until first frame: vote=$normalized")
        }
    }

    /** Temporarily yields the video surface's frame-rate vote (`0f`) during high-refresh UI animations. */
    fun setYieldToUiAnimation(yield: Boolean) {
        if (yieldToUiAnimation == yield) return
        yieldToUiAnimation = yield
        if (!gateOpen()) {
            SurfaceLog.i(TAG, "setYieldToUiAnimation($yield) deferred until first frame")
            return
        }
        parkedNormalized = null
        if (yield) {
            SurfaceLog.i(TAG, "yielding video frame-rate vote to UI animation -> vote=0.0")
            vote(0f)
        } else {
            val restored = normalizeRequested(contentFrameRate)
            SurfaceLog.i(TAG, "restoring video frame-rate vote -> vote=$restored")
            vote(restored)
        }
    }

    /** Flushes a parked vote once the gate opens (first frame rendered or timeout fallback). */
    fun onGateOpen() {
        parkedNormalized?.let {
            parkedNormalized = null
            if (yieldToUiAnimation) {
                SurfaceLog.i(TAG, "gate open while yielding -> holding parked vote=$it")
            } else {
                SurfaceLog.i(TAG, "gate open -> flush parked vote=$it")
                vote(it)
            }
        }
    }

    /** Re-votes the last applied rate when a fresh surface replaces the old one (respects the gate). */
    fun reapplyCurrent() {
        if (contentFrameRate > 0f) {
            apply(contentFrameRate)
        }
    }

    private fun vote(normalized: Float) {
        if (voteSink != null) {
            voteSink.invoke(normalized)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val surface = currentSurface()
        if (surface != null && surface.isValid) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    surface.setFrameRate(
                        normalized,
                        Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                        Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                    )
                } else {
                    surface.setFrameRate(
                        normalized,
                        Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
                    )
                }
                SurfaceLog.i(TAG, "setFrameRate: vote=$normalized (compat=DEFAULT, SEAMLESS)")
            }.onFailure { SurfaceLog.w(TAG, "setFrameRate($normalized) failed: ${it.message}") }
        }
    }

    private companion object {
        const val TAG = "GyroSurfaceView"
    }
}
