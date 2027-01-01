package dev.gyro.feature.player.component.sheet.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.engine.model.ResizeMode

/**
 * Display name of the video aspect ratio.
 *
 * Lives in the UI layer rather than on the enum: `engine-api` does not depend on design system resources, and the enum only expresses engine semantics.
 */
@Composable
fun ResizeMode.displayLabel(): String = when (this) {
    ResizeMode.FIT -> stringResource(R.string.aspect_mode_fit_full)
    ResizeMode.CROP -> stringResource(R.string.aspect_mode_crop_full)
    ResizeMode.STRETCH -> stringResource(R.string.aspect_mode_stretch_full)
    ResizeMode.ASPECT_16_9 -> stringResource(R.string.aspect_mode_16_9_full)
    ResizeMode.ASPECT_4_3 -> stringResource(R.string.aspect_mode_4_3_full)
}
