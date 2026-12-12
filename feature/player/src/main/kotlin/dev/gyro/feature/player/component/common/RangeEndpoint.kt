package dev.gyro.feature.player.component.common

/**
 * 双端区间编辑中被操作的那一端。
 *
 * 抽屉里的标定滑块与逐帧画廊的端点行共用同一套语义，因此归在 `component/common`
 * 而不是某一侧的 `sheet/common` 里。
 */
internal enum class RangeEndpoint { START, END }
