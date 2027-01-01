package dev.gyro.feature.player.component.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.feature.player.PlayerSheetPanelStates
import dev.gyro.feature.player.component.sheet.common.SheetToolHeader
import dev.gyro.feature.player.component.sheet.common.currentEditionShortLabel
import dev.gyro.feature.player.component.sheet.panels.AiSubtitlePanelContent
import dev.gyro.feature.player.component.sheet.panels.AudioSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent
import dev.gyro.feature.player.component.sheet.panels.DanmakuPanelContent
import dev.gyro.feature.player.component.sheet.panels.DanmakuSearchPanelContent
import dev.gyro.feature.player.component.sheet.panels.DanmakuServicePanelContent
import dev.gyro.feature.player.component.sheet.panels.MediaInfoStatsPanelContent
import dev.gyro.feature.player.component.sheet.panels.OnlineSubtitleSearchPanelContent
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent
import dev.gyro.feature.player.component.sheet.panels.QualitySettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.SettingsHubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SleepTimerPanelContent
import dev.gyro.feature.player.component.sheet.panels.SpeedSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.formatSleepTimerBadge
import kotlin.math.abs

/** Sheet content body without a Modal container (directly reusable in previews and tests). */
@Composable
fun PlayerSettingsSheetContent(
    panelStates: PlayerSheetPanelStates,
    callbacks: PlayerSheetCallbacks,
    statsOverlayEnabled: Boolean,
    modifier: Modifier = Modifier,
    initialTab: PlayerSheetRoute = PlayerSheetRoute.SETTINGS_HUB,
    onDismiss: () -> Unit = {},
) {
    val nav = rememberSheetNavState(initialTab)
    PlayerSettingsSheetContent(
        panelStates = panelStates,
        callbacks = callbacks,
        statsOverlayEnabled = statsOverlayEnabled,
        selectedTab = nav.current,
        onSelectTab = nav::push,
        modifier = modifier,
        onDismiss = onDismiss,
    )
}

@Composable
fun PlayerSettingsSheetContent(
    panelStates: PlayerSheetPanelStates,
    callbacks: PlayerSheetCallbacks,
    statsOverlayEnabled: Boolean,
    selectedTab: PlayerSheetRoute,
    onSelectTab: (PlayerSheetRoute) -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit = {},
) {
    val usesBiliZeroHeader = selectedTab == PlayerSheetRoute.SETTINGS_HUB ||
        selectedTab == PlayerSheetRoute.VIDEO ||
        selectedTab == PlayerSheetRoute.AUDIO ||
        selectedTab == PlayerSheetRoute.SUBTITLES ||
        selectedTab == PlayerSheetRoute.DANMAKU

    Column(
        modifier = modifier
            .fillMaxWidth(),
    ) {
        if (!usesBiliZeroHeader) {
            SheetRouteToolHeader(
                route = selectedTab,
                panelStates = panelStates,
                callbacks = callbacks,
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                (slideInHorizontally(animationSpec = tween(180)) { it } + fadeIn(animationSpec = tween(180)))
                    .togetherWith(slideOutHorizontally(animationSpec = tween(160)) { -it / 3 } + fadeOut(animationSpec = tween(140)))
            },
            label = "SheetPanelTransition",
        ) { route ->
            when (route) {
                PlayerSheetRoute.SETTINGS_HUB -> {
                    val state by panelStates.settingsHub.collectAsStateWithLifecycle()
                    state?.let {
                        SettingsHubPanelContent(
                            state = it,
                            callbacks = callbacks,
                            onNavigate = onSelectTab,
                            statsOverlayEnabled = statsOverlayEnabled,
                        )
                    }
                }
                PlayerSheetRoute.VIDEO -> {
                    val state by panelStates.videoSettings.collectAsStateWithLifecycle()
                    state?.let { VideoSettingsPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.QUALITY -> {
                    val state by panelStates.quality.collectAsStateWithLifecycle()
                    state?.let { QualitySettingsPanelContent(it, callbacks, onDismiss = onDismiss) }
                }
                PlayerSheetRoute.AUDIO -> {
                    val state by panelStates.audioSettings.collectAsStateWithLifecycle()
                    state?.let { AudioSettingsPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.SUBTITLES -> {
                    val state by panelStates.subtitleSettings.collectAsStateWithLifecycle()
                    state?.let { SubtitleSettingsPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.ONLINE_SUBTITLES -> {
                    val state by panelStates.onlineSubtitles.collectAsStateWithLifecycle()
                    state?.let { OnlineSubtitleSearchPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.AI_SUBTITLES -> {
                    val state by panelStates.subtitleSettings.collectAsStateWithLifecycle()
                    state?.let { AiSubtitlePanelContent(it, callbacks) }
                }
                PlayerSheetRoute.DANMAKU -> {
                    val state by panelStates.danmaku.collectAsStateWithLifecycle()
                    state?.let {
                        DanmakuPanelContent(
                            state = it,
                            callbacks = callbacks,
                            onOpenDanmakuSearch = { onSelectTab(PlayerSheetRoute.DANMAKU_SEARCH) },
                            onOpenDanmakuService = { onSelectTab(PlayerSheetRoute.DANMAKU_SERVICE) },
                        )
                    }
                }
                PlayerSheetRoute.DANMAKU_SEARCH -> {
                    val state by panelStates.danmaku.collectAsStateWithLifecycle()
                    state?.let {
                        DanmakuSearchPanelContent(
                            state = it,
                            callbacks = callbacks,
                            onSelected = { onSelectTab(PlayerSheetRoute.DANMAKU) },
                            onOpenDanmakuService = { onSelectTab(PlayerSheetRoute.DANMAKU_SERVICE) },
                        )
                    }
                }
                PlayerSheetRoute.DANMAKU_SERVICE -> {
                    val state by panelStates.danmaku.collectAsStateWithLifecycle()
                    state?.let {
                        DanmakuServicePanelContent(
                            state = it,
                            callbacks = callbacks,
                            onSaved = { onSelectTab(PlayerSheetRoute.DANMAKU) },
                        )
                    }
                }
                PlayerSheetRoute.SPEED -> {
                    val state by panelStates.speed.collectAsStateWithLifecycle()
                    state?.let { SpeedSettingsPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.SLEEP_TIMER -> {
                    val state by panelStates.sleepTimer.collectAsStateWithLifecycle()
                    state?.let { SleepTimerPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.STATS_INFO -> {
                    val state by panelStates.statsInfo.collectAsStateWithLifecycle()
                    state?.let { MediaInfoStatsPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.PLAYLIST -> {
                    val state by panelStates.playlist.collectAsStateWithLifecycle()
                    state?.let { PlaylistPanelContent(it, callbacks) }
                }
                PlayerSheetRoute.CHAPTERS -> {
                    val state by panelStates.chapters.collectAsStateWithLifecycle()
                    state?.let { ChaptersPanelContent(it, callbacks) }
                }
            }
        }
    }
}

/** Maps routes to the shared centered top bar [SheetToolHeader] and its contextual actions. */
@Composable
private fun SheetRouteToolHeader(
    route: PlayerSheetRoute,
    panelStates: PlayerSheetPanelStates,
    callbacks: PlayerSheetCallbacks,
) {
    var actionLabel: String? = null
    var onActionClick: (() -> Unit)? = null
    var statusText: String? = null

    when (route) {
        PlayerSheetRoute.QUALITY -> {
            val state by panelStates.quality.collectAsStateWithLifecycle()
            statusText = currentEditionShortLabel(state?.editions.orEmpty())
        }
        PlayerSheetRoute.SPEED -> {
            val state by panelStates.speed.collectAsStateWithLifecycle()
            val baseline = state?.speedBaseline ?: 1.0f
            val modified = abs((state?.currentSpeed ?: baseline) - baseline) >= 0.01f
            actionLabel = if (modified) stringResource(R.string.speed_reset) else null
            onActionClick = if (modified) { { callbacks.onSelectSpeed(baseline) } } else null
        }
        PlayerSheetRoute.SLEEP_TIMER -> {
            val state by panelStates.sleepTimer.collectAsStateWithLifecycle()
            statusText = state?.takeIf { it.mode !is SleepTimerMode.Off }?.let {
                formatSleepTimerBadge(it.mode, it.secondsRemaining)
            }
        }
        else -> Unit
    }

    SheetToolHeader(
        title = stringResource(route.titleRes),
        actionLabel = actionLabel,
        onActionClick = onActionClick,
        statusText = statusText,
    )
}
