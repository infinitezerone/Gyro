package dev.gyro.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 播放页专属的取值层（player profile）。
 *
 * 播放器不另建一套设计系统：颜色语义、字号、圆角、行契约全部与全局共享。只有三类东西
 * 在通用规范里无法表达，因此单独收在这里：
 *
 * 1. **媒体墨色**：控件压在视频上，背景亮度不可控，前景只能靠自有底色（HUD 胶囊 / scrim）
 *    保证对比度，因此媒体上的文字固定用高明度白墨，不跟随明暗主题翻转；
 * 2. **压暗档位**：只允许轻 / 中 / 重三档，禁止逐处手调 alpha（横屏抽屉曾经的 0.92f 就是手调产物）；
 * 3. **面板取值**：抽屉底色跟随主题，但"浮在视频上"时的半透明版本是播放页独有的。
 *
 * 分层规则：本层只允许消费 [GyroColorScheme]，不得反向影响全局色板。
 */
@Immutable
data class GyroPlayerTokens(
    /** 媒体上的主墨色（标题、主数值）。 */
    val ink: Color,
    /** 媒体上的次级墨色（单位、辅助说明）。 */
    val inkSecondary: Color,
    /** 媒体上的弱化墨色（分隔、装饰、禁用）。 */
    val inkMuted: Color,
    /** 轻压暗：用来托住单行文本。 */
    val scrimSoft: Color,
    /** 中压暗：HUD 胶囊、浮动按钮的底。 */
    val scrimMedium: Color,
    /** 重压暗：全屏遮罩、缓冲/错误态覆盖。 */
    val scrimStrong: Color,
    /** HUD 胶囊填充。 */
    val hudFill: Color,
    /** HUD 胶囊描边。 */
    val hudBorder: Color,
    /** HUD 反色态（浅底胶囊）上的深墨。 */
    val hudInvertedInk: Color,
    /** 抽屉不透明底色（竖屏贴底时使用）。 */
    val sheetBackground: Color,
    /** 抽屉半透明底色（横屏浮在视频上时使用）。 */
    val sheetBackgroundTranslucent: Color,
    /** 横屏抽屉内分段轨道半透明底色。 */
    val sheetSurfaceTranslucent: Color = Color.White.copy(alpha = 0.06f),
    /** 横屏抽屉内卡片与快捷瓦片半透明底色。 */
    val sheetCardTranslucent: Color = Color.White.copy(alpha = 0.08f),
    /** 横屏抽屉内悬浮搜索栏/高亮元素半透明底色。 */
    val sheetCardElevatedTranslucent: Color = Color.White.copy(alpha = 0.13f),
    /** 横屏抽屉内滑块底轨与胶囊半透明底色。 */
    val sheetTrackTranslucent: Color = Color.White.copy(alpha = 0.16f),
    /** 时间轴上 A-B 循环区间的强调色。 */
    val timelineLoopAccent: Color,
    /** 时间轴上可跳区段（片头/片尾）的强调色。 */
    val timelineSkipAccent: Color,
) {
    /** 将基础色板映射为横屏半透明抽屉色板，使卡片、滑块与开关自然透出视频背景。 */
    fun translucentSheetColorScheme(base: GyroColorScheme): GyroColorScheme = base.copy(
        surface = sheetSurfaceTranslucent,
        panelBackground = sheetBackgroundTranslucent,
        panelCard = sheetCardTranslucent,
        panelCardElevated = sheetCardElevatedTranslucent,
        panelTrack = sheetTrackTranslucent,
    )

    companion object {
        private val InvertedInk = Color(0xFF141414)
        private val TimelineLoopAccent = Color(0xFFFFB74D)
        private val TimelineSkipAccent = Color(0xFF64B5F6)

        /** 从全局色板派生：媒体墨色与档位固定，面板色跟随主题。 */
        fun from(scheme: GyroColorScheme): GyroPlayerTokens = GyroPlayerTokens(
            ink = Color.White,
            inkSecondary = Color.White.copy(alpha = 0.70f),
            inkMuted = Color.White.copy(alpha = 0.52f),
            scrimSoft = Color.Black.copy(alpha = 0.35f),
            scrimMedium = Color.Black.copy(alpha = 0.58f),
            scrimStrong = Color.Black.copy(alpha = 0.82f),
            hudFill = Color.Black.copy(alpha = 0.58f),
            hudBorder = Color.White.copy(alpha = 0.18f),
            hudInvertedInk = InvertedInk,
            sheetBackground = scheme.panelBackground,
            sheetBackgroundTranslucent = scheme.panelBackground.copy(alpha = 0.84f),
            sheetSurfaceTranslucent = scheme.surface.copy(alpha = 0.45f),
            sheetCardTranslucent = Color.White.copy(alpha = 0.08f),
            sheetCardElevatedTranslucent = Color.White.copy(alpha = 0.13f),
            sheetTrackTranslucent = Color.White.copy(alpha = 0.16f),
            timelineLoopAccent = TimelineLoopAccent,
            timelineSkipAccent = TimelineSkipAccent,
        )
    }
}

val LocalGyroPlayerTokens = staticCompositionLocalOf { GyroPlayerTokens.from(DarkGyroColorScheme) }

object GyroPlayer {
    val Tokens: GyroPlayerTokens
        @Composable @ReadOnlyComposable get() = LocalGyroPlayerTokens.current
}
