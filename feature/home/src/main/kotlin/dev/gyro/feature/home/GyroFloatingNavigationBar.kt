package dev.gyro.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.LocalGyroExpressive
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.CombinedInteractionSource
import dev.gyro.core.designsystem.component.control.aquamorphicPress
import dev.gyro.core.designsystem.component.control.aquamorphicShadow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.feature.home.HomeTab

@Composable
fun GyroFloatingNavigationBar(
    currentTab: HomeTab,
    onTabSelected: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (GyroColors.IsDark) {
        GyroColors.SurfaceVariant
    } else {
        GyroColors.Surface
    }

    val localInteraction = remember { MutableInteractionSource() }
    val networkInteraction = remember { MutableInteractionSource() }
    val playlistInteraction = remember { MutableInteractionSource() }
    val dockInteraction = remember(localInteraction, networkInteraction, playlistInteraction) {
        CombinedInteractionSource(localInteraction, networkInteraction, playlistInteraction)
    }

    val navModifier = modifier
        .wrapContentWidth()
        .height(60.dp)
        .widthIn(min = 212.dp, max = 360.dp)
        .aquamorphicPress(
            interactionSource = dockInteraction,
            pressedScale = 0.95f,
        )
        .aquamorphicShadow(
            shape = CircleShape,
            isDark = GyroColors.IsDark,
        )

    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = GyroColors.TextPrimary,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = null,
        modifier = navModifier,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 10.dp),
        ) {
            GyroFloatingNavItem(
                selectedIcon = GyroIcons.Folder,
                unselectedIcon = GyroIcons.FolderOutline,
                label = stringResource(R.string.home_tab_local),
                isSelected = currentTab == HomeTab.LOCAL,
                interactionSource = localInteraction,
                onClick = { onTabSelected(HomeTab.LOCAL) },
            )

            GyroFloatingNavItem(
                selectedIcon = GyroIcons.Cloud,
                unselectedIcon = GyroIcons.CloudOutline,
                label = stringResource(R.string.home_tab_network),
                isSelected = currentTab == HomeTab.NETWORK,
                interactionSource = networkInteraction,
                onClick = { onTabSelected(HomeTab.NETWORK) },
            )

            GyroFloatingNavItem(
                selectedIcon = GyroIcons.Subscriptions,
                unselectedIcon = GyroIcons.SubscriptionsOutline,
                label = stringResource(R.string.home_tab_playlist),
                isSelected = currentTab == HomeTab.PLAYLIST,
                interactionSource = playlistInteraction,
                onClick = { onTabSelected(HomeTab.PLAYLIST) },
            )
        }
    }
}

@Composable
private fun GyroFloatingNavItem(
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    isSelected: Boolean,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconColor by animateColorAsState(
        targetValue = if (isSelected) GyroColors.Primary else GyroColors.TextSecondary,
        animationSpec = GyroMotion.fastEffectsSpec(),
        label = "floating_nav_icon_color",
    )

    val textColor by animateColorAsState(
        targetValue = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
        animationSpec = GyroMotion.fastEffectsSpec(),
        label = "floating_nav_text_color",
    )

    val itemModifier = modifier
        .fillMaxHeight()
        .defaultMinSize(minWidth = 60.dp)
        .clip(CircleShape)
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        )
        .padding(horizontal = 4.dp)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = itemModifier,
    ) {
        val isExpressive = LocalGyroExpressive.current
        AnimatedContent(
            targetState = isSelected,
            transitionSpec = {
                if (isExpressive) {
                    (fadeIn(animationSpec = tween(durationMillis = 150)) +
                        scaleIn(
                            initialScale = 0.82f,
                            animationSpec = GyroMotion.expressiveSpatialSpec(),
                        ))
                        .togetherWith(fadeOut(animationSpec = tween(durationMillis = 120)))
                } else {
                    fadeIn(animationSpec = tween(durationMillis = 150))
                        .togetherWith(fadeOut(animationSpec = tween(durationMillis = 150)))
                }
            },
            label = "nav_icon_fade",
            modifier = Modifier.size(26.dp),
        ) { selected ->
            Icon(
                imageVector = if (selected) selectedIcon else unselectedIcon,
                contentDescription = label,
                tint = iconColor,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            letterSpacing = 0.2.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}
