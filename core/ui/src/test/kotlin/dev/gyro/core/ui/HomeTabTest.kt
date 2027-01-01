package dev.gyro.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The home shell now has only three tabs, and both `GyroFloatingNavigationBar` and `HomeTopBar` assemble in this order/set.
 * Adding a tab changes both the floating bar width and the top bar title branches, so the contract is pinned here to prevent silent drift.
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
