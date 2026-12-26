package dev.gyro.feature.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.SheetNavState
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.gesture.GestureHudStateHolder
import dev.gyro.feature.player.gesture.PlayerZoomState
import dev.gyro.feature.player.gesture.rememberGestureHudState
import dev.gyro.feature.player.gesture.rememberPlayerZoomState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.gyro.feature.player.component.isAutoRotateEnabled
import dev.gyro.feature.player.component.resolvePlayerExitOrientation
import kotlinx.coroutines.delay

/**
 * Plain State Holder for UI interaction, system bars, and overlay visibility.
 *
 * Hoists UI-level timed and layout effects out of [PlayerScreen] composable:
 * - Controls visibility with 3.5s auto-hide timer
 * - System bars immersive mode (transient swipe)
 * - HUD and bottom-sheet tab state
 * - Lock state
 */
@Stable
class PlayerState(
    val scrubState: PlayerScrubState,
    val zoomState: PlayerZoomState,
    val gestureHud: GestureHudStateHolder,
    private val activity: Activity?,
) {
    var showControls by mutableStateOf(true)

    var isLocked by mutableStateOf(false)

    var activeSheetTab by mutableStateOf<PlayerSheetRoute?>(null)

    private var externalSheetTokens by mutableStateOf(emptySet<String>())

    internal fun setExternalSheetOpen(token: String, open: Boolean) {
        externalSheetTokens = if (open) {
            externalSheetTokens + token
        } else {
            externalSheetTokens - token
        }
    }

    val isAnySheetOpen: Boolean
        get() = activeSheetTab != null || externalSheetTokens.isNotEmpty()

    /**
     * 当前打开的抽屉导航状态，由 [PlayerSheetsHost] 挂载时写入、卸载时清空。
     * 外部需要“抽屉当前在哪一页”时读 [SheetNavState.current]，不要再另存一份。
     */
    var sheetNav by mutableStateOf<SheetNavState?>(null)
        internal set

    /**
     * Draw-phase provider of the active portrait bottom sheet's metrics in pixels/progress.
     * Read inside `graphicsLayer` so video surface fit tracks sheet open/close springs and drags
     * in lockstep without recomposing [PlayerVideoFeedLayer].
     */
    internal var sheetMetricsProvider by mutableStateOf<() -> PortraitSheetMetrics>({ PortraitSheetMetrics.Empty })
        private set

    internal fun bindSheetMetrics(provider: () -> PortraitSheetMetrics) {
        sheetMetricsProvider = provider
    }

    internal fun unbindSheetMetrics(provider: () -> PortraitSheetMetrics) {
        if (sheetMetricsProvider === provider) {
            sheetMetricsProvider = { PortraitSheetMetrics.Empty }
        }
    }

    internal fun currentPortraitSheetMetrics(): PortraitSheetMetrics = sheetMetricsProvider()

    private var activeSheetMotionTokens by mutableStateOf(emptySet<Any>())

    val isSheetMotionActive: Boolean
        get() = activeSheetMotionTokens.isNotEmpty()

    internal fun setSheetMotionActive(token: Any, active: Boolean) {
        activeSheetMotionTokens = if (active) {
            activeSheetMotionTokens + token
        } else {
            activeSheetMotionTokens - token
        }
    }

    /** True while a top-bar dropdown (e.g. decoder mode menu) is expanded. */
    var isTopBarMenuOpen by mutableStateOf(false)

    /** Persistent stats readout, toggled from the STATS tab; survives a track change by design. */
    var statsOverlayEnabled by mutableStateOf(false)

    /** Orientation when the player opened; used to restore the pre-player lock on exit. */
    val orientationOnEntry: Int =
        activity?.resources?.configuration?.orientation ?: Configuration.ORIENTATION_PORTRAIT


    var lastInteractionTrigger by mutableLongStateOf(0L)
        private set

    var noticeMessage by mutableStateOf<String?>(null)
        private set

    var noticeTrigger by mutableIntStateOf(0)
        private set

    fun showNotice(message: String) {
        if (message.isBlank()) return
        noticeMessage = message
        noticeTrigger++
    }

    fun clearNotice() {
        noticeMessage = null
    }

    fun toggleControls() {
        if (showControls) {
            hideControls()
        } else {
            showControls()
        }
    }

    /**
     * 仅置位显隐标志。3.5s 自动隐藏计时统一由 PlayerScreen 的 LaunchedEffect 驱动
     * （唯一权威计时器：覆盖交互重置、暂停保持、锁定/PiP/sheet 守卫），此处不再另起协程。
     */
    fun showControls() {
        showControls = true
    }

    fun hideControls() {
        showControls = false
    }

    fun resetControlsTimeout() {
        lastInteractionTrigger = SystemClock.uptimeMillis()
    }

    /**
     * Whether the 3.5s auto-hide timer may run.
     *
     * Pulled out of the screen's `LaunchedEffect` so the rule can be asserted without composing
     * anything: controls must be visible, no scrub in flight, not in PiP, and no sheet covering
     * the screen. Also runs while locked so the unlock button auto-hides after the idle window.
     */
    fun canAutoHide(
        isScrubbing: Boolean,
        isPipLayout: Boolean,
        isPreciseSeeking: Boolean = false
    ): Boolean =
        showControls && !isScrubbing && !isPreciseSeeking && !isPipLayout && !isAnySheetOpen && !isTopBarMenuOpen

    /** Sleeps out the idle window, then hides the controls. Call only when [canAutoHide] holds. */
    suspend fun autoHideAfter(delayMs: Long = AUTO_HIDE_DELAY_MS) {
        delay(delayMs)
        showControls = false
    }

    /** 退出已提交后置位：阻断转场中横竖屏变化对沉浸隐藏的重新触发。 */
    private var isSystemUiReleased = false

    /** 进入播放器前捕获的主题系统栏图标外观（浅色主题下为深色图标），退出时还原。 */
    private var lightStatusBarsBeforeImmersive: Boolean? = null
    private var lightNavBarsBeforeImmersive: Boolean? = null

    /** 进入播放器前捕获的窗口色彩模式，用于退出提交瞬间同步回退 HDR 亮度。 */
    private var colorModeBeforeImmersive: Int? = null

    fun applySystemBars(isPipLayout: Boolean = false) {
        if (isSystemUiReleased) return
        val window = activity?.window ?: return
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // 播放器恒为深色背景：沉浸期间状态栏和导航栏图标均强制浅色，临时呼出或 PiP 下才可读。
        // 外观只在 MainActivity 按主题设置，这里首次应用时捕获原值供退出还原。
        if (lightStatusBarsBeforeImmersive == null) {
            lightStatusBarsBeforeImmersive = insetsController.isAppearanceLightStatusBars
        }
        if (lightNavBarsBeforeImmersive == null) {
            lightNavBarsBeforeImmersive = insetsController.isAppearanceLightNavigationBars
        }
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        if (!isPipLayout) {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun restoreSystemBars() {
        val window = activity?.window ?: return
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.show(WindowInsetsCompat.Type.systemBars())
        lightStatusBarsBeforeImmersive?.let {
            insetsController.isAppearanceLightStatusBars = it
        }
        lightNavBarsBeforeImmersive?.let {
            insetsController.isAppearanceLightNavigationBars = it
        }
    }

    @SuppressLint("WrongConstant")
    fun applyWindowColorMode(colorMode: Int) {
        if (isSystemUiReleased) return
        val window = activity?.window ?: return
        if (colorModeBeforeImmersive == null) {
            colorModeBeforeImmersive = window.colorMode
        }
        window.colorMode = colorMode
    }

    fun applyWindowHdrHeadroom(headroom: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        if (isSystemUiReleased && headroom != 0f) return
        val window = activity?.window ?: return
        val params = window.attributes
        if (params.desiredHdrHeadroom != headroom) {
            params.desiredHdrHeadroom = headroom
            window.attributes = params
        }
    }

    @SuppressLint("WrongConstant")
    fun restoreWindowColorMode() {
        val window = activity?.window ?: return
        colorModeBeforeImmersive?.let {
            window.colorMode = it
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val params = window.attributes
            if (params.desiredHdrHeadroom != 0f) {
                params.desiredHdrHeadroom = 0f
                window.attributes = params
            }
        }
    }

    /**
     * 退出已提交（预测返回手势被接受或 HUD 返回键）时的提前释放：立即恢复系统栏、主题图标外观、
     * 窗口色彩模式并解除强制方向，让它们与 pop 转场并行恢复，而不是在组合销毁时串行排队。此后
     * [applySystemBars] 与 [applyWindowColorMode] 直接短路；组合销毁时的恢复保留作幂等兜底。
     */
    fun releaseSystemUi() {
        if (isSystemUiReleased) return
        isSystemUiReleased = true
        restoreSystemBars()
        restoreWindowColorMode()
        val act = activity ?: return
        if (!act.isChangingConfigurations &&
            act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        ) {
            act.requestedOrientation = resolvePlayerExitOrientation(
                autoRotateEnabled = isAutoRotateEnabled(act),
                entryOrientation = orientationOnEntry,
            )
        }
    }

    private companion object {
        const val AUTO_HIDE_DELAY_MS = 3_500L
    }
}

@Composable
fun rememberPlayerState(
    activity: Activity?,
    scrubState: PlayerScrubState = remember { PlayerScrubState() },
    zoomState: PlayerZoomState = rememberPlayerZoomState(),
    gestureHud: GestureHudStateHolder = rememberGestureHudState(),
): PlayerState {
    return remember(activity, scrubState, zoomState, gestureHud) {
        PlayerState(
            scrubState = scrubState,
            zoomState = zoomState,
            gestureHud = gestureHud,
            activity = activity,
        )
    }
}
