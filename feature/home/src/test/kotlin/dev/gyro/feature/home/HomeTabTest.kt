package dev.gyro.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 首页壳只剩三个 Tab，`GyroFloatingNavigationBar` 与 `HomeTopBar` 都按这个顺序/集合装配。
 * 新增 Tab 会同时改变悬浮底栏宽度与顶栏标题分支，这里把契约钉住，避免静默漂移。
 */
class HomeTabTest {

    @Test
    fun `home shell exposes exactly the three tab contract in navigation order`() {
        assertEquals(
            listOf(HomeTab.LOCAL, HomeTab.NETWORK, HomeTab.PLAYLIST),
            HomeTab.entries,
        )
    }
}
