package dev.gyro.core.designsystem.component.control
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import dev.gyro.core.designsystem.theme.GyroMotion
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import dev.gyro.core.designsystem.theme.LocalGyroExpressive
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Composite press interaction source: merges several child [InteractionSource] streams into one interaction stream.
 * Lets a container (e.g. the floating bottom bar capsule) observe and react to any child's press and rebound.
 */
class CombinedInteractionSource(
    private val sources: List<InteractionSource>,
) : InteractionSource {
    constructor(vararg sources: InteractionSource) : this(sources.toList())

    override val interactions: Flow<Interaction> =
        merge(*sources.map { it.interactions }.toTypedArray())
}

object ExpressiveMotionDefaults {
    const val PHYSICAL_VISIBILITY_THRESHOLD = 0.0001f

    val PressDownSpring =
        spring<Float>(
            dampingRatio = 1.0f,
            stiffness = 700f,
            visibilityThreshold = PHYSICAL_VISIBILITY_THRESHOLD,
        )

    val ReleaseReboundSpring =
        spring<Float>(
            dampingRatio = 0.35f,
            stiffness = 450f,
            visibilityThreshold = PHYSICAL_VISIBILITY_THRESHOLD,
        )

    val StandardReleaseSpring =
        spring<Float>(
            dampingRatio = 1.0f,
            stiffness = 900f,
            visibilityThreshold = PHYSICAL_VISIBILITY_THRESHOLD,
        )
}

/**
 * Physical spring micro-scale press modifier.
 *
 * Adds a very subtle scale on press (default 0.95f) and a fast high-damping spring rebound on release.
 * Replaces native Material ripples that leave dark rings and smudges over video.
 */
fun Modifier.expressivePress(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.95f,
    enabled: Boolean = true,
): Modifier =
    if (!enabled) {
        this
    } else {
        this then ExpressivePressNodeElement(
            interactionSource = interactionSource,
            pressedScale = pressedScale,
        )
    }

/** Aquamorphic motion alias for [expressivePress] (aligned with MiniBgm naming). */
fun Modifier.aquamorphicPress(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.95f,
    enabled: Boolean = true,
): Modifier = expressivePress(interactionSource, pressedScale, enabled)

internal data class ExpressivePressNodeElement(
    val interactionSource: InteractionSource,
    val pressedScale: Float,
) : ModifierNodeElement<ExpressivePressNode>() {
    override fun create(): ExpressivePressNode =
        ExpressivePressNode(
            interactionSource = interactionSource,
            pressedScale = pressedScale,
        )

    override fun update(node: ExpressivePressNode) {
        node.update(interactionSource, pressedScale)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "expressivePress"
        properties["interactionSource"] = interactionSource
        properties["pressedScale"] = pressedScale
    }
}

internal class ExpressivePressNode(
    private var interactionSource: InteractionSource,
    private var pressedScale: Float,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    val scaleAnimatable =
        Animatable(
            initialValue = 1f,
            visibilityThreshold = ExpressiveMotionDefaults.PHYSICAL_VISIBILITY_THRESHOLD,
        )
    private var collectJob: Job? = null
    private var animJob: Job? = null

    override fun onAttach() {
        startObserving()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
    }

    fun update(
        interactionSource: InteractionSource,
        pressedScale: Float,
    ) {
        val interactionChanged = this.interactionSource != interactionSource
        this.interactionSource = interactionSource
        this.pressedScale = pressedScale
        if (interactionChanged && isAttached) {
            startObserving()
        }
    }

    private fun startObserving() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        val isExpressive = currentValueOf(LocalGyroExpressive)
                        val targetScale = if (isExpressive) {
                            pressedScale
                        } else {
                            1f - (1f - pressedScale) * 0.5f
                        }
                        animJob?.cancel()
                        animJob = launch {
                            scaleAnimatable.animateTo(
                                targetValue = targetScale,
                                animationSpec = ExpressiveMotionDefaults.PressDownSpring,
                            ) {
                                invalidatePlacement()
                            }
                        }
                    }

                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        val isExpressive = currentValueOf(LocalGyroExpressive)
                        val releaseSpec = if (isExpressive) {
                            ExpressiveMotionDefaults.ReleaseReboundSpring
                        } else {
                            ExpressiveMotionDefaults.StandardReleaseSpring
                        }
                        animJob?.cancel()
                        animJob = launch {
                            scaleAnimatable.animateTo(
                                targetValue = 1f,
                                animationSpec = releaseSpec,
                            ) {
                                invalidatePlacement()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                scaleX = scaleAnimatable.value
                scaleY = scaleAnimatable.value
            }
        }
    }
}

private val ViewModeEmphasizedEasing = FastOutSlowInEasing

val ViewModePlacementSpec = tween<IntOffset>(
    durationMillis = 300,
    easing = ViewModeEmphasizedEasing,
)

val ViewModeFadeInSpec = tween<Float>(
    durationMillis = 200,
    easing = ViewModeEmphasizedEasing,
)

val ViewModeFadeOutSpec = tween<Float>(
    durationMillis = 150,
    easing = ViewModeEmphasizedEasing,
)

@Immutable
data class ViewModeMotionSpecs(
    val placementSpec: FiniteAnimationSpec<IntOffset>,
    val fadeInSpec: FiniteAnimationSpec<Float>,
    val fadeOutSpec: FiniteAnimationSpec<Float>,
    val boundsSpec: FiniteAnimationSpec<Rect>,
)

@Composable
fun rememberViewModeMotionSpecs(): ViewModeMotionSpecs {
    val isExpressive = LocalGyroExpressive.current
    return remember(isExpressive) {
        if (isExpressive) {
            ViewModeMotionSpecs(
                placementSpec = GyroMotion.expressiveScheme.slowSpatialSpec(),
                fadeInSpec = GyroMotion.expressiveScheme.defaultEffectsSpec(),
                fadeOutSpec = GyroMotion.expressiveScheme.fastEffectsSpec(),
                boundsSpec = spring(dampingRatio = 0.9f, stiffness = 360f),
            )
        } else {
            ViewModeMotionSpecs(
                placementSpec = ViewModePlacementSpec,
                fadeInSpec = ViewModeFadeInSpec,
                fadeOutSpec = ViewModeFadeOutSpec,
                boundsSpec = tween(durationMillis = 300, easing = ViewModeEmphasizedEasing),
            )
        }
    }
}

/**
 * Shared transition spec for containers that swap between separate list and grid panes.
 */
fun viewModeContentTransform(isExpressive: Boolean = false): ContentTransform =
    if (isExpressive) {
        ContentTransform(
            targetContentEnter = fadeIn(GyroMotion.expressiveScheme.defaultEffectsSpec()) +
                scaleIn(
                    initialScale = 0.97f,
                    animationSpec = GyroMotion.expressiveScheme.defaultSpatialSpec(),
                ),
            initialContentExit = fadeOut(GyroMotion.expressiveScheme.fastEffectsSpec()),
            sizeTransform = SizeTransform(clip = false),
        )
    } else {
        ContentTransform(
            targetContentEnter = fadeIn(tween(durationMillis = 200, delayMillis = 50, easing = ViewModeEmphasizedEasing)) +
                scaleIn(
                    initialScale = 0.985f,
                    animationSpec = tween(durationMillis = 200, delayMillis = 50, easing = ViewModeEmphasizedEasing),
                ),
            initialContentExit = fadeOut(tween(durationMillis = 150, easing = ViewModeEmphasizedEasing)),
            sizeTransform = SizeTransform(clip = false),
        )
    }

/**
 * Shared clean crossfade spec for [SharedTransitionLayout] + [AnimatedContent] list/grid swaps.
 */
fun viewModeSharedContentTransform(): ContentTransform =
    ContentTransform(
        targetContentEnter = fadeIn(
            tween(
                durationMillis = 200,
                delayMillis = 60,
                easing = ViewModeEmphasizedEasing,
            ),
        ),
        initialContentExit = fadeOut(
            tween(
                durationMillis = 160,
                easing = ViewModeEmphasizedEasing,
            ),
        ),
        sizeTransform = SizeTransform(clip = false),
    )
