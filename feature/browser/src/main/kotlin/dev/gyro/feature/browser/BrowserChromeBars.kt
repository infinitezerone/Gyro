package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography

internal const val SHARED_OMNIBOX_KEY = "browser-omnibox"

@Composable
internal fun BrowserOmniboxTopBar(
    addressBarText: String,
    currentUrl: String,
    currentTitle: String,
    isLoading: Boolean,
    isDesktopMode: Boolean,
    isEditing: Boolean,
    onAddressChange: (String) -> Unit,
    onAddressFocusChange: (Boolean) -> Unit,
    onRequestEdit: () -> Unit,
    onAddressCancel: () -> Unit,
    onAddressSubmit: () -> Unit,
    onRefreshOrStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    omniboxModifier: Modifier = Modifier,
    focusRequestToken: Int = 0,
) {
    val focusRequester = remember { FocusRequester() }
    val textFieldState = rememberTextFieldState(initialText = addressBarText)
    var lastSyncedExternal by remember { mutableStateOf(addressBarText) }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            if (current != lastSyncedExternal) {
                lastSyncedExternal = current
                onAddressChange(current)
            }
        }
    }

    LaunchedEffect(addressBarText, isEditing) {
        if (!isEditing && textFieldState.text.toString() != addressBarText) {
            lastSyncedExternal = addressBarText
            textFieldState.setTextAndPlaceCursorAtEnd(addressBarText)
        }
    }

    LaunchedEffect(isEditing, focusRequestToken) {
        if (isEditing) {
            val seed = addressBarText.ifBlank { currentUrl }
            lastSyncedExternal = seed
            textFieldState.edit {
                replace(0, length, seed)
                selectAll()
            }
            if (seed != addressBarText) {
                onAddressChange(seed)
            }
            withFrameNanos {}
            runCatching { focusRequester.requestFocus() }
        }
    }

    val hasUrl = currentUrl.isNotBlank()
    val isHttps = isHttpsUrl(currentUrl)
    val displayDomain = formatDisplayDomain(currentUrl)
    val hasRealTitle = currentTitle.isNotBlank() &&
        !currentTitle.equals(displayDomain, ignoreCase = true) &&
        !isHttpUrl(currentTitle)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(
                start = 12.dp,
                end = if (isEditing || !hasUrl) 8.dp else 4.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            Surface(
                modifier = omniboxModifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isEditing) {
                        onRequestEdit()
                    },
                shape = CircleShape,
                color = GyroColors.PanelCardElevated,
                border = BorderStroke(
                    width = if (isEditing) 1.dp else GyroDimens.HairlineBorder,
                    color = if (isEditing) GyroColors.Primary else GyroColors.PanelBorder,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 14.dp, end = if (isEditing) 6.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val (leadingIcon, leadingTint, leadingDesc) = when {
                        isEditing -> Triple(GyroIcons.Search, GyroColors.PrimaryLight, null)
                        !hasUrl -> Triple(GyroIcons.Search, GyroColors.TextMuted, null)
                        isHttps -> Triple(
                            GyroIcons.Lock,
                            GyroColors.AccentGreenStrong,
                            stringResource(R.string.browser_security_https),
                        )
                        else -> Triple(
                            GyroIcons.Info,
                            GyroColors.Secondary,
                            stringResource(R.string.browser_security_http),
                        )
                    }
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = leadingDesc,
                        tint = leadingTint,
                        modifier = Modifier.size(16.dp),
                    )

                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (!isEditing && hasUrl) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = if (hasRealTitle) currentTitle else displayDomain,
                                    style = GyroTypography.Body.copy(
                                        fontWeight = FontWeight.Medium,
                                        lineHeight = if (hasRealTitle) 16.sp else GyroTypography.Body.lineHeight,
                                    ),
                                    color = GyroColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hasRealTitle && displayDomain.isNotEmpty()) {
                                    Text(
                                        text = displayDomain,
                                        style = GyroTypography.Badge,
                                        color = GyroColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else if (textFieldState.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.browser_url_hint),
                                style = GyroTypography.Body,
                                color = GyroColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        BasicTextField(
                            state = textFieldState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = GyroTypography.Body.copy(color = GyroColors.TextPrimary),
                            cursorBrush = SolidColor(GyroColors.Primary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                            onKeyboardAction = KeyboardActionHandler { onAddressSubmit() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (isEditing) 1f else 0f)
                                .focusRequester(focusRequester)
                                .onFocusChanged { state ->
                                    onAddressFocusChange(state.isFocused)
                                },
                        )
                    }

                    if (isEditing && textFieldState.text.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable { textFieldState.clearText() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = GyroIcons.Close,
                                contentDescription = stringResource(R.string.browser_clear_url),
                                tint = GyroColors.TextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else if (!isEditing && isDesktopMode && hasUrl) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.14f))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "PC",
                                style = GyroTypography.Badge,
                                color = GyroColors.PrimaryLight,
                            )
                        }
                    }
                }
            }
        }

        if (isEditing) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onAddressCancel)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = GyroTypography.RowTitle,
                    color = GyroColors.PrimaryLight,
                    maxLines = 1,
                )
            }
        } else if (hasUrl) {
            IconButton(
                onClick = onRefreshOrStopClick,
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = if (isLoading) GyroIcons.Close else GyroIcons.Refresh,
                    contentDescription = stringResource(
                        if (isLoading) R.string.browser_stop else R.string.browser_refresh,
                    ),
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
internal fun BrowserBottomToolbar(
    canGoBack: Boolean,
    canGoForward: Boolean,
    tabCount: Int,
    sniffedCount: Int,
    isDesktopMode: Boolean,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onOpenSnifferSheet: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onOpenMenuSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = onBackClick, enabled = canGoBack) {
            Icon(
                imageVector = GyroIcons.Back,
                contentDescription = stringResource(R.string.browser_back),
                tint = if (canGoBack) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onForwardClick, enabled = canGoForward) {
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = stringResource(R.string.browser_forward),
                tint = if (canGoForward) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        SnifferToolbarPill(
            sniffedCount = sniffedCount,
            onClick = onOpenSnifferSheet,
        )
        IconButton(onClick = onOpenTabsSheet) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .border(1.5.dp, GyroColors.TextPrimary, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tabCount.coerceAtLeast(1).toString(),
                    style = GyroTypography.Badge,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                )
            }
        }
        IconButton(onClick = onOpenMenuSheet) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.browser_menu),
                    tint = GyroColors.TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
                if (isDesktopMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-2).dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(GyroColors.PrimaryLight),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SnifferToolbarPill(
    sniffedCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = sniffedCount > 0
    val containerColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.16f)
    } else {
        GyroColors.PanelCardElevated
    }
    val borderColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.55f)
    } else {
        GyroColors.PanelBorder
    }
    val contentTint = if (active) GyroColors.PrimaryLight else GyroColors.TextSecondary

    Surface(
        modifier = modifier
            .height(34.dp)
            .widthIn(min = 66.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(
            width = if (active) 1.dp else GyroDimens.HairlineBorder,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (active) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(
                imageVector = GyroIcons.Movie,
                contentDescription = stringResource(R.string.browser_sniffer_title),
                tint = contentTint,
                modifier = Modifier.size(17.dp),
            )
            if (active) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(GyroColors.Primary)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (sniffedCount > 99) "99+" else sniffedCount.toString(),
                        style = GyroTypography.Badge,
                        color = GyroColors.OnPrimary,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.browser_sniffer_pill_label),
                    style = GyroTypography.Caption,
                    color = contentTint,
                    maxLines = 1,
                )
            }
        }
    }
}
