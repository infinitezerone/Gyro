package dev.gyro.feature.player.gesture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 手势 HUD 的唯一持有者，形态对齐 [PlayerZoomState] 与 Compose 官方的 `DrawerState` / `LazyListState`。
 *
 * 三个约束让"提示该不该消失"不再靠各处自觉：
 * - 状态只读（[current] 没有公开 setter），外部只能通过 [begin] / [end] / [flash] / [hide] 改；
 * - 计时器由本类持有，只有 [begin] / [end] / [flash] 能重置它，不存在第二个取消点；
 * - 生命周期跟随 composition（[rememberGestureHudState] 用的是 `rememberCoroutineScope`），
 *   页面退出时自动取消，不需要手动收尾。
 *
 * 关键区分：手势"进行中"与"结束"是事件，不是超时。[begin] 之后 HUD 会一直留着，即使手指按着不动
 * 不再产生更新；只有 [end] 才收起。用"多久没更新"推断手势结束会让静止调音量时提示自己消失。
 */
@Stable
class GestureHudStateHolder(private val scope: CoroutineScope) {

    var current: GestureHudState by mutableStateOf(GestureHudState.Idle)
        private set

    private var pending: Job? = null

    /** 手势进行中：常驻，不设超时。重复调用只更新内容。 */
    fun begin(state: GestureHudState) {
        pending?.cancel()
        pending = null
        current = state
    }

    /** 手势结束：留一小段时间让读数被看清，再收起。 */
    fun end(lingerMs: Long = DEFAULT_LINGER_MS) {
        pending?.cancel()
        pending = scope.launch {
            delay(lingerMs)
            current = GestureHudState.Idle
        }
    }

    /** 一次性闪现（例如双击累加提示）：没有任何"手势结束"事件可依赖，只能定时收起。 */
    fun flash(state: GestureHudState, holdMs: Long) {
        pending?.cancel()
        current = state
        pending = scope.launch {
            delay(holdMs)
            current = GestureHudState.Idle
        }
    }

    /** 立即收起，不等 linger。 */
    fun hide() {
        pending?.cancel()
        pending = null
        current = GestureHudState.Idle
    }

    companion object {
        /** 抬手到提示消失之间的视觉停留；只为看清数字，不承担任何状态判断。 */
        const val DEFAULT_LINGER_MS = 260L
    }
}

@Composable
fun rememberGestureHudState(initial: GestureHudState = GestureHudState.Idle): GestureHudStateHolder {
    val scope = rememberCoroutineScope()
    return remember(scope) { GestureHudStateHolder(scope).also { it.begin(initial) } }
}
