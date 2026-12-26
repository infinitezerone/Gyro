package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 抽屉内部导航的唯一状态源。
 *
 * 播放页抽屉采用单向切页设计（二级以上页面无返回按钮，系统返回直接关闭整块抽屉），
 * 因此只需保存当前路由，避免宿主、内容体、外部门控各自维护一份"当前页"导致不一致。
 */
@Stable
class SheetNavState(initial: PlayerSheetRoute) {

    var current by mutableStateOf(initial)
        private set

    /** 进入目标子页。重复点击当前页不会重复触发。 */
    fun push(route: PlayerSheetRoute) {
        if (route == current) return
        current = route
    }
}

/**
 * 抽屉导航状态随抽屉实例创建：关闭后重新打开会回到初始页，而不是继承上次的二级页。
 * 宿主 Activity 已声明处理 orientation/screenSize 配置变化，旋转不会重建组合，
 * 因此这里不需要 rememberSaveable。
 */
@Composable
fun rememberSheetNavState(initial: PlayerSheetRoute): SheetNavState =
    remember(initial) { SheetNavState(initial) }
