package dev.gyro.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
internal fun BrowserFindBar(
    query: String,
    activeMatch: Int,
    matchCount: Int,
    onQueryChange: (String) -> Unit,
    onFindPrev: () -> Unit,
    onFindNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textFieldState = rememberTextFieldState(initialText = query)
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos {}
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { updated ->
            onQueryChange(updated)
        }
    }

    val hasQuery = textFieldState.text.isNotEmpty()
    val hasMatches = matchCount > 0
    val counterText = when {
        !hasQuery -> ""
        matchCount == 0 -> stringResource(R.string.browser_find_no_matches)
        else -> "${activeMatch.coerceIn(1, matchCount)} / $matchCount"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(GyroColors.TopBarBackground)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .height(42.dp),
            shape = CircleShape,
            color = GyroColors.PanelCardElevated,
            border = BorderStroke(1.dp, GyroColors.Primary),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Search,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(16.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (textFieldState.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.browser_find_hint),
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
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        onKeyboardAction = KeyboardActionHandler {
                            if (hasMatches) onFindNext()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }
                if (counterText.isNotEmpty()) {
                    Text(
                        text = counterText,
                        style = GyroTypography.Caption,
                        color = if (hasMatches) GyroColors.TextSecondary else GyroColors.TextMuted,
                        maxLines = 1,
                    )
                }
                if (hasQuery) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable { textFieldState.clearText() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = GyroIcons.Close,
                            contentDescription = stringResource(R.string.browser_clear_url),
                            tint = GyroColors.TextMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
        IconButton(
            onClick = onFindPrev,
            enabled = hasMatches,
        ) {
            Icon(
                imageVector = GyroIcons.ArrowUpward,
                contentDescription = stringResource(R.string.browser_find_prev),
                tint = if (hasMatches) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(19.dp),
            )
        }
        IconButton(
            onClick = onFindNext,
            enabled = hasMatches,
        ) {
            Icon(
                imageVector = GyroIcons.ArrowDownward,
                contentDescription = stringResource(R.string.browser_find_next),
                tint = if (hasMatches) GyroColors.TextPrimary else GyroColors.TextMuted,
                modifier = Modifier.size(19.dp),
            )
        }
        IconButton(
            onClick = onClose,
        ) {
            Icon(
                imageVector = GyroIcons.Close,
                contentDescription = stringResource(R.string.action_close),
                tint = GyroColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
