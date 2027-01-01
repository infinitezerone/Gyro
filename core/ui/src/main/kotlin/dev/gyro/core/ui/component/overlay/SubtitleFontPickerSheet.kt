package dev.gyro.core.ui.component.overlay

import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import java.util.Locale
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.subtitleFontDisplayName
import java.io.File
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup

/**
 * Subtitle font picker sheet.
 *
 * Selection writes back to `sub-font` (libass matches by family name); an empty string follows the subtitle's own font;
 * for ASS subtitles it only overrides the script's font when style override is 'force'.
 */
@Composable
fun SubtitleFontPickerSheet(
    fonts: List<SubtitleFont>,
    selectedFamily: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val families = remember(fonts) {
        fonts.groupBy { it.familyName ?: subtitleFontDisplayName(it.fileName) }
            .map { (family, faces) ->
                FontFamilyOption(
                    family = family,
                    previewFont = faces.firstOrNull { isPlainFace(it.fileName) } ?: faces.first(),
                    faceCount = faces.size,
                )
            }
            .sortedBy { it.family.lowercase() }
    }

    GyroBottomSheet(
        title = stringResource(R.string.sub_font_family_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            Text(
                text = stringResource(R.string.sub_font_family_hint),
                style = GyroTypography.Caption,
                color = GyroColors.TextMuted,
            )

            GyroSettingsGroup {
                FontChoiceRow(
                    title = stringResource(R.string.sub_font_family_default),
                    subtitle = null,
                    previewFamily = null,
                    selected = selectedFamily.isBlank(),
                    onClick = { onSelect("") },
                )
                families.forEach { option ->
                    GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                    FontChoiceRow(
                        title = option.family,
                        // Multiple weights of the same family (Arial / Arial Bold / Arial Italic) are indistinguishable in sub-font;
                        // merge them into one entry and show the weight count to avoid several identical 'Arial' rows.
                        subtitle = if (option.faceCount > 1) {
                            stringResource(R.string.sub_font_family_faces_fmt, option.faceCount)
                        } else {
                            null
                        },
                        previewFamily = remember(option.previewFont.absolutePath) {
                            option.previewFont.absolutePath?.let { path ->
                                runCatching { FontFamily(Font(File(path))) }.getOrNull()
                            }
                        },
                        selected = selectedFamily.equals(option.family, ignoreCase = true),
                        onClick = { onSelect(option.family) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FontChoiceRow(
    title: String,
    subtitle: String?,
    previewFamily: FontFamily?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = GyroDimens.RowMinHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = GyroDimens.ContentInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(GyroDimens.FontPreviewTile)
                .clip(GyroShapes.Chip)
                .background(GyroColors.SurfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Aa",
                style = GyroTypography.Badge,
                fontFamily = previewFamily,
                color = GyroColors.TextPrimary,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.width(GyroDimens.IconGap))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = GyroTypography.RowTitle,
                color = if (selected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextMuted,
                    maxLines = 1,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = GyroIcons.Check,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(GyroDimens.IconLeading),
            )
        }
    }
}

private data class FontFamilyOption(
    val family: String,
    val previewFont: SubtitleFont,
    val faceCount: Int,
)

/** Prefer files without a weight/style suffix in the name for the preview (Arial rather than Arial Bold). */
private fun isPlainFace(fileName: String): Boolean {
    val lowered = fileName.lowercase(Locale.ROOT)
    return PLAIN_FACE_MARKERS.none { lowered.contains(it) }
}

private val PLAIN_FACE_MARKERS = listOf("bold", "italic", "oblique", "light", "medium", "black", "thin")
