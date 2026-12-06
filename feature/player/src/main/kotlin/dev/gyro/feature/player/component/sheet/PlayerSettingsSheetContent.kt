package dev.gyro.feature.player.component.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.panels.AbLoopSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.AudioSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent
import dev.gyro.feature.player.component.sheet.panels.MediaInfoStatsPanelContent
import dev.gyro.feature.player.component.sheet.panels.OnlineSubtitleSearchPanelContent
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent
import dev.gyro.feature.player.component.sheet.panels.SettingsHubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SkipCalibrationPanelContent
import dev.gyro.feature.player.component.sheet.panels.SleepTimerPanelContent
import dev.gyro.feature.player.component.sheet.panels.SpeedSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.formatSleepTimerBadge
import kotlin.math.abs

private data class SheetNavFrame(
    val route: PlayerSheetRoute,
    val depth: Int,
)

/**
 * 无 Modal 容器的抽屉内容体（预览与测试可直接复用）。
 */
@Composable
fun PlayerSettingsSheetContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    initialTab: PlayerSheetRoute = PlayerSheetRoute.SETTINGS_HUB,
    onDismiss: () -> Unit = {},
) {
    val nav = rememberSheetNavState(initialTab)
    PlayerSettingsSheetContent(
        state = state,
        callbacks = callbacks,
        selectedTab = nav.current,
        backStackDepth = nav.depth,
        canNavigateBack = nav.canGoBack,
        onSelectTab = nav::push,
        onNavigateBack = { if (!nav.goBack()) onDismiss() },
        onDismiss = onDismiss,
    )
}

@Composable
fun PlayerSettingsSheetContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    selectedTab: PlayerSheetRoute,
    onSelectTab: (PlayerSheetRoute) -> Unit,
    onNavigateBack: () -> Unit,
    backStackDepth: Int = 1,
    canNavigateBack: Boolean = backStackDepth > 1,
    onDismiss: () -> Unit = {},
) {
    val usesBiliZeroHeader = selectedTab == PlayerSheetRoute.SETTINGS_HUB ||
        selectedTab == PlayerSheetRoute.VIDEO ||
        selectedTab == PlayerSheetRoute.AUDIO ||
        selectedTab == PlayerSheetRoute.SUBTITLES

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        if (!usesBiliZeroHeader) {
            SheetToolHeader(
                route = selectedTab,
                state = state,
                callbacks = callbacks,
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        AnimatedContent(
            targetState = SheetNavFrame(route = selectedTab, depth = backStackDepth),
            transitionSpec = {
                if (isBackTransition(initialState.depth, targetState.depth)) {
                    (slideInHorizontally(animationSpec = tween(180)) { -it / 3 } + fadeIn(animationSpec = tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(160)) { it } + fadeOut(animationSpec = tween(140)))
                } else {
                    (slideInHorizontally(animationSpec = tween(180)) { it } + fadeIn(animationSpec = tween(180)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(160)) { -it / 3 } + fadeOut(animationSpec = tween(140)))
                }
            },
            label = "SheetPanelTransition",
        ) { frame ->
            when (frame.route) {
                PlayerSheetRoute.SETTINGS_HUB -> SettingsHubPanelContent(
                    state = state,
                    callbacks = callbacks,
                    onNavigate = onSelectTab,
                )
                PlayerSheetRoute.VIDEO -> VideoSettingsPanelContent(state, callbacks)
                PlayerSheetRoute.AUDIO -> AudioSettingsPanelContent(state, callbacks)
                PlayerSheetRoute.SUBTITLES -> SubtitleSettingsPanelContent(state, callbacks)
                PlayerSheetRoute.ONLINE_SUBTITLES -> OnlineSubtitleSearchPanelContent(state, callbacks)
                PlayerSheetRoute.SPEED -> SpeedSettingsPanelContent(state, callbacks)
                PlayerSheetRoute.SLEEP_TIMER -> SleepTimerPanelContent(state, callbacks)
                PlayerSheetRoute.AB_LOOP -> AbLoopSubPanelContent(state, callbacks)
                PlayerSheetRoute.SKIP -> SkipCalibrationPanelContent(state, callbacks, onDismiss)
                PlayerSheetRoute.STATS_INFO -> MediaInfoStatsPanelContent(state, callbacks)
                PlayerSheetRoute.PLAYLIST -> PlaylistPanelContent(state, callbacks)
                PlayerSheetRoute.CHAPTERS -> ChaptersPanelContent(state, callbacks)
            }
        }
    }
}

/**
 * 单一工具页轻量顶栏：居中标题 + 右侧情境操作或实时状态，无返回键、无冗余 × 关闭键。
 */
@Composable
private fun SheetToolHeader(
    route: PlayerSheetRoute,
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val actionLabel: String?
    val onActionClick: (() -> Unit)?
    val statusText: String?

    when (route) {
        PlayerSheetRoute.SPEED -> {
            val modified = abs(state.currentSpeed - 1.0f) >= 0.01f
            actionLabel = if (modified) stringResource(R.string.speed_reset) else null
            onActionClick = if (modified) { { callbacks.onSelectSpeed(1.0f) } } else null
            statusText = null
        }
        PlayerSheetRoute.AB_LOOP -> {
            val hasPoints = state.abLoopASeconds >= 0 || state.abLoopBSeconds >= 0
            actionLabel = if (hasPoints) stringResource(PlayerR.string.sheet_action_clear) else null
            onActionClick = if (hasPoints) callbacks.onClearAbLoop else null
            statusText = null
        }
        PlayerSheetRoute.SKIP -> {
            val hasSkip = state.skipProfile != null
            actionLabel = if (hasSkip) stringResource(PlayerR.string.sheet_action_clear) else null
            onActionClick = if (hasSkip) callbacks.onClearSkipCalibration else null
            statusText = null
        }
        PlayerSheetRoute.SLEEP_TIMER -> {
            actionLabel = null
            onActionClick = null
            statusText = if (state.sleepTimerMode !is SleepTimerMode.Off) {
                formatSleepTimerBadge(state)
            } else {
                null
            }
        }
        else -> {
            actionLabel = null
            onActionClick = null
            statusText = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .padding(horizontal = GyroDimens.ContentInset),
    ) {
        Text(
            text = stringResource(route.titleRes),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextPrimary,
            modifier = Modifier.align(Alignment.Center),
        )

        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onActionClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        } else if (!statusText.isNullOrBlank()) {
            Text(
                text = statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}
