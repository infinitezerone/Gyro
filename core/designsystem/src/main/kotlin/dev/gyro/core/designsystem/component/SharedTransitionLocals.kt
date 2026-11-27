package dev.gyro.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

data class FolderLaunchOrigin(
    val transformOrigin: TransformOrigin = TransformOrigin.Center,
    val boundsInRoot: Rect = Rect.Zero,
    val coverBoundsInRoot: Rect = Rect.Zero,
    val frontFlapBoundsInRoot: Rect = Rect.Zero,
    val isGrid: Boolean = true,
    val itemKey: String = "",
    val title: String = "",
    val subtitle: String = "",
    val previewUriString: String? = null,
    val previewBitmap: ImageBitmap? = null,
    val countBadge: Int = 0,
    val isAllVideos: Boolean = false,
    val launchToken: Long = 0L,
)

val LocalOnFolderLaunchOrigin = compositionLocalOf<((FolderLaunchOrigin) -> Unit)?> { null }
val LocalLaunchingFolderKey = compositionLocalOf<String?> { null }

/**
 * Plain mutable holder for the measured [TransformOrigin] and root-relative bounds so
 * scroll-time layout updates trigger zero recompositions.
 */
class LaunchOriginHolder(
    var origin: TransformOrigin = TransformOrigin.Center,
    var boundsInRoot: Rect = Rect.Zero,
    var coverBoundsInRoot: Rect = Rect.Zero,
    var frontFlapBoundsInRoot: Rect = Rect.Zero,
    var previewBitmap: ImageBitmap? = null,
)

@Composable
fun rememberLaunchOriginHolder(): LaunchOriginHolder = remember { LaunchOriginHolder() }

fun Modifier.trackGloballyBounds(onBounds: (Rect) -> Unit): Modifier =
    onGloballyPositioned { coords ->
        if (!coords.isAttached) return@onGloballyPositioned
        onBounds(coords.boundsInRoot())
    }

fun Modifier.trackLaunchOrigin(holder: LaunchOriginHolder): Modifier =
    onGloballyPositioned { coords ->
        if (!coords.isAttached) return@onGloballyPositioned
        val rootSize = coords.findRootCoordinates().size
        if (rootSize.width <= 0 || rootSize.height <= 0) return@onGloballyPositioned
        val bounds = coords.boundsInRoot()
        holder.boundsInRoot = bounds
        val px = (bounds.center.x / rootSize.width.toFloat()).coerceIn(0.05f, 0.95f)
        val py = (bounds.center.y / rootSize.height.toFloat()).coerceIn(0.05f, 0.95f)
        holder.origin = TransformOrigin(pivotFractionX = px, pivotFractionY = py)
    }
