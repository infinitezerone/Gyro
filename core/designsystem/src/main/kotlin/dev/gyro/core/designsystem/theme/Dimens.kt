package dev.gyro.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Global size semantic system.
 *
 * Colors, type sizes and corner radii already had tokens, but spacing and component sizes were scattered (46dp divider inset, 32dp
 * equalizer fader, 9sp fader readout, both 12dp and 18dp arrows), so changing one spot would not match another.
 * This converges 'who decides pixels' into a single source: pages may only consume this object and are barred from literals.
 *
 * Derived values (e.g. [DividerInset]) are always computed from base tokens, never written as literal results.
 */
object GyroDimens {

    /** Horizontal padding inside a grouped card, also the gap between row content and the card edge. */
    val ContentInset: Dp = 16.dp

    /** Leading icon size in a row. */
    val IconLeading: Dp = 20.dp

    /** Gap between the leading icon and the title. */
    val IconGap: Dp = 12.dp

    /** Small inline icon size (inside capsule chips and buttons). */
    val IconInline: Dp = 16.dp

    /** The only allowed chevron size; no more 12dp / 14dp arrows. */
    val Chevron: Dp = 18.dp

    /** Minimum height of every clickable list row. */
    val RowMinHeight: Dp = 48.dp

    /** Side length of the leading preview cell in a font list row (renders a sample in that font). */
    val FontPreviewTile: Dp = 40.dp

        /**
     * Inside a group that has icon rows, the divider starts at the title text's left edge.
     * Derived from [ContentInset] + [IconLeading] + [IconGap]; hand-written 46dp/48dp values are drift.
     */
    val DividerInset: Dp = ContentInset + IconLeading + IconGap

    /** Visual height of a capsule chip (touch target is covered by Material's minimum interactive size). */
    val ChipHeight: Dp = 34.dp

    /** Visual side length of the -/+ stepper buttons in a fine-tune row. */
    val StepButton: Dp = 30.dp

    /** Drag handle at the top of a sheet. */
    val SheetHandleWidth: Dp = 36.dp
    val SheetHandleHeight: Dp = 4.dp
    val SheetHandleTopPadding: Dp = 8.dp
    val SheetHandleBottomPadding: Dp = 4.dp

    /** Corner radius of the landscape side sheet; the portrait bottom sheet uses [GyroShapes.Sheet]. */
    val SideSheetRadius: Dp = 16.dp

    /** Vertical gap between cards. */
    val SectionGap: Dp = 12.dp

    /** Height of an equalizer vertical fader. */
    val FaderHeight: Dp = 132.dp

    /** Minimum column width of one equalizer band; multiple bands share space by weight with this as the floor. */
    val FaderMinWidth: Dp = 28.dp

    /** Hairline border thickness. */
    val HairlineBorder: Dp = 0.5.dp

    /** Emphasized border thickness for selected state. */
    val SelectedBorder: Dp = 0.75.dp

    /** Compact element spacing and badge padding. */
    val CompactGap: Dp = 4.dp
    val InlineGap: Dp = 6.dp
    val BadgePaddingHorizontal: Dp = 8.dp
    val BadgePaddingVertical: Dp = 3.dp

    /** Padding inside the live preview sample card. */
    val PreviewPaddingHorizontal: Dp = 6.dp
    val PreviewPaddingVertical: Dp = 10.dp

    /** Segmented control track and thumb sizes. */
    val SegmentedHeight: Dp = ChipHeight + 4.dp
    val SegmentedTrackPadding: Dp = 3.dp
    val SegmentedThumbRadius: Dp = 8.dp
    val SegmentedLabelPaddingHorizontal: Dp = 6.dp
}
