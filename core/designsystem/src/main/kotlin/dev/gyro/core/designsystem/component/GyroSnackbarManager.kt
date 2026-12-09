package dev.gyro.core.designsystem.component

import androidx.compose.material3.SnackbarHostState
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
 * 中央轻提示的三档驻留时长。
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
 * 显示一条纯信息提示并按时长自动收起。
 *
 * 之所以不用 [androidx.compose.material3.SnackbarDuration.Short]：那是固定 4 秒，在屏幕中央
 * 停留太久会挡住内容。这里用 Indefinite 起播、定时器负责收起，时长可调。
 */
suspend fun SnackbarHostState.showTransient(
    message: String,
    kind: SnackbarKind = SnackbarKind.RESULT,
) = coroutineScope {
    val dismisser = launch {
        delay(kind.durationMs)
        currentSnackbarData?.dismiss()
    }
    try {
        showSnackbar(message = message, duration = SnackbarDuration.Indefinite)
    } finally {
        dismisser.cancel()
    }
}
