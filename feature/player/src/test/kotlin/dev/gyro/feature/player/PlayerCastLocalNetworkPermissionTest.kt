package dev.gyro.feature.player

import dev.gyro.core.designsystem.component.platform.LocalNetworkPermissionRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCastLocalNetworkPermissionTest {

    @Test
    fun `gate runs cast action when local network permission is granted`() {
        var ran = false
        var denied = 0
        val gate = localNetworkPermissionGate(
            runner = LocalNetworkPermissionRunner { onGranted, _ -> onGranted() },
            onDenied = { denied++ },
        )

        gate { ran = true }

        assertTrue(ran)
        assertEquals(0, denied)
    }

    @Test
    fun `gate reports denial without opening cast picker or starting discovery`() {
        var ran = false
        var denied = 0
        val gate = localNetworkPermissionGate(
            runner = LocalNetworkPermissionRunner { _, onDenied -> onDenied() },
            onDenied = { denied++ },
        )

        gate { ran = true }

        assertFalse(ran)
        assertEquals(1, denied)
    }
}
