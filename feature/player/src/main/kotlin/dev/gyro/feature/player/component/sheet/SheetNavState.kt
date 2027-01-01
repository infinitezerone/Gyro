package dev.gyro.feature.player.component.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * The single state source for in-sheet navigation.
 *
 * The player sheet uses one-way pages (subpages above level one have no back button; system back closes the whole sheet),
 * so only the current route is stored, avoiding the host, content body and outer guards each keeping their own 'current page'.
 */
@Stable
class SheetNavState(initial: PlayerSheetRoute) {

    var current by mutableStateOf(initial)
        private set

    /** Enters the target subpage. Repeated taps on the current page do nothing. */
    fun push(route: PlayerSheetRoute) {
        if (route == current) return
        current = route
    }
}

/**
 * Sheet navigation state is created with the sheet instance: closing and reopening returns to the initial page rather than the last subpage.
 * The host Activity already declares handling orientation/screenSize config changes, so rotation does not recreate composition,
 * and rememberSaveable is unnecessary here.
 */
@Composable
fun rememberSheetNavState(initial: PlayerSheetRoute): SheetNavState =
    remember(initial) { SheetNavState(initial) }
