package dev.gyro.player.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Large-screen (`Expanded >= 840dp`) two-pane list-detail navigation policy.
 *
 * - A list page tagged [listPane] and a detail page tagged with the matching [detailPane] merge into side-by-side [GyroTwoPaneScene] when adjacent on the stack or matched vertically.
 * - If the list page carries a `placeholder` (such as the settings home) and is currently on top, a placeholder view is shown on the right to avoid a blank half.
 * - `Player`, `Search` and other pages without metadata or a match fall back to a full-screen single pane.
 */
class GyroListDetailSceneStrategy<T : Any>(
    private val isTwoPaneEnabled: Boolean,
) : SceneStrategy<T> {

    override fun SceneStrategyScope<T>.calculateScene(
        entries: List<NavEntry<T>>,
    ): Scene<T>? {
        if (!isTwoPaneEnabled || entries.isEmpty()) return null

        val lastEntry = entries.last()
        val detailGroups = lastEntry.metadata[DETAIL_GROUPS_KEY] as? Set<*>
        if (!detailGroups.isNullOrEmpty()) {
            val matchingListEntry = entries.dropLast(1).lastOrNull { candidate ->
                val listGroup = candidate.metadata[LIST_GROUP_KEY] as? String
                listGroup != null && listGroup in detailGroups
            }
            if (matchingListEntry != null) {
                val listGroup = matchingListEntry.metadata[LIST_GROUP_KEY] as? String
                return GyroTwoPaneScene(
                    key = "gyro_two_pane_${matchingListEntry.contentKey}",
                    previousEntries = entries.dropLast(1),
                    listEntry = matchingListEntry,
                    detailEntry = lastEntry,
                    placeholder = null,
                    listPaneSpec = listPaneSpecFor(listGroup),
                    minDetailPaneWidth = MIN_DETAIL_PANE_WIDTH,
                )
            }
        }

        val placeholder = lastEntry.metadata[PLACEHOLDER_KEY] as? (@Composable () -> Unit)
        if (placeholder != null) {
            val listGroup = lastEntry.metadata[LIST_GROUP_KEY] as? String
            return GyroTwoPaneScene(
                key = "gyro_two_pane_${lastEntry.contentKey}",
                previousEntries = entries.dropLast(1),
                listEntry = lastEntry,
                detailEntry = null,
                placeholder = placeholder,
                listPaneSpec = listPaneSpecFor(listGroup),
                minDetailPaneWidth = MIN_DETAIL_PANE_WIDTH,
            )
        }

        return null
    }

    private fun listPaneSpecFor(group: String?): ListPaneSpec =
        if (group == GROUP_SETTINGS) SETTINGS_LIST_PANE_SPEC else HOME_LIST_PANE_SPEC

    companion object {
        const val GROUP_HOME = "home"
        const val GROUP_SETTINGS = "settings"

        private val MIN_DETAIL_PANE_WIDTH = 360.dp
        private val HOME_LIST_PANE_SPEC = ListPaneSpec(
            fraction = 0.48f,
            minWidth = 420.dp,
            maxWidth = 520.dp,
        )
        private val SETTINGS_LIST_PANE_SPEC = ListPaneSpec(
            fraction = 0.42f,
            minWidth = 380.dp,
            maxWidth = 460.dp,
        )

        private const val LIST_GROUP_KEY = "gyro_list_group"
        private const val DETAIL_GROUPS_KEY = "gyro_detail_groups"
        private const val PLACEHOLDER_KEY = "gyro_list_placeholder"

        fun listPane(
            group: String,
            placeholder: (@Composable () -> Unit)? = null,
        ): Map<String, Any> = buildMap {
            put(LIST_GROUP_KEY, group)
            if (placeholder != null) {
                put(PLACEHOLDER_KEY, placeholder)
            }
        }

        fun detailPane(vararg groups: String): Map<String, Any> =
            mapOf(DETAIL_GROUPS_KEY to groups.toSet())

        fun isHomeListPane(entry: NavEntry<*>): Boolean =
            entry.metadata[LIST_GROUP_KEY] == GROUP_HOME
    }
}

private data class ListPaneSpec(
    val fraction: Float,
    val minWidth: Dp,
    val maxWidth: Dp,
)

private data class GyroTwoPaneScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    val listEntry: NavEntry<T>,
    val detailEntry: NavEntry<T>?,
    val placeholder: (@Composable () -> Unit)?,
    val listPaneSpec: ListPaneSpec,
    val minDetailPaneWidth: Dp,
) : Scene<T> {

    override val entries: List<NavEntry<T>> = listOfNotNull(listEntry, detailEntry)

    override val content: @Composable () -> Unit = {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(GyroColors.Background),
        ) {
            val listPaneWidth = (maxWidth * listPaneSpec.fraction)
                .coerceIn(listPaneSpec.minWidth, listPaneSpec.maxWidth)
                .coerceAtMost((maxWidth - minDetailPaneWidth).coerceAtLeast(0.dp))
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(listPaneWidth)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    listEntry.Content()
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(GyroColors.PanelDivider),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    AnimatedContent(
                        targetState = detailEntry,
                        contentKey = { it?.contentKey ?: "__placeholder__" },
                        transitionSpec = {
                            fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                        },
                        label = "twoPaneDetail",
                    ) { entry ->
                        if (entry != null) {
                            entry.Content()
                        } else {
                            placeholder?.invoke()
                        }
                    }
                }
            }
        }
    }
}
