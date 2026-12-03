package dev.gyro.core.designsystem.component

import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class MenuDismissGuardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun dismissInsideGuardWindowIsIgnored() {
        var dismissCount = 0
        var dismiss: () -> Unit = {}
        composeRule.setContent {
            val guarded = rememberMenuDismissGuard(expanded = true, guardMillis = 60_000L) {
                dismissCount++
            }
            SideEffect { dismiss = guarded }
        }

        composeRule.runOnIdle { dismiss() }

        assertEquals("打开窗口期内的外部点击不应关闭菜单", 0, dismissCount)
    }

    @Test
    fun dismissAfterGuardWindowIsForwarded() {
        var dismissCount = 0
        var dismiss: () -> Unit = {}
        composeRule.setContent {
            val guarded = rememberMenuDismissGuard(expanded = true, guardMillis = 0L) {
                dismissCount++
            }
            SideEffect { dismiss = guarded }
        }

        composeRule.runOnIdle { dismiss() }

        assertEquals("窗口期结束后的外部点击必须关闭菜单", 1, dismissCount)
    }

    @Test
    fun defaultGuardCoversMenuEnterAnimation() {
        // 进场 spring(stiffness = 900) 约 200ms 落定，守卫不得短于它，否则仍会看到闪一下。
        assertEquals(250L, MenuDismissGuardMillis)
    }
}
