package dev.gyro.player.navigation

import androidx.navigation3.runtime.NavKey
import dev.gyro.core.model.FolderId
import dev.gyro.core.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroAppStateTwoPaneTest {

    @Test
    fun replaceEntriesAbove_replacesExistingHomeDetailInTwoPaneMode() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Home,
            Screen.FolderDetail(FolderId("Movies")),
        )

        val replaced = replaceEntriesAbove<Screen.Home>(stack, Screen.History)

        assertTrue(replaced)
        assertEquals(listOf(Screen.Home, Screen.History), stack)
    }

    @Test
    fun replaceEntriesAbove_replacesExistingSettingsSubtreeInTwoPaneMode() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Home,
            Screen.Settings,
            Screen.VideoRenderingSettings,
            Screen.MpvConfigEditor,
        )

        val replaced = replaceEntriesAbove<Screen.Settings>(stack, Screen.GestureSettings)

        assertTrue(replaced)
        assertEquals(listOf(Screen.Home, Screen.Settings, Screen.GestureSettings), stack)
    }

    @Test
    fun replaceEntriesAbove_returnsFalseWhenAnchorMissing() {
        val stack: MutableList<NavKey> = mutableListOf(Screen.Home)

        val replaced = replaceEntriesAbove<Screen.Settings>(stack, Screen.GestureSettings)

        assertFalse(replaced)
        assertEquals(listOf(Screen.Home), stack)
    }

    @Test
    fun clearEntriesAbove_removesDetailEntriesAboveHome() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Home,
            Screen.FolderDetail(FolderId("Movies")),
        )

        val cleared = clearEntriesAbove<Screen.Home>(stack)

        assertTrue(cleared)
        assertEquals(listOf(Screen.Home), stack)
    }

    @Test
    fun clearEntriesAbove_returnsFalseWhenHomeIsAtTop() {
        val stack: MutableList<NavKey> = mutableListOf(Screen.Home)

        val cleared = clearEntriesAbove<Screen.Home>(stack)

        assertFalse(cleared)
        assertEquals(listOf(Screen.Home), stack)
    }
}
