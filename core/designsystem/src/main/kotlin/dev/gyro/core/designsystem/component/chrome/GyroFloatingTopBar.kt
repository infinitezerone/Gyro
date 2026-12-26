package dev.gyro.core.designsystem.component.chrome
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.component.control.GyroSearchBar

/**
 * 悬浮页面顶栏通用样式默认值。
 */
object GyroFloatingTopBarDefaults {
    @Composable
    fun actionContainerColor(): Color =
        if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White
}

/**
 * 悬浮顶栏统一 40dp 圆形操作按钮（用于返回、搜索、刷新、新建、设置等顶栏动作）。
 */
@Composable
fun GyroFloatingTopBarActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = GyroColors.TextPrimary,
    elevationProgress: Float = 1f,
) {
    val p = elevationProgress.coerceIn(0f, 1f)
    GyroCircleActionButton(
        onClick = onClick,
        icon = icon,
        contentDescription = contentDescription,
        modifier = modifier,
        enabled = enabled,
        size = 40.dp,
        iconSize = 24.dp,
        containerColor = GyroFloatingTopBarDefaults.actionContainerColor().copy(alpha = p),
        contentColor = tint,
        border = null,
        shadowAlpha = p,
    )
}

/**
 * 列表顶部大标题（初始位于顶栏下方左上角，上滑后随 [collapseProgress] 淡出并由顶栏小标题接管）。
 */
@Composable
fun GyroLargePageHeader(
    title: String,
    modifier: Modifier = Modifier,
    collapseProgress: Float = 0f,
    horizontalPadding: Dp = 16.dp,
    collapseProgressProvider: (() -> Float)? = null,
) {
    val isCompactHeight = rememberGyroWindowMetrics().isCompactHeight
    Text(
        text = title,
        fontSize = if (isCompactHeight) 24.sp else 30.sp,
        lineHeight = if (isCompactHeight) 30.sp else 38.sp,
        fontWeight = FontWeight.Bold,
        color = GyroColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 0.dp,
                bottom = if (isCompactHeight) 4.dp else 8.dp,
            )
            .graphicsLayer {
                val p = (collapseProgressProvider?.invoke() ?: collapseProgress).coerceIn(0f, 1f)
                val fade = FastOutSlowInEasing.transform((p / 0.55f).coerceIn(0f, 1f))
                alpha = 1f - fade
                val scale = 1f - fade * 0.06f
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            },
    )
}

/**
 * 统一悬浮搜索顶栏：左返回圆钮 + 居中胶囊搜索框（自动聚焦弹键盘、点搜索或返回自动收键盘）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroFloatingSearchTopBar(
    state: TextFieldState,
    placeholder: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backContentDescription: String = stringResource(R.string.cd_close_search),
    autoFocus: Boolean = true,
    onSubmit: () -> Unit = {},
    searchAction: (() -> Unit)? = null,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            focusRequester.requestFocus()
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GyroFloatingTopBarActionButton(
            onClick = {
                keyboardController?.hide()
                onBack()
            },
            icon = GyroIcons.Back,
            contentDescription = backContentDescription,
        )
        GyroSearchBar(
            state = state,
            placeholder = placeholder,
            onSubmit = {
                onSubmit()
                keyboardController?.hide()
            },
            focusRequester = focusRequester,
            searchAction = searchAction,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 依据 [LazyListState] 滚动距离计算 `0f..1f` 折叠进度，驱动大标题收进顶栏与顶栏按钮浮起。
 */
@Composable
fun rememberCollapseProgress(
    listState: LazyListState,
    thresholdDp: Dp = 44.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx().coerceAtLeast(1f) }
    return remember(listState, thresholdPx) {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> (listState.firstVisibleItemScrollOffset / thresholdPx).coerceIn(0f, 1f)
            }
        }
    }
}

/**
 * 依据 [LazyGridState] 滚动距离计算 `0f..1f` 折叠进度，驱动大标题收进顶栏与顶栏按钮浮起。
 */
@Composable
fun rememberCollapseProgress(
    gridState: LazyGridState,
    thresholdDp: Dp = 44.dp,
): State<Float> {
    val thresholdPx = with(LocalDensity.current) { thresholdDp.toPx().coerceAtLeast(1f) }
    return remember(gridState, thresholdPx) {
        derivedStateOf {
            when {
                gridState.firstVisibleItemIndex > 0 -> 1f
                else -> (gridState.firstVisibleItemScrollOffset / thresholdPx).coerceIn(0f, 1f)
            }
        }
    }
}

/**
 * 统一的悬浮沉浸式顶栏，配合 [GyroFloatingPageScaffold] 使用：
 * 左侧固定 40dp 返回圆钮，中间支持主标题 + 可选副标题与标题后缀，右侧支持动作按钮槽。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    backContentDescription: String = stringResource(R.string.action_back),
    titleTrailing: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroFloatingTopBarActionButton(
                onClick = onBack,
                icon = GyroIcons.Back,
                contentDescription = backContentDescription,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = title,
                    style = GyroTypography.TopBarTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (titleTrailing != null) {
                titleTrailing()
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = actions,
        )
    }
}
