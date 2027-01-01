package dev.gyro.feature.player.component.common

/**
 * The endpoint being manipulated in dual-endpoint range editing.
 *
 * The sheet's calibration slider and the frame-by-frame gallery's endpoint row share this semantic, so it lives in `component/common`
 * rather than one side's `sheet/common`.
 */
internal enum class RangeEndpoint { START, END }
