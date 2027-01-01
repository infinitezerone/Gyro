package dev.gyro.core.designsystem.component.chrome

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The app's single snackbar queue.
 *
 * As in Now in Android: `SnackbarHostState` is owned by the app layer with one outermost [GyroSnackbarHost];
 * pages neither `remember` a queue nor render their own host, they only post through [LocalSnackbarHostState].
 * The queue survives page changes so messages still on screen are not lost when a page is destroyed.
 */
val LocalSnackbarHostState = staticCompositionLocalOf { SnackbarHostState() }

/**
 * Three dwell durations and semantic levels for bottom hints.
 *
 * M3 only offers 4s / 10s / indefinite; a timer trims this to shorter values because an immediately obvious result should not occupy the screen for 4 seconds.
 */
enum class SnackbarKind(val durationMs: Long) {
    /** Result confirmed the moment it happens, no reading needed: copied, hidden, saved. */
    CONFIRM(1_500L),

    /** Result needing one sentence: deleted X, cleared X MB. */
    RESULT(2_200L),

    /** Failure, refusal, or a result whose reason must be read. */
    ERROR(3_400L),
}

/**
 * [SnackbarVisuals] carrying a [SnackbarKind] so [GyroSnackbarHost] can pick icon and color by
 * success/info/error instead of rendering every message the same.
 */
data class GyroSnackbarVisuals(
    override val message: String,
    val kind: SnackbarKind = SnackbarKind.RESULT,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Indefinite,
) : SnackbarVisuals

/**
 * Shows a hint and auto-dismisses after its duration. With an action button the dwell is extended for tapping.
 * A new message immediately replaces the old one (no queuing while the user keeps tapping).
 */
suspend fun SnackbarHostState.showTransient(
    message: String,
    kind: SnackbarKind = SnackbarKind.RESULT,
    actionLabel: String? = null,
    replaceCurrent: Boolean = true,
): SnackbarResult = coroutineScope {
    if (replaceCurrent) {
        currentSnackbarData?.dismiss()
    }
    val durationMs = if (actionLabel != null) maxOf(kind.durationMs, 3_200L) else kind.durationMs
    val dismisser = launch {
        delay(durationMs)
        currentSnackbarData?.dismiss()
    }
    try {
        showSnackbar(
            GyroSnackbarVisuals(
                message = message,
                kind = kind,
                actionLabel = actionLabel,
                duration = SnackbarDuration.Indefinite,
            ),
        )
    } finally {
        dismisser.cancel()
    }
}
