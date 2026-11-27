package dev.gyro.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset

/**
 * Centralized Material 3-aligned motion tokens for Gyro.
 *
 * Follows M3 Standard Motion separation between spatial transitions (position/scale/bounds)
 * and effects transitions (alpha/color/normalized progress), keeping damping critically damped
 * (`DampingRatioNoBouncy`) for crisp media-player UI stability.
 */
object GyroMotion {
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

    // M3 Standard Spatial Springs in pixel-space (0.5px stop threshold).
    val fastSpatialPxSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1400f,
        visibilityThreshold = 0.5f,
    )

    val defaultSpatialPxSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 700f,
        visibilityThreshold = 0.5f,
    )

    // Video-coupled drawer springs: softer enter so video resize glides; brisker exit.
    val sheetEnterSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 480f,
        visibilityThreshold = 0.5f,
    )

    val sheetExitSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 620f,
        visibilityThreshold = 0.5f,
    )

    fun <T> defaultSpatialSpec(
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 700f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> fastEffectsSpec(
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1600f,
        visibilityThreshold = visibilityThreshold,
    )

    val fastEffectsFloatSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 1600f,
        visibilityThreshold = 0.002f,
    )

    // Navigation 3 transitions.
    val navSlideSpec = tween<IntOffset>(300, easing = FastOutSlowInEasing)
    val navContainerTransformSpec = spring<Float>(
        dampingRatio = 0.96f,
        stiffness = 360f,
        visibilityThreshold = 0.001f,
    )
    val navExpandScaleSpec = tween<Float>(durationMillis = 360, easing = EmphasizedDecelerate)
    val navExpandFadeSpec = tween<Float>(240, easing = LinearOutSlowInEasing)
    val navFadeSpec = tween<Float>(200, easing = LinearOutSlowInEasing)
    val navPredictiveFadeSpec = tween<Float>(200, easing = LinearEasing)
}
