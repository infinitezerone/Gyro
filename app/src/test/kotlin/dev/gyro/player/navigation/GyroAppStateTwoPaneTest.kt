package dev.gyro.player.navigation

import androidx.navigation3.runtime.NavKey
import dev.gyro.core.model.FolderId
import dev.gyro.core.navigation.Screen
import dev.gyro.core.navigation.isHomeDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GyroAppStateTwoPaneTest {

    @Test
    fun replaceEntriesAbove_replacesExistingHomeDetailInTwoPaneMode() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Local,
            Screen.FolderDetail(FolderId("Movies")),
        )

        val replaced = replaceEntriesAbove(stack, Screen.History()) { it is Screen && it.isHomeDestination }

        assertTrue(replaced)
        assertEquals(listOf(Screen.Local, Screen.History()), stack)
    }

    @Test
    fun replaceEntriesAbove_replacesExistingSettingsSubtreeInTwoPaneMode() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Local,
            Screen.Settings,
            Screen.VideoRenderingSettings,
            Screen.MpvConfigEditor,
        )

        val replaced = replaceEntriesAbove<Screen.Settings>(stack, Screen.GestureSettings)

        assertTrue(replaced)
        assertEquals(listOf(Screen.Local, Screen.Settings, Screen.GestureSettings), stack)
    }

    @Test
    fun replaceEntriesAbove_returnsFalseWhenAnchorMissing() {
        val stack: MutableList<NavKey> = mutableListOf(Screen.Local)

        val replaced = replaceEntriesAbove<Screen.Settings>(stack, Screen.GestureSettings)

        assertFalse(replaced)
        assertEquals(listOf(Screen.Local), stack)
    }

    @Test
    fun clearEntriesAbove_removesDetailEntriesAboveHome() {
        val stack: MutableList<NavKey> = mutableListOf(
            Screen.Local,
            Screen.FolderDetail(FolderId("Movies")),
        )

        val cleared = clearEntriesAbove(stack) { it is Screen && it.isHomeDestination }

        assertTrue(cleared)
        assertEquals(listOf(Screen.Local), stack)
    }

    @Test
    fun clearEntriesAbove_returnsFalseWhenHomeIsAtTop() {
        val stack: MutableList<NavKey> = mutableListOf(Screen.Local)

        val cleared = clearEntriesAbove(stack) { it is Screen && it.isHomeDestination }

        assertFalse(cleared)
        assertEquals(listOf(Screen.Local), stack)
    }
}
