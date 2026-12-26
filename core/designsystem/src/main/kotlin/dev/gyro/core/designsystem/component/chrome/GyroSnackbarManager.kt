package dev.gyro.core.designsystem.component.chrome
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 全应用唯一的 Snackbar 队列。
 *
 * 与 Now in Android 一致：`SnackbarHostState` 由 app 层持有，最外层只有一个 [GyroSnackbarHost]；
 * 页面既不 `remember` 队列，也不各自渲染 host，只从 [LocalSnackbarHostState] 取来投递消息。
 * 这样队列跨页面存活，切页时尚未展示完的消息不会随页面销毁一起丢掉。
 */
val LocalSnackbarHostState = staticCompositionLocalOf { SnackbarHostState() }

/**
 * 底部轻提示的三档驻留时长。
 *
 * M3 只提供 4s / 10s / 无限三档，这里用定时器收到更短的读数：一眼就懂的结果不该占屏幕 4 秒。
 */
enum class SnackbarKind(val durationMs: Long) {
    /** 点完立刻能确认、无需阅读的结果：已复制、已隐藏、已保存。 */
    CONFIRM(1_500L),

    /** 需要用一句话说清的结果：已删除 X、已清理 X MB。 */
    RESULT(2_200L),

    /** 失败、拒绝、需要看清原因的结果。 */
    ERROR(3_400L),
}

/**
 * 显示一条轻提示并按时长自动收起。带操作按钮时自动延长驻留以便点击。
 */
suspend fun SnackbarHostState.showTransient(
    message: String,
    kind: SnackbarKind = SnackbarKind.RESULT,
    actionLabel: String? = null,
): SnackbarResult = coroutineScope {
    val durationMs = if (actionLabel != null) maxOf(kind.durationMs, 3_200L) else kind.durationMs
    val dismisser = launch {
        delay(durationMs)
        currentSnackbarData?.dismiss()
    }
    try {
        showSnackbar(
            message = message,
            actionLabel = actionLabel,
            duration = SnackbarDuration.Indefinite,
        )
    } finally {
        dismisser.cancel()
    }
}
