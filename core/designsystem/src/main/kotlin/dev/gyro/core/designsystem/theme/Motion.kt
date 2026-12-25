package dev.gyro.core.designsystem.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset

val LocalGyroExpressive = staticCompositionLocalOf { false }

/**
 * Centralized Material 3-aligned motion tokens for Gyro, backed by official [MotionScheme.standard].
 */
object GyroMotion {
    val scheme: MotionScheme = MotionScheme.standard()
    val expressiveScheme: MotionScheme = MotionScheme.expressive()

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

    fun <T> expressiveSpatialSpec(
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = 520f,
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
    val navFadeSpec = tween<Float>(200, easing = LinearOutSlowInEasing)
}
