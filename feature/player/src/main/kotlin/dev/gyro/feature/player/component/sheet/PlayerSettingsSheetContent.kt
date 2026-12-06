package dev.gyro.feature.player.component.sheet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.player.component.sheet.panels.AbLoopSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.AudioEffectsSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.AudioSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.AudioSyncOutputSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.ChaptersPanelContent
import dev.gyro.feature.player.component.sheet.panels.MediaInfoStatsPanelContent
import dev.gyro.feature.player.component.sheet.panels.OnlineSubtitleSearchPanelContent
import dev.gyro.feature.player.component.sheet.panels.PlaylistPanelContent
import dev.gyro.feature.player.component.sheet.panels.SecondarySubtitleSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SettingsHubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SkipCalibrationPanelContent
import dev.gyro.feature.player.component.sheet.panels.SpeedSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleDelaySubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleFontsEncodingSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleSettingsPanelContent
import dev.gyro.feature.player.component.sheet.panels.SubtitleStyleSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoColorSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoDecoderSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoEnhanceSubPanelContent
import dev.gyro.feature.player.component.sheet.panels.VideoSettingsPanelContent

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
    val isRootSettings = selectedTab == PlayerSheetRoute.SETTINGS_HUB

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        if (!isRootSettings) {
            SheetSubPageHeader(
                title = stringResource(selectedTab.titleRes),
                canNavigateBack = canNavigateBack,
                onNavigateBack = onNavigateBack,
                onDismiss = onDismiss,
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
                PlayerSheetRoute.VIDEO -> VideoSettingsPanelContent(state, callbacks, onSelectTab)
                PlayerSheetRoute.VIDEO_ENHANCE -> VideoEnhanceSubPanelContent(state, callbacks)
                PlayerSheetRoute.VIDEO_COLOR -> VideoColorSubPanelContent(state, callbacks)
                PlayerSheetRoute.VIDEO_DECODER -> VideoDecoderSubPanelContent(state, callbacks)
                PlayerSheetRoute.AUDIO -> AudioSettingsPanelContent(state, callbacks, onSelectTab)
                PlayerSheetRoute.AUDIO_EFFECTS -> AudioEffectsSubPanelContent(state, callbacks)
                PlayerSheetRoute.AUDIO_SYNC_OUTPUT -> AudioSyncOutputSubPanelContent(state, callbacks)
                PlayerSheetRoute.SUBTITLES -> SubtitleSettingsPanelContent(state, callbacks, onSelectTab)
                PlayerSheetRoute.SUBTITLE_SECONDARY -> SecondarySubtitleSubPanelContent(state, callbacks)
                PlayerSheetRoute.SUBTITLE_STYLE -> SubtitleStyleSubPanelContent(state, callbacks)
                PlayerSheetRoute.SUBTITLE_DELAY -> SubtitleDelaySubPanelContent(state, callbacks)
                PlayerSheetRoute.SUBTITLE_FONTS_ENCODING -> SubtitleFontsEncodingSubPanelContent(state, callbacks)
                PlayerSheetRoute.ONLINE_SUBTITLES -> OnlineSubtitleSearchPanelContent(state, callbacks)
                PlayerSheetRoute.SPEED -> SpeedSettingsPanelContent(state, callbacks)
                PlayerSheetRoute.AB_LOOP -> AbLoopSubPanelContent(state, callbacks)
                PlayerSheetRoute.SKIP -> SkipCalibrationPanelContent(state, callbacks, onDismiss)
                PlayerSheetRoute.STATS_INFO -> MediaInfoStatsPanelContent(state, callbacks)
                PlayerSheetRoute.PLAYLIST -> PlaylistPanelContent(state, callbacks)
                PlayerSheetRoute.CHAPTERS -> ChaptersPanelContent(state, callbacks)
            }
        }
    }
}

@Composable
private fun SheetSubPageHeader(
    title: String,
    canNavigateBack: Boolean,
    onNavigateBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (canNavigateBack) 8.dp else 16.dp,
                end = 8.dp,
                top = 6.dp,
                bottom = 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canNavigateBack) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(start = if (canNavigateBack) 4.dp else 0.dp),
        )

        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Close,
                contentDescription = stringResource(R.string.action_cancel),
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
