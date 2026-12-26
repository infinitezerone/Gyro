package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.theme.GyroColors
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** 阻止滚轮触顶或触底时把剩余纵向手势传递给外层滚动或抽屉拖拽关闭。 */
private val ConsumeRemainingVerticalScroll = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset = Offset(x = 0f, y = available.y)

    override suspend fun onPostFling(
        consumed: Velocity,
        available: Velocity,
    ): Velocity = Velocity(x = 0f, y = available.y)
}

/**
 * 垂直吸附滚轮选择器，支持惯性吸附、点击邻近项居中滚动与触觉刻度反馈。
 *
 * 使用 [SnapPosition.Center] 配合上下半视口内边距确保任意项滚动停止后精确居中。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GyroWheelPicker(
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    visibleCount: Int = 3,
    itemHeight: Dp = 44.dp,
) {
    require(visibleCount >= 3 && visibleCount % 2 == 1) {
        "visibleCount must be an odd number >= 3, got $visibleCount"
    }
    if (items.isEmpty()) return

    val clampedSelected = selectedIndex.coerceIn(0, items.lastIndex)
    val halfVisible = visibleCount / 2
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = clampedSelected)
    val flingBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Center,
    )
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val latestSelected by rememberUpdatedState(clampedSelected)
    val latestOnSelectedChange by rememberUpdatedState(onSelectedIndexChange)

    val centeredIndex by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                latestSelected
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { info ->
                    abs((info.offset + info.size / 2) - viewportCenter)
                }?.index ?: latestSelected
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { center ->
                if (center in items.indices && center != latestSelected) {
                    if (listState.isScrollInProgress) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    latestOnSelectedChange(center)
                }
            }
    }

    LaunchedEffect(clampedSelected) {
        if (!listState.isScrollInProgress && centeredIndex != clampedSelected) {
            listState.animateScrollToItem(clampedSelected)
        }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(vertical = itemHeight * halfVisible),
        modifier = modifier
            .height(itemHeight * visibleCount)
            .nestedScroll(ConsumeRemainingVerticalScroll),
    ) {
        itemsIndexed(items = items, key = { index, _ -> index }) { index, label ->
            val distance = abs(index - centeredIndex)
            val isCentered = distance == 0
            val itemAlpha = when {
                isCentered -> 1f
                distance == 1 -> 0.5f
                else -> 0.25f
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
                    .semantics { selected = isCentered }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                    ) {
                        if (index != centeredIndex) {
                            coroutineScope.launch {
                                listState.animateScrollToItem(index)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = TextStyle(
                        fontSize = if (isCentered) 22.sp else 16.sp,
                        fontWeight = if (isCentered) FontWeight.SemiBold else FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                        textAlign = TextAlign.Center,
                    ),
                    color = if (isCentered) GyroColors.TextPrimary else GyroColors.TextSecondary,
                    modifier = Modifier.alpha(itemAlpha),
                )
            }
        }
    }
}
