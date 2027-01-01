package dev.gyro.core.ui

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.component.media.GyroFolderIcon
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.UserSettings

/** Folder display mode: grid or list. */
enum class FolderViewMode {
    GRID,
    LIST;

    fun toSettingsValue(): String = when (this) {
        GRID -> UserSettings.VIEW_MODE_GRID
        LIST -> UserSettings.VIEW_MODE_LIST
    }

    companion object {
        fun fromSettingsValue(raw: String, default: FolderViewMode = GRID): FolderViewMode = when (raw) {
            UserSettings.VIEW_MODE_GRID -> GRID
            UserSettings.VIEW_MODE_LIST -> LIST
            else -> default
        }
    }
}

/** Folder grid item presentation model. */
data class LocalFolderGridItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val previewUriString: String?,
    val countBadge: Int,
    val onClick: () -> Unit,
    /** Folder identity, used for long-press hiding; the display name lives in [name]. */
    val folderId: FolderId? = null,
    val placeholderIcon: ImageVector? = null,
)

/**
 * Half-open folder grid card (standalone folder graphic + title info below):
 *
 * 1. [Upper skeuomorphic folder body]:
 * - [Low back panel]: a compact pad under the lower half, purely as backing;
 * - [Middle video cover (bursting out)]: up to 108dp tall, no badge covering it, showing the hero frame cleanly;
 * - [Inverted-trapezoid front pocket with top-left tab]: wider at the top, opening forward, cleanly holding the cover bottom.
 * 2. [Lower standalone typography]:
 * - the folder name and video count sit independently under the folder card, airy and tidy, fully matching macOS / iOS / system Photos grid conventions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderGridCard(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    previewUriString: String? = null,
    placeholderIcon: ImageVector = GyroIcons.Movie,
    countBadge: Int = 0,
    interactive: Boolean = true,
    onLongClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (interactive) {
                    Modifier
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.97f,
                        )
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                            onLongClick = onLongClick,
                        )
                } else {
                    Modifier
                }
            )
    ) {
        // -------------------------------------------------------------
        // Upper part: skeuomorphic folder graphic (100dp refined icon ratio, no flat stretching)
        // -------------------------------------------------------------
        // Keep outer layout at 100x84dp while expanding the sharedBounds GraphicsLayer to 116x100dp
        // so GyroFolderIcon's front-flap dropShadow is never clipped during list/grid transitions.
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 100.dp, height = 84.dp)
                .wrapContentSize(unbounded = true, align = Alignment.Center)
                .then(iconModifier)
                .size(width = 116.dp, height = 100.dp),
            contentAlignment = Alignment.Center,
        ) {
            FolderCardIcon(
                previewUriString = previewUriString,
                placeholderIcon = placeholderIcon,
            )
        }

        Spacer(modifier = Modifier.height(7.dp))

        // -------------------------------------------------------------
        // Lower part: folder name and stats (same type scale as MediaFolderGridCard)
        // -------------------------------------------------------------
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = name,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = GyroColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Pure skeuomorphic 3D folder graphic (`100dp x 84dp`) without label text, shared by [FolderGridCard]
 * and the foreground launch-transition ghost overlay.
 */
@Composable
fun FolderCardIcon(
    modifier: Modifier = Modifier,
    previewUriString: String? = null,
    placeholderIcon: ImageVector = GyroIcons.Movie,
) {
    val thumbnailUri: Uri? = remember(previewUriString) {
        previewUriString?.takeIf { it.isNotBlank() }?.toUri()
    }
    GyroFolderIcon(
        modifier = modifier,
        placeholderIcon = placeholderIcon,
        previewContent = thumbnailUri?.let { uri ->
            {
                // Share the default 320x180 size key with VideoCard so folder covers and video
                // items reuse the same memory and disk cache entries without placeholder flicker.
                VideoThumbnail(
                    uri = uri,
                    crossfade = false,
                    showPlaceholder = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    )
}
