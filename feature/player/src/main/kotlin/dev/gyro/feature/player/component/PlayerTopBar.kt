package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroCapsuleContainer
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.HwdecMode
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.core.designsystem.icon.GyroIcons

/**
 * Top navigation and quick entry bar (PlayerTopBar).
 *
 * - Immersive transparent top bar inside the top gradient scrim, no hard floating capsule frame;
 * - Portrait: back + title (adaptive, middle ellipsis) + vertical three-dot menu (minimal, no PiP);
 * - Landscape: back + title + decode mode capsule + system status + PiP + horizontal three-dot menu.
 */
@Composable
fun PlayerTopBar(
    title: String,
    isLandscape: Boolean,
    onBack: () -> Unit,
    onEnterPiP: () -> Unit,
    onOpenSheetTab: (PlayerSheetRoute) -> Unit,
    modifier: Modifier = Modifier,
    landscapeHorizontalInset: Dp = if (isLandscape) rememberLandscapeHorizontalInset() else 0.dp,
    hdrFormat: String = "",
    hwdecMode: HwdecMode = HwdecMode.HARDWARE_DIRECT,
    showDecoderBadge: Boolean = true,
    onSelectHwdec: (HwdecMode) -> Unit = {},
    onDecoderMenuExpandedChange: (Boolean) -> Unit = {},
    onCast: () -> Unit = {},
    isCasting: Boolean = false,
) {
    val rowHeight = if (isLandscape) 44.dp else 48.dp
    val buttonSize = if (isLandscape) LandscapeActionButtonSize else 44.dp

    val windowWidthDp = rememberGyroWindowMetrics().widthDp
    val availableWidth = if (isLandscape) {
        (windowWidthDp - (landscapeHorizontalInset + LandscapeBarHorizontalExtra) * 2).coerceAtLeast(0.dp)
    } else {
        windowWidthDp
    }
    val showDecoderInTopBar = showDecoderBadge && availableWidth >= 440.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isLandscape) {
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.displayCutout
                                .union(WindowInsets.statusBars)
                                .only(WindowInsetsSides.Top)
                        )
                        .padding(
                            start = landscapeHorizontalInset + LandscapeBarHorizontalExtra,
                            end = landscapeHorizontalInset + LandscapeBarHorizontalExtra,
                            top = LandscapeTopBarTopPadding,
                            bottom = 4.dp
                        )
                } else {
                    Modifier
                        .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Back button: touch target >= 48dp, pure white with no shadow
            GyroCircleActionButton(
                onClick = onBack,
                icon = GyroIcons.Back,
                contentDescription = stringResource(R.string.action_back),
                size = buttonSize,
                iconSize = if (isLandscape) 22.dp else 24.dp,
                containerColor = Color.Transparent,
                contentColor = Color.White,
                border = null,
                hasDiffuseShadow = false
            )

            if (isLandscape) {
                Spacer(modifier = Modifier.width(6.dp))
            }

            // Video title (vertically centered with text shadow for readability; middle ellipsis keeps trailing episode info)
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title.ifBlank { stringResource(R.string.player_default_title) },
                    style = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.85f),
                            blurRadius = 8f
                        )
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                if (hdrFormat.isNotBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    HdrBadge(format = hdrFormat)
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isLandscape) {
                // Landscape: decode mode capsule (auto-hidden in narrow windows) + cast + PiP + more.
                if (showDecoderInTopBar) {
                    DecoderModePill(
                        hwdecMode = hwdecMode,
                        onSelectHwdec = onSelectHwdec,
                        onMenuExpandedChange = onDecoderMenuExpandedChange,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }

                GyroCircleActionButton(
                    onClick = onCast,
                    icon = GyroIcons.Cast,
                    contentDescription = stringResource(R.string.cd_cast),
                    size = buttonSize,
                    iconSize = 23.dp,
                    containerColor = Color.Transparent,
                    contentColor = if (isCasting) GyroColors.PrimaryLight else Color.White,
                    border = null,
                    hasDiffuseShadow = false
                )
                Spacer(modifier = Modifier.width(2.dp))
                GyroCircleActionButton(
                    onClick = onEnterPiP,
                    icon = GyroIcons.Pip,
                    contentDescription = stringResource(R.string.cd_pip),
                    size = buttonSize,
                    iconSize = 25.dp,
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    border = null,
                    hasDiffuseShadow = false
                )
                Spacer(modifier = Modifier.width(2.dp))
                GyroCircleActionButton(
                    onClick = { onOpenSheetTab(PlayerSheetRoute.SETTINGS_HUB) },
                    icon = GyroIcons.More,
                    contentDescription = stringResource(R.string.cd_settings),
                    size = buttonSize,
                    iconSize = 26.dp,
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    border = null,
                    hasDiffuseShadow = false
                )
            } else {
                GyroCircleActionButton(
                    onClick = { onOpenSheetTab(PlayerSheetRoute.SETTINGS_HUB) },
                    icon = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.cd_settings),
                    size = buttonSize,
                    iconSize = 26.dp,
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    border = null,
                    hasDiffuseShadow = false
                )
            }
        }
    }
}

@Composable
fun HdrBadge(format: String, modifier: Modifier = Modifier) {
    val isDovi = format.contains("Dolby", ignoreCase = true)
    val text = if (isDovi) "VISION" else format
    val bgColor = if (isDovi) Color(0x33FFB300) else Color(0x2AFFFFFF)
    val textColor = if (isDovi) Color(0xFFFFC107) else Color(0xFFE0E0E0)
    val borderColor = if (isDovi) Color(0x66FFC107) else Color(0x40FFFFFF)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = bgColor,
        border = BorderStroke(0.5.dp, borderColor)
    ) {
        Text(
            text = text,
            style = TextStyle(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = textColor,
                letterSpacing = 0.5.sp
            ),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.5.dp)
        )
    }
}

@Composable
private fun DecoderModePill(
    hwdecMode: HwdecMode,
    onSelectHwdec: (HwdecMode) -> Unit,
    modifier: Modifier = Modifier,
    onMenuExpandedChange: (Boolean) -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            onMenuExpandedChange(false)
        }
    }
    val switchCd = stringResource(R.string.cd_decoder_mode)
    val badgeLabel = when (hwdecMode) {
        HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.hwdec_badge_hw)
        HwdecMode.HARDWARE_COPY -> stringResource(R.string.hwdec_badge_hw_plus)
        HwdecMode.SOFTWARE -> stringResource(R.string.hwdec_badge_sw)
    }
    val isSoftware = hwdecMode == HwdecMode.SOFTWARE
    val bgColor = if (isSoftware) Color(0x38FFB300) else Color(0x28FFFFFF)
    val textColor = if (isSoftware) Color(0xFFFFD54F) else Color.White.copy(alpha = 0.92f)
    val borderColor = if (isSoftware) Color(0x70FFC107) else Color(0x45FFFFFF)

    Box(modifier = modifier) {
        Surface(
            onClick = {
                menuExpanded = true
                onMenuExpandedChange(true)
            },
            shape = RoundedCornerShape(6.dp),
            color = bgColor,
            border = BorderStroke(0.6.dp, borderColor),
            modifier = Modifier.semantics {
                contentDescription = switchCd
                role = Role.Button
            },
        ) {
            Text(
                text = badgeLabel,
                style = TextStyle(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    letterSpacing = 0.3.sp,
                ),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = {
                menuExpanded = false
                onMenuExpandedChange(false)
            },
            containerColor = GyroPlayer.Tokens.sheetBackgroundTranslucent,
            border = BorderStroke(0.5.dp, GyroColors.OverlayStroke),
            modifier = Modifier.widthIn(min = 216.dp, max = 272.dp),
        ) {
            val options = listOf(
                Pair(
                    HwdecMode.HARDWARE_DIRECT,
                    "${stringResource(R.string.hwdec_badge_hw)} · ${stringResource(R.string.settings_hwdec_mediacodec)}",
                ),
                Pair(
                    HwdecMode.HARDWARE_COPY,
                    "${stringResource(R.string.hwdec_badge_hw_plus)} · ${stringResource(R.string.settings_hwdec_copy)}",
                ),
                Pair(
                    HwdecMode.SOFTWARE,
                    "${stringResource(R.string.hwdec_badge_sw)} · ${stringResource(R.string.settings_hwdec_sw)}",
                ),
            )
            options.forEach { (mode, title) ->
                val selected = mode == hwdecMode
                DropdownMenuItem(
                    onClick = {
                        menuExpanded = false
                        onMenuExpandedChange(false)
                        onSelectHwdec(mode)
                    },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = title,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) GyroColors.PrimaryLight else Color.White,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(
                                    imageVector = GyroIcons.Check,
                                    contentDescription = null,
                                    tint = GyroColors.PrimaryLight,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
