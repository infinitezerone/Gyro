package dev.gyro.core.designsystem.component.chrome

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.theme.LocalGyroExpressive

private val StandardCorner = RoundedCornerShape(16.dp)
private val PlayerPillCorner = RoundedCornerShape(999.dp)
private val ActionPillCorner = RoundedCornerShape(999.dp)

/**
 * Dual-persona global snackbar container:
 * - normal pages (`isPlayerStyle = false`): Material 3 Expressive inverse high-contrast bar
 * (dark surface in light mode, auto-lightened in dark mode) with semantic icon, light shadow and large-target capsule button;
 * - player pages (`isPlayerStyle = true`): restrained dark translucent HUD pill with a faint white border,
 * never a harsh bright block over a full-screen dark video.
 *
 * Both modes share one queue ([LocalSnackbarHostState]), spring enter/slide exit motion and swipe-to-dismiss.
 */
@Composable
fun GyroSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    isPlayerStyle: Boolean = false,
) {
    val expressive = LocalGyroExpressive.current
    val currentData = hostState.currentSnackbarData

    AnimatedContent(
        targetState = currentData,
        transitionSpec = {
            val enterOffset: (Int) -> Int = if (isPlayerStyle) {
                { it / 3 }
            } else {
                { it / 2 }
            }
            val enter = if (expressive && !isPlayerStyle) {
                slideInVertically(
                    animationSpec = spring(
                        dampingRatio = 0.72f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    initialOffsetY = enterOffset,
                ) + fadeIn(animationSpec = tween(180)) + scaleIn(
                    initialScale = 0.94f,
                    animationSpec = spring(
                        dampingRatio = 0.76f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            } else {
                slideInVertically(
                    animationSpec = tween(if (isPlayerStyle) 180 else 220),
                    initialOffsetY = enterOffset,
                ) + fadeIn(animationSpec = tween(if (isPlayerStyle) 160 else 180)) + scaleIn(
                    initialScale = 0.96f,
                    animationSpec = tween(if (isPlayerStyle) 180 else 200),
                )
            }
            val exit = slideOutVertically(
                animationSpec = tween(150),
                targetOffsetY = { it / 3 },
            ) + fadeOut(animationSpec = tween(120)) + scaleOut(
                targetScale = 0.96f,
                animationSpec = tween(140),
            )
            enter togetherWith exit
        },
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier,
        label = "GyroSnackbarHost",
    ) { data ->
        if (data != null) {
            key(data) {
                val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        if (value != SwipeToDismissBoxValue.Settled) {
                            data.dismiss()
                            true
                        } else {
                            false
                        }
                    },
                )
                SwipeToDismissBox(
                    state = dismissState,
                    backgroundContent = {},
                    enableDismissFromStartToEnd = true,
                    enableDismissFromEndToStart = true,
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isPlayerStyle) {
                            PlayerHudSnackbar(data = data)
                        } else {
                            ExpressiveSnackbar(data = data)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveSnackbar(data: SnackbarData) {
    val visuals = data.visuals
    val kind = (visuals as? GyroSnackbarVisuals)?.kind ?: SnackbarKind.RESULT
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = colorScheme.inverseSurface
    val contentColor = colorScheme.inverseOnSurface
    val iconTint = when (kind) {
        SnackbarKind.CONFIRM -> colorScheme.inversePrimary
        SnackbarKind.ERROR -> GyroColors.Error
        SnackbarKind.RESULT -> contentColor.copy(alpha = 0.86f)
    }
    val iconVector = when (kind) {
        SnackbarKind.CONFIRM -> GyroIcons.Check
        SnackbarKind.ERROR -> GyroIcons.Error
        SnackbarKind.RESULT -> GyroIcons.Info
    }

    Surface(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .widthIn(max = 520.dp),
        shape = StandardCorner,
        color = containerColor,
        border = BorderStroke(0.5.dp, contentColor.copy(alpha = 0.08f)),
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .padding(
                    start = 14.dp,
                    end = if (visuals.actionLabel != null) 8.dp else 16.dp,
                    top = 8.dp,
                    bottom = 8.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = iconVector,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = visuals.message,
                style = GyroTypography.Body,
                color = contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            visuals.actionLabel?.let { label ->
                Box(
                    modifier = Modifier
                        .clip(ActionPillCorner)
                        .background(colorScheme.inversePrimary.copy(alpha = 0.16f))
                        .clickable { data.performAction() }
                        .defaultMinSize(minHeight = 34.dp)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = GyroTypography.Body,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.inversePrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerHudSnackbar(data: SnackbarData) {
    val visuals = data.visuals
    val kind = (visuals as? GyroSnackbarVisuals)?.kind ?: SnackbarKind.RESULT
    val iconTint = when (kind) {
        SnackbarKind.ERROR -> GyroColors.Error
        SnackbarKind.CONFIRM, SnackbarKind.RESULT -> Color.White.copy(alpha = 0.88f)
    }
    val iconVector = when (kind) {
        SnackbarKind.CONFIRM -> GyroIcons.Check
        SnackbarKind.ERROR -> GyroIcons.Error
        SnackbarKind.RESULT -> GyroIcons.Info
    }

    Surface(
        modifier = Modifier
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .widthIn(max = 440.dp),
        shape = PlayerPillCorner,
        color = Color.Black.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .padding(
                    start = 14.dp,
                    end = if (visuals.actionLabel != null) 6.dp else 16.dp,
                    top = 6.dp,
                    bottom = 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = iconVector,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = visuals.message,
                style = GyroTypography.Body,
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            visuals.actionLabel?.let { label ->
                Box(
                    modifier = Modifier
                        .clip(ActionPillCorner)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { data.performAction() }
                        .defaultMinSize(minHeight = 30.dp)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = GyroTypography.Body,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
