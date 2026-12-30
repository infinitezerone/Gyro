package dev.gyro.player.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.SearchScope
import dev.gyro.core.navigation.HistoryTab
import dev.gyro.core.navigation.Screen
import dev.gyro.core.navigation.isHomeDestination
import kotlinx.coroutines.CoroutineScope

/**
 * Creates and remembers a [GyroAppState] UI state holder.
 *
 * Note: [initialSessionActive] and [initialActiveUri] serve solely as initial state seeds
 * on the very first composition or process resurrection to restore the backstack to
 * `[Screen.Local, Screen.Player(initialActiveUri)]`. They are intentionally captured once inside
 * `remember` and do NOT reactively drive backstack mutations during runtime.
 *
 * @param initialSessionActive Initial playback session presence on app launch/restoration.
 * @param initialActiveUri Active media URI to restore directly to [Screen.Player] if session is active.
 * @param coroutineScope Scope for launching navigation-related coroutines.
 */
@Composable
fun rememberGyroAppState(
    initialSessionActive: Boolean = false,
    initialActiveUri: Uri? = null,
    initialExternalUri: Uri? = null,
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
): GyroAppState {
    // Determine the initial backstack keys ONCE at initial composition / restoration.
    // - Restoring with an active session: [Local, Player(activeUri)].
    // - Cold-starting from an external VIEW/SEND intent: [Player(uri)] - the library is skipped
    //   entirely, so Back leaves the app and no repository ever opens on this path.
    // - Otherwise: [Local].
    val isExternalStart = rememberSaveable {
        !(initialSessionActive && initialActiveUri != null) && initialExternalUri != null
    }
    val initialKeys = remember {
        when {
            initialSessionActive && initialActiveUri != null ->
                arrayOf(Screen.Local, Screen.Player(initialActiveUri))
            initialExternalUri != null ->
                arrayOf(Screen.Player(initialExternalUri))
            else ->
                arrayOf(Screen.Local)
        }
    }

    val backStack = rememberNavBackStack(*initialKeys)

    return remember(backStack, coroutineScope, isExternalStart) {
        GyroAppState(
            backStack = backStack,
            coroutineScope = coroutineScope,
            startedFromExternalIntent = isExternalStart,
        )
    }
}

/**
 * UI State Holder for Gyro navigation adhering to Now in Android architecture guidelines.
 * Encapsulates the Navigation 3 back stack and exposes semantic navigation operations with single-top
 * and synthetic backstack guarantees.
 */
@Stable
class GyroAppState(
    val backStack: NavBackStack<NavKey>,
    val coroutineScope: CoroutineScope,
    val startedFromExternalIntent: Boolean = false,
) {
    val currentScreen: Screen?
        get() = backStack.lastOrNull() as? Screen

    val isPlayerOnStack: Boolean
        get() = backStack.any { it is Screen.Player }

    /** URL queued to load inside an already-open [Screen.Browser] reused from [Screen.History]. */
    var pendingBrowserUrl: String? by mutableStateOf(null)
        private set

    fun consumePendingBrowserUrl(): String? {
        val url = pendingBrowserUrl
        pendingBrowserUrl = null
        return url
    }

    /**
     * Opens [Screen.Search] while avoiding consecutive duplicate pushes on rapid double-taps.
     */
    fun openSearch(
        initialFolder: FolderId? = null,
        scope: SearchScope = SearchScope.LOCAL,
    ) {
        val target = Screen.Search(initialFolder = initialFolder, scope = scope)
        if (currentScreen == target) return
        backStack.add(target)
    }

    /**
     * Opens [url] from [Screen.History] without stacking duplicate [Screen.Browser] entries.
     * When a [Screen.Browser] is already on the back stack, pops back to it and queues [url]
     * for loading inside the existing live WebView.
     */
    fun openBrowserFromHistory(url: String) {
        val existingBrowserIdx = backStack.indexOfLast { it is Screen.Browser }
        if (existingBrowserIdx >= 0) {
            while (backStack.lastIndex > existingBrowserIdx) {
                backStack.removeAt(backStack.lastIndex)
            }
            pendingBrowserUrl = url
        } else {
            backStack.add(Screen.Browser(initialUrl = url))
        }
    }

    /**
     * Opens the browser history tab from [Screen.Browser] without stacking duplicate
     * [Screen.History] entries. Pops back to an existing [Screen.History] entry if present.
     */
    fun openBrowserHistoryFromBrowser() {
        val existingHistoryIdx = backStack.indexOfLast { it is Screen.History }
        if (existingHistoryIdx >= 0) {
            while (backStack.lastIndex > existingHistoryIdx) {
                backStack.removeAt(backStack.lastIndex)
            }
            val target = Screen.History(initialTab = HistoryTab.BROWSER)
            if (backStack[existingHistoryIdx] != target) {
                backStack[existingHistoryIdx] = target
            }
        } else {
            backStack.add(Screen.History(initialTab = HistoryTab.BROWSER))
        }
    }

    /**
     * Navigates to the player screen.
     * Enforces SingleTop semantics: if the top of the stack is already a [Screen.Player],
     * replaces its entry in place instead of stacking duplicates.
     */
    fun navigateToPlayer(uri: Uri) {
        val top = backStack.lastOrNull()
        if (top is Screen.Player) {
            if (top.uri != uri) {
                backStack[backStack.lastIndex] = Screen.Player(uri)
            }
        } else {
            backStack.add(Screen.Player(uri))
        }
    }

    fun navigateToSettings() {
        backStack.add(Screen.Settings)
    }

    /**
     * Navigates to [Screen.Downloads] without stacking consecutive duplicates.
     */
    fun navigateToDownloads() {
        if (currentScreen is Screen.Downloads) return
        backStack.add(Screen.Downloads)
    }

    fun navigateToFolderManagement() {
        backStack.add(Screen.FolderManagement)
    }

    fun navigateToStorageManagement() {
        backStack.add(Screen.StorageManagement)
    }

    fun navigateToBackupRestore() {
        backStack.add(Screen.BackupRestore)
    }

    fun navigateToMpvConfig() {
        backStack.add(Screen.MpvConfigEditor)
    }

    fun navigateToGestureSettings() {
        backStack.add(Screen.GestureSettings)
    }

    fun navigateToVideoRenderingSettings() {
        backStack.add(Screen.VideoRenderingSettings)
    }

    fun navigateToAudioSettings() {
        backStack.add(Screen.AudioSettings)
    }

    fun navigateToSubtitleSettings() {
        backStack.add(Screen.SubtitleSettings)
    }

    fun navigateToSubtitleFonts() {
        backStack.add(Screen.SubtitleFonts)
    }

    fun navigateToOnlineSubtitleSources() {
        backStack.add(Screen.OnlineSubtitleSources)
    }

    fun navigateToAiSubtitleSettings() {
        backStack.add(Screen.AiSubtitleSettings)
    }

    /**
     * Player → Online subtitle sources. In single-pane mode, pushes only [Screen.OnlineSubtitleSources]
     * so a single Back press returns directly to the player; in two-pane mode, keeps [Screen.Settings]
     * underneath as the master list pane.
     */
    fun openOnlineSubtitleSourcesFromPlayer(isTwoPane: Boolean) {
        if (isTwoPane && Screen.Settings !in backStack) {
            backStack.add(Screen.Settings)
        }
        backStack.add(Screen.OnlineSubtitleSources)
    }

    /**
     * Player -> AI subtitle settings. Keeps [Screen.Settings] underneath in two-pane mode.
     */
    fun openAiSubtitleSettingsFromPlayer(isTwoPane: Boolean) {
        if (isTwoPane && Screen.Settings !in backStack) {
            backStack.add(Screen.Settings)
        }
        backStack.add(Screen.AiSubtitleSettings)
    }

    /**
     * Player → Diagnostics & bug report. Keeps [Screen.Settings] underneath in two-pane mode.
     */
    fun openDiagnosticsFromPlayer(isTwoPane: Boolean) {
        if (isTwoPane && Screen.Settings !in backStack) {
            backStack.add(Screen.Settings)
        }
        backStack.add(Screen.Diagnostics)
    }

    /**
     * Switches between the three top-level Home destinations ([Screen.Local], [Screen.Network],
     * [Screen.Playlist]) in-place without stacking multiple backstacks, clearing any open detail
     * pane entries above the Home anchor.
     */
    fun selectHomeDestination(destination: Screen, isTwoPane: Boolean) {
        require(destination.isHomeDestination)
        val homeIdx = backStack.indexOfLast { it is Screen && it.isHomeDestination }
        if (homeIdx >= 0) {
            if (backStack[homeIdx] == destination && homeIdx == backStack.lastIndex) return
            while (backStack.lastIndex > homeIdx) {
                backStack.removeAt(backStack.lastIndex)
            }
            backStack[homeIdx] = destination
        } else {
            backStack.clear()
            backStack.add(destination)
        }
    }

    /**
     * Opens a Home detail destination ([Screen.FolderDetail], [Screen.RemoteBrowser],
     * [Screen.RemoteSourceEditor], [Screen.History], [Screen.FolderManagement]).
     * In single-pane mode, guards against duplicate pushes when not on a Home destination.
     * In two-pane mode, replaces any existing detail entries above the Home destination in place.
     */
    fun openHomeDetail(detail: Screen, isTwoPane: Boolean) {
        if (currentScreen == detail) return
        if (isTwoPane && replaceEntriesAbove(backStack, detail) { it is Screen && it.isHomeDestination }) {
            return
        }
        if (currentScreen?.isHomeDestination == true) {
            backStack.add(detail)
        }
    }

    /** Clears any Home detail entry above the Home destination when switching tabs in two-pane mode. */
    fun clearHomeDetail(isTwoPane: Boolean): Boolean {
        if (!isTwoPane) return false
        return clearEntriesAbove(backStack) { it is Screen && it.isHomeDestination }
    }

    /**
     * Opens a Settings sub-screen from [Screen.Settings].
     * In two-pane mode, replaces any existing settings sub-screen(s) above [Screen.Settings]
     * so switching categories in the left pane does not pile up the back stack.
     */
    fun openSettingsDetail(detail: Screen, isTwoPane: Boolean) {
        if (currentScreen == detail) return
        if (isTwoPane && replaceEntriesAbove<Screen.Settings>(backStack, detail)) {
            return
        }
        backStack.add(detail)
    }

    /**
     * Pops the top destination from the back stack.
     * Returns the popped [NavKey] if the stack had more than 1 item, or null if at root.
     */
    fun popBack(): NavKey? {
        return if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        } else {
            null
        }
    }

    /**
     * Exits Settings by popping [Screen.Settings] and any detail screens stacked above it.
     * Returns `null` if popping would empty the stack (mirroring [popBack] semantics).
     */
    fun popSettings(): NavKey? {
        val settingsIndex = backStack.indexOfLast { it is Screen.Settings }
        if (settingsIndex < 0) return popBack()
        if (settingsIndex == 0) return null
        while (backStack.lastIndex > settingsIndex) {
            backStack.removeAt(backStack.lastIndex)
        }
        return backStack.removeAt(settingsIndex)
    }

    /** 将栈顶页面原地替换为 [target]（例如新建服务器测试通过后「保存并打开」直接切换至远程浏览）。 */
    fun replaceCurrentWith(target: Screen) {
        if (backStack.size > 1) {
            backStack[backStack.lastIndex] = target
        } else {
            backStack.add(target)
        }
    }

    /** 删除远程来源后安全退出编辑页，并移除栈中所有引用该 [sourceId] 的远程浏览页。 */
    fun popAfterRemoteSourceDeleted(sourceId: String?) {
        popBack()
        if (!sourceId.isNullOrEmpty()) {
            backStack.removeAll { it is Screen.RemoteBrowser && it.sourceId == sourceId }
            if (backStack.isEmpty()) {
                backStack.add(Screen.Local)
            }
        }
    }

    /**
     * Removes any active [Screen.Player] entries from the back stack.
     *
     * Returns `false` when the app was started from an external intent and removing the player
     * would empty the stack — the caller should finish the Activity instead of dropping the user
     * into the local library. The stack is left non-empty until the Activity finishes so
     * Navigation3 never observes an empty back stack during teardown.
     */
    fun removePlayerScreens(): Boolean {
        if (startedFromExternalIntent && backStack.all { it is Screen.Player }) {
            return false
        }
        backStack.removeAll { it is Screen.Player }
        if (backStack.isEmpty()) {
            backStack.add(Screen.Local)
        } else if (backStack.firstOrNull()?.let { it is Screen && it.isHomeDestination } != true) {
            // An external-start stack roots on Player; once the Player entries are removed a
            // detail screen (e.g. Settings opened from the player) would be left as the root
            // with no way back to the library. Re-anchor on Local.
            backStack.add(0, Screen.Local)
        }
        return true
    }
}

internal inline fun <reified Anchor : Screen> replaceEntriesAbove(
    stack: MutableList<NavKey>,
    detail: Screen,
): Boolean = replaceEntriesAbove(stack, detail) { it is Anchor }

internal inline fun replaceEntriesAbove(
    stack: MutableList<NavKey>,
    detail: Screen,
    isAnchor: (NavKey) -> Boolean,
): Boolean {
    val anchorIndex = stack.indexOfLast(isAnchor)
    if (anchorIndex < 0) return false
    while (stack.lastIndex > anchorIndex) {
        stack.removeAt(stack.lastIndex)
    }
    stack.add(detail)
    return true
}

internal inline fun <reified Anchor : Screen> clearEntriesAbove(
    stack: MutableList<NavKey>,
): Boolean = clearEntriesAbove(stack) { it is Anchor }

internal inline fun clearEntriesAbove(
    stack: MutableList<NavKey>,
    isAnchor: (NavKey) -> Boolean,
): Boolean {
    val anchorIndex = stack.indexOfLast(isAnchor)
    if (anchorIndex < 0 || anchorIndex == stack.lastIndex) return false
    while (stack.lastIndex > anchorIndex) {
        stack.removeAt(stack.lastIndex)
    }
    return true
}
