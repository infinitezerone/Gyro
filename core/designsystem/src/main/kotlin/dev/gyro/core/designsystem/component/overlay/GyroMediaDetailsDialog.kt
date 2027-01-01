package dev.gyro.core.designsystem.component.overlay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dev.gyro.core.designsystem.component.platform.setPlainText

data class MediaDetailRow(
    val label: String,
    val value: String,
    val copyable: Boolean = false,
)

data class MediaDetailSection(
    val title: String,
    val rows: List<MediaDetailRow>,
)

/** Formats a Unix seconds or milliseconds timestamp as local `yyyy-MM-dd HH:mm`; returns `null` for non-positive values. */
fun formatMediaDateTime(timestamp: Long): String? {
    if (timestamp <= 0L) return null
    val millis = if (timestamp < 10_000_000_000L) timestamp * 1000L else timestamp
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}

/** Unified media details dialog (single-column flat overload). */
@Composable
fun GyroMediaDetailsDialog(
    title: String,
    rows: List<MediaDetailRow>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroMediaDetailsDialog(
        title = title,
        sections = listOf(MediaDetailSection(title = "", rows = rows)),
        isLoadingExtra = false,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

/**
 * Unified media details dialog (grouped overload).
 *
 * Only rows marked with [MediaDetailRow.copyable] (e.g. file name and path) enable long-press selection and a copy button at the end;
 * other read-only metadata stays purely informational.
 */
@Composable
fun GyroMediaDetailsDialog(
    title: String,
    sections: List<MediaDetailSection>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isLoadingExtra: Boolean = false,
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val copiedMessage = stringResource(R.string.media_details_copied)
    // Copy feedback lands on the row that was tapped and resets after 1.2s: clearer than a toast about which row was copied.
    var copiedKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copiedKey) {
        if (copiedKey == null) return@LaunchedEffect
        delay(1_200)
        copiedKey = null
    }
    val visibleSections = remember(sections) {
        sections.filter { it.rows.isNotEmpty() }
    }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = title,
                style = GyroTypography.DialogTitle,
            )
        },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    visibleSections.forEachIndexed { sectionIndex, section ->
                        if (sectionIndex > 0) {
                            DisableSelection {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = GyroColors.PanelDivider,
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (section.title.isNotBlank()) {
                                DisableSelection {
                                    Text(
                                        text = section.title,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = GyroColors.PrimaryLight,
                                        modifier = Modifier.padding(top = if (sectionIndex > 0) 2.dp else 0.dp),
                                    )
                                }
                            }
                            section.rows.forEach { row ->
                                val rowKey = "${sectionIndex}:${row.label}"
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    DisableSelection {
                                        Text(
                                            text = row.label,
                                            fontSize = 11.5.sp,
                                            color = GyroColors.TextSecondary,
                                        )
                                    }
                                    if (row.copyable) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = row.value,
                                                fontSize = 13.5.sp,
                                                color = GyroColors.TextPrimary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            val isCopied = copiedKey == rowKey
                                            IconButton(
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    coroutineScope.launch {
                                                        clipboard.setPlainText(row.value, label = row.label)
                                                    }
                                                    copiedKey = rowKey
                                                },
                                                modifier = Modifier.size(28.dp),
                                            ) {
                                                Icon(
                                                    imageVector = if (isCopied) GyroIcons.Check else GyroIcons.ContentCopy,
                                                    contentDescription = if (isCopied) {
                                                        copiedMessage
                                                    } else {
                                                        stringResource(R.string.action_copy)
                                                    },
                                                    tint = if (isCopied) {
                                                        GyroColors.AccentGreenStrong
                                                    } else {
                                                        GyroColors.TextMuted
                                                    },
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            }
                                        }
                                    } else {
                                        DisableSelection {
                                            Text(
                                                text = row.value,
                                                fontSize = 13.5.sp,
                                                color = GyroColors.TextPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isLoadingExtra) {
                        DisableSelection {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.8.dp,
                                    color = GyroColors.PrimaryLight,
                                )
                                Text(
                                    text = stringResource(R.string.media_details_probing),
                                    fontSize = 12.sp,
                                    color = GyroColors.TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_confirm), color = GyroColors.PrimaryLight)
            }
        },
    )
}
