package dev.gyro.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全局尺寸语义体系。
 *
 * 颜色、字号、圆角早就有 token，唯独间距与部件尺寸散落在各处（46dp 的分割线缩进、32dp 的
 * 均衡器推子、9sp 的推子读数、12dp 与 18dp 并存的箭头），改一处就会和别处对不上。
 * 这里把「谁有资格决定像素」收敛成单一来源：页面只允许消费本对象，禁止再写字面量。
 *
 * 派生值（如 [DividerInset]）一律由基础 token 计算得出，不允许写字面量的结果值。
 */
object GyroDimens {

    /** 分组卡片内左右内边距，也是行内容与卡片边缘的距离。 */
    val ContentInset: Dp = 16.dp

    /** 行首图标尺寸。 */
    val IconLeading: Dp = 20.dp

    /** 行首图标与标题之间的间距。 */
    val IconGap: Dp = 12.dp

    /** 行内小图标（胶囊芯片内、按钮内）尺寸。 */
    val IconInline: Dp = 16.dp

    /** 唯一允许的右箭头尺寸；不要再出现 12dp / 14dp 的箭头。 */
    val Chevron: Dp = 18.dp

    /** 所有可点击列表行的最小高度。 */
    val RowMinHeight: Dp = 48.dp

    /** 字体列表行首的预览格边长（用该字体渲染样张）。 */
    val FontPreviewTile: Dp = 40.dp

    /**
     * 带图标的行分组内部，分割线应当从标题文字左缘开始。
     * 该值由 [ContentInset] + [IconLeading] + [IconGap] 推导，手写 46dp/48dp 都属于漂移。
     */
    val DividerInset: Dp = ContentInset + IconLeading + IconGap

    /** 胶囊芯片视觉高度（点击热区另由 Material 的最小交互尺寸保证）。 */
    val ChipHeight: Dp = 34.dp

    /** 微调行的 −/+ 步进按钮视觉边长。 */
    val StepButton: Dp = 30.dp

    /** 抽屉顶部拖拽手柄。 */
    val SheetHandleWidth: Dp = 36.dp
    val SheetHandleHeight: Dp = 4.dp
    val SheetHandleTopPadding: Dp = 8.dp
    val SheetHandleBottomPadding: Dp = 4.dp

    /** 横屏侧边抽屉的圆角；竖屏底部抽屉沿用 [GyroShapes.Sheet]。 */
    val SideSheetRadius: Dp = 16.dp

    /** 卡片之间的纵向间距。 */
    val SectionGap: Dp = 12.dp

    /** 均衡器竖向推子高度。 */
    val FaderHeight: Dp = 132.dp

    /** 均衡器单段推子的最小列宽，多段排布时用 weight 均分并以此兜底。 */
    val FaderMinWidth: Dp = 28.dp

    /** 细线边框厚度。 */
    val HairlineBorder: Dp = 0.5.dp

    /** 选中态强调边框厚度。 */
    val SelectedBorder: Dp = 0.75.dp

    /** 紧凑元素间距与徽标内边距。 */
    val CompactGap: Dp = 4.dp
    val InlineGap: Dp = 6.dp
    val BadgePaddingHorizontal: Dp = 8.dp
    val BadgePaddingVertical: Dp = 3.dp

    /** 实时预览示意卡内边距。 */
    val PreviewPaddingHorizontal: Dp = 6.dp
    val PreviewPaddingVertical: Dp = 10.dp

    /** 分段选择器轨道与滑块尺寸。 */
    val SegmentedHeight: Dp = ChipHeight + 4.dp
    val SegmentedTrackPadding: Dp = 3.dp
    val SegmentedThumbRadius: Dp = 8.dp
    val SegmentedLabelPaddingHorizontal: Dp = 6.dp
}
