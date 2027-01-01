package dev.gyro.core.designsystem.component.control
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.autofill.contentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import kotlinx.coroutines.delay

private val FieldShape = RoundedCornerShape(14.dp)

/** Tapping empty space clears focus and hides the soft keyboard without affecting child clicks or scrolling. */
@Composable
fun Modifier.clearFocusOnTap(): Modifier {
    val focusManager = LocalFocusManager.current
    return pointerInput(focusManager) {
        detectTapGestures(onTap = { focusManager.clearFocus() })
    }
}

/**
 * Unified soft-filled input field (based on Compose Foundation [TextFieldState]):
 * external label + clear border + focus/error states + built-in clear, native [BasicSecureTextField] password toggle, and focus/IME navigation support.
 */
@Composable
fun GyroTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    errorText: String? = null,
    isError: Boolean = errorText != null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isPassword: Boolean = false,
    showClearButton: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    /** Declares the field content type (e.g. [ContentType.Username]) so autofill and password managers can recognize and fill credentials. */
    contentType: ContentType? = null,
    focusRequester: FocusRequester? = null,
    onFocusLost: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    autoFocusDelayMs: Long = 0L,
    inputTransformation: InputTransformation? = null,
    outputTransformation: OutputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    textStyle: TextStyle = TextStyle(fontSize = 14.5.sp, lineHeight = 20.sp),
) {
    var isFocused by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val resolvedFocusRequester = remember(focusRequester, autoFocus) {
        focusRequester ?: if (autoFocus) FocusRequester() else null
    }
    if (autoFocus && resolvedFocusRequester != null) {
        LaunchedEffect(resolvedFocusRequester) {
            if (autoFocusDelayMs > 0L) delay(autoFocusDelayMs)
            runCatching { resolvedFocusRequester.requestFocus() }
        }
    }
    LaunchedEffect(isFocused, imeBottomPx) {
        if (isFocused && imeBottomPx > 0) {
            delay(60L)
            bringIntoViewRequester.bringIntoView()
        }
    }
    val resolvedKeyboardAction = remember(onKeyboardAction, keyboardOptions.imeAction, focusManager) {
        onKeyboardAction ?: when (keyboardOptions.imeAction) {
            ImeAction.Next -> KeyboardActionHandler { focusManager.moveFocus(FocusDirection.Down) }
            ImeAction.Done -> KeyboardActionHandler { focusManager.clearFocus() }
            else -> null
        }
    }

    val idleBorderColor = GyroColors.TextPrimary.copy(alpha = 0.14f)
    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> GyroColors.Error
            isFocused -> GyroColors.Primary
            else -> idleBorderColor
        },
        animationSpec = tween(durationMillis = 150),
        label = "gyroTextFieldBorder",
    )
    val borderWidth = if (isFocused || isError) 1.5.dp else 1.dp
    val baseContainerColor = when {
        GyroColors.IsDark -> GyroColors.PanelCardElevated
        isFocused -> GyroColors.Surface
        else -> GyroColors.Background
    }
    // Preserve baseContainerColor's alpha (e.g. translucent sheet tokens like White @ 13%)
    // instead of forcing alpha = 1f, which would turn dark-sheet inputs into solid white.
    val containerColor = if (enabled) {
        baseContainerColor
    } else {
        baseContainerColor.copy(alpha = baseContainerColor.alpha * 0.55f)
    }
    val effectiveTextColor = if (enabled) GyroColors.TextPrimary else GyroColors.TextMuted

    val lineLimits = remember(singleLine, minLines, maxLines) {
        if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            val safeMin = minLines.coerceAtLeast(1)
            val safeMax = maxLines.coerceAtLeast(safeMin)
            TextFieldLineLimits.MultiLine(minHeightInLines = safeMin, maxHeightInLines = safeMax)
        }
    }

    val fieldModifier = Modifier
        .fillMaxWidth()
        .then(if (contentType != null) Modifier.contentType(contentType) else Modifier)
        .then(if (resolvedFocusRequester != null) Modifier.focusRequester(resolvedFocusRequester) else Modifier)
        .onFocusChanged {
            if (hadFocus && !it.isFocused) onFocusLost?.invoke()
            hadFocus = it.isFocused
            isFocused = it.isFocused
        }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isError) GyroColors.Error else GyroColors.TextSecondary,
                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
            )
        }

        val centerVertically = singleLine || minLines <= 1
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 46.dp)
                .clip(FieldShape)
                .background(containerColor)
                .border(width = borderWidth, color = borderColor, shape = FieldShape)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = if (centerVertically) Alignment.CenterVertically else Alignment.Top,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = if (centerVertically) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (state.text.isEmpty() && !placeholder.isNullOrBlank()) {
                    Text(
                        text = placeholder,
                        style = textStyle.copy(color = GyroColors.TextMuted),
                        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                        overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                    )
                }
                if (isPassword) {
                    BasicSecureTextField(
                        state = state,
                        enabled = enabled,
                        textObfuscationMode = if (passwordVisible) {
                            TextObfuscationMode.Visible
                        } else {
                            TextObfuscationMode.RevealLastTyped
                        },
                        textStyle = textStyle.copy(color = effectiveTextColor),
                        cursorBrush = SolidColor(GyroColors.Primary),
                        inputTransformation = inputTransformation,
                        keyboardOptions = keyboardOptions,
                        onKeyboardAction = resolvedKeyboardAction,
                        modifier = fieldModifier,
                    )
                } else {
                    BasicTextField(
                        state = state,
                        enabled = enabled,
                        lineLimits = lineLimits,
                        textStyle = textStyle.copy(color = effectiveTextColor),
                        cursorBrush = SolidColor(GyroColors.Primary),
                        inputTransformation = inputTransformation,
                        outputTransformation = outputTransformation,
                        keyboardOptions = keyboardOptions,
                        onKeyboardAction = resolvedKeyboardAction,
                        modifier = fieldModifier,
                    )
                }
            }

            if (isPassword) {
                Spacer(modifier = Modifier.width(6.dp))
                IconButton(
                    onClick = { passwordVisible = !passwordVisible },
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = if (passwordVisible) GyroIcons.VisibilityOff else GyroIcons.Visibility,
                        contentDescription = stringResource(
                            if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password,
                        ),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else if (showClearButton && enabled && state.text.isNotEmpty()) {
                Spacer(modifier = Modifier.width(6.dp))
                IconButton(
                    onClick = { state.clearText() },
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.action_clear),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else if (trailingContent != null) {
                Spacer(modifier = Modifier.width(6.dp))
                trailingContent()
            }
        }

        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                fontSize = 12.sp,
                color = GyroColors.Error,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
        }
    }
}

/**
 * Unified floating capsule search field (based on [TextFieldState]):
 * full radius + [aquamorphicShadow] + vertically centered `BasicTextField` + clear button.
 */
@Composable
fun GyroSearchBar(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSubmit: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    searchAction: (() -> Unit)? = null,
    containerColor: Color? = null,
) {
    val pillColor = containerColor ?: if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White
    val effectiveFocusRequester = focusRequester ?: remember { FocusRequester() }

    Row(
        modifier = modifier
            .height(44.dp)
            .aquamorphicShadow(CircleShape, isDark = GyroColors.IsDark)
            .clip(CircleShape)
            .background(pillColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                effectiveFocusRequester.requestFocus()
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = GyroIcons.Search,
            contentDescription = null,
            tint = GyroColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state.text.isEmpty()) {
                Text(
                    text = placeholder,
                    color = GyroColors.TextMuted,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(
                    color = GyroColors.TextPrimary,
                    fontSize = 15.sp,
                ),
                cursorBrush = SolidColor(GyroColors.Primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = KeyboardActionHandler { onSubmit() },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(effectiveFocusRequester),
            )
        }
        if (state.text.isNotEmpty()) {
            IconButton(
                onClick = { state.clearText() },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Close,
                    contentDescription = stringResource(R.string.action_clear),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (searchAction != null) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .width(0.5.dp)
                    .height(16.dp)
                    .background(GyroColors.TextSecondary.copy(alpha = 0.24f)),
            )
            Text(
                text = stringResource(R.string.action_search),
                color = if (state.text.isNotBlank()) GyroColors.TextPrimary else GyroColors.TextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = searchAction,
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}
