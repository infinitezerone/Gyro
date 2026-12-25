package dev.gyro.feature.settings.mpv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.MpvRejectedOption

/**
 * Horizontal context-aware autocomplete strip displayed directly above the accessory bar while the
 * editor is focused and the current line matches a curated option or enum value prefix.
 */
@Composable
internal fun EditorCompletionStrip(
    candidates: List<MpvCompletionCandidate>,
    onSelect: (MpvCompletionCandidate) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (candidates.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        candidates.forEach { candidate ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = GyroColors.SurfaceVariant.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, GyroColors.PrimaryLight.copy(alpha = 0.25f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { onSelect(candidate) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = candidate.label,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.PrimaryLight,
                        maxLines = 1,
                    )
                    Text(
                        text = candidate.hint,
                        fontSize = 11.sp,
                        color = GyroColors.TextMuted,
                        maxLines = 1,
                    )
                    if (candidate.isHotApply != null) {
                        val badgeColor = if (candidate.isHotApply) GyroColors.PrimaryLight else GyroColors.AccentOrange
                        Text(
                            text = stringResource(
                                if (candidate.isHotApply) {
                                    R.string.mpv_config_badge_live
                                } else {
                                    R.string.mpv_config_badge_restart
                                },
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = badgeColor,
                            modifier = Modifier
                                .background(
                                    color = badgeColor.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(4.dp),
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact docked toolbar placed directly above the footer (and therefore above the IME) for
 * high-frequency mobile `mpv.conf` editing actions: comment toggle, symbols, presets, undo/redo.
 */
@Composable
internal fun EditorAccessoryBar(
    enabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onToggleComment: () -> Unit,
    onInsertSymbol: (String) -> Unit,
    onOpenPresets: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccessoryChip(
            label = "# ${stringResource(R.string.mpv_config_toggle_comment)}",
            enabled = enabled,
            onClick = onToggleComment,
        )
        AccessoryChip(
            label = "=",
            enabled = enabled,
            monospace = true,
            onClick = { onInsertSymbol("=") },
        )
        AccessoryChip(
            label = "-",
            enabled = enabled,
            monospace = true,
            onClick = { onInsertSymbol("-") },
        )
        AccessoryChip(
            label = stringResource(R.string.mpv_config_quick_presets),
            enabled = enabled,
            highlighted = true,
            leadingAddIcon = true,
            onClick = onOpenPresets,
        )
        TextButton(
            onClick = onUndo,
            enabled = enabled && canUndo,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Text(
                text = stringResource(R.string.mpv_config_undo),
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        TextButton(
            onClick = onRedo,
            enabled = enabled && canRedo,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Text(
                text = stringResource(R.string.mpv_config_redo),
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AccessoryChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    highlighted: Boolean = false,
    leadingAddIcon: Boolean = false,
) {
    val containerColor = if (highlighted) {
        GyroColors.Primary.copy(alpha = 0.14f)
    } else {
        GyroColors.SurfaceVariant.copy(alpha = 0.55f)
    }
    val contentColor = if (highlighted) GyroColors.PrimaryLight else GyroColors.TextPrimary
    val borderColor = if (highlighted) {
        GyroColors.PrimaryLight.copy(alpha = 0.30f)
    } else {
        GyroColors.SurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingAddIcon) {
                Icon(
                    imageVector = GyroIcons.Add,
                    contentDescription = null,
                    tint = if (enabled) contentColor else GyroColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) contentColor else GyroColors.TextMuted,
                maxLines = 1,
            )
        }
    }
}

/**
 * Compact diagnostics summary card with jump-to-line rows and a one-tap protected-key fix.
 */
@Composable
internal fun EditorDiagnosticsPanel(
    parseResult: MpvConfig.Companion.ParseResult,
    lineDiagnostics: MpvConfigLineDiagnostics,
    onJumpToLine: (Int) -> Unit,
    onCommentProtected: () -> Unit,
    modifier: Modifier = Modifier,
    runtimeRejectedOptions: List<MpvRejectedOption> = emptyList(),
) {
    val ignoredProtected = parseResult.ignoredProtectedKeys
    val overridingUi = parseResult.overridingUiKeys
    val skippedSections = parseResult.skippedSections
    val repeatedListKeys = parseResult.repeatedListKeys
    val activeRejected = runtimeRejectedOptions.filter { it.key in parseResult.options }
    if (
        ignoredProtected.isEmpty() &&
        activeRejected.isEmpty() &&
        overridingUi.isEmpty() &&
        skippedSections.isEmpty() &&
        repeatedListKeys.isEmpty()
    ) {
        return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = GyroColors.SurfaceVariant.copy(alpha = 0.38f),
        border = BorderStroke(1.dp, GyroColors.SurfaceVariant.copy(alpha = 0.8f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (activeRejected.isNotEmpty()) {
                val unknownLabel = stringResource(R.string.mpv_config_reject_unknown)
                val formatLabel = stringResource(R.string.mpv_config_reject_format)
                val rangeLabel = stringResource(R.string.mpv_config_reject_range)
                val codeFmt = stringResource(R.string.mpv_config_reject_code_fmt)
                val summary = activeRejected.joinToString(", ") { rejected ->
                    val reason = when (rejected.errorCode) {
                        -4 -> unknownLabel
                        -5 -> formatLabel
                        -6 -> rangeLabel
                        else -> codeFmt.format(rejected.errorCode)
                    }
                    "${rejected.key}=${rejected.value} ($reason)"
                }
                DiagnosticRow(
                    text = stringResource(R.string.mpv_config_editor_rejected_fmt, summary),
                    color = GyroColors.Error,
                    line = lineDiagnostics.firstRejectedLine,
                    onJumpToLine = onJumpToLine,
                )
            }
            if (ignoredProtected.isNotEmpty()) {
                DiagnosticRow(
                    text = stringResource(
                        R.string.mpv_config_editor_ignored_fmt,
                        ignoredProtected.joinToString(", "),
                    ),
                    color = GyroColors.Error,
                    line = lineDiagnostics.firstProtectedLine,
                    onJumpToLine = onJumpToLine,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = GyroColors.Error.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, GyroColors.Error.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClick = onCommentProtected),
                    ) {
                        Text(
                            text = stringResource(R.string.mpv_config_fix_comment_protected),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.Error,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (skippedSections.isNotEmpty()) {
                DiagnosticRow(
                    text = stringResource(
                        R.string.mpv_config_editor_sections_fmt,
                        skippedSections.joinToString(", "),
                    ),
                    color = GyroColors.AccentOrange,
                    line = lineDiagnostics.firstSectionLine,
                    onJumpToLine = onJumpToLine,
                )
            }
            if (repeatedListKeys.isNotEmpty()) {
                DiagnosticRow(
                    text = stringResource(
                        R.string.mpv_config_editor_repeated_list_fmt,
                        repeatedListKeys.joinToString(", "),
                    ),
                    color = GyroColors.AccentOrange,
                    line = lineDiagnostics.firstRepeatedListLine,
                    onJumpToLine = onJumpToLine,
                )
            }
            if (overridingUi.isNotEmpty()) {
                DiagnosticRow(
                    text = stringResource(
                        R.string.mpv_config_editor_overriding_fmt,
                        overridingUi.joinToString(", "),
                    ),
                    color = GyroColors.TextSecondary,
                    line = lineDiagnostics.firstOverridingLine,
                    onJumpToLine = onJumpToLine,
                )
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    text: String,
    color: Color,
    line: Int?,
    onJumpToLine: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (line != null) {
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(role = Role.Button) { onJumpToLine(line) }
                } else {
                    Modifier
                },
            )
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (line != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "L$line",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = color.copy(alpha = 0.85f),
            )
        }
    }
}

/**
 * Docked bottom footer keeping file statistics and the save action cleanly aligned above the IME
 * without overlapping the text editor like a floating FAB.
 */
@Composable
internal fun EditorFooterBar(
    lineCount: Int,
    charCount: Int,
    isModified: Boolean,
    isSaving: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.mpv_config_stats_format, lineCount, charCount),
            fontSize = 12.sp,
            color = GyroColors.TextMuted,
        )
        GyroButton(
            text = stringResource(R.string.mpv_config_save),
            onClick = onSave,
            style = if (isModified) GyroButtonStyle.Primary else GyroButtonStyle.Tonal,
            icon = if (isSaving) null else GyroIcons.Save,
            enabled = !isSaving,
            height = 40.dp,
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
    }
}

/**
 * Modal picker presenting multi-line scenario templates alongside quick single-option snippets.
 */
@Composable
internal fun EditorPresetDialog(
    onSelectSnippet: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    GyroAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.mpv_config_presets_title),
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.mpv_config_presets_scenarios),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.TextSecondary,
                )
                MPV_SCENARIO_PRESETS.forEach { preset ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = GyroColors.SurfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, GyroColors.PrimaryLight.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { onSelectSnippet(preset.snippet) },
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(preset.titleRes),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GyroColors.TextPrimary,
                            )
                            Text(
                                text = stringResource(preset.descriptionRes),
                                fontSize = 12.sp,
                                color = GyroColors.TextSecondary,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = preset.snippet,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = GyroColors.PrimaryLight,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = GyroColors.Background.copy(alpha = 0.55f),
                                        shape = RoundedCornerShape(6.dp),
                                    )
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.mpv_config_presets_single),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.TextSecondary,
                )
                MPV_QUICK_PRESETS.forEach { preset ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = GyroColors.SurfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, GyroColors.SurfaceVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button) { onSelectSnippet(preset.snippet) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.label,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    color = GyroColors.PrimaryLight,
                                )
                                Text(
                                    text = preset.description,
                                    fontSize = 11.5.sp,
                                    color = GyroColors.TextMuted,
                                )
                            }
                            Icon(
                                imageVector = GyroIcons.Add,
                                contentDescription = null,
                                tint = GyroColors.PrimaryLight,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_close),
                    color = GyroColors.TextSecondary,
                )
            }
        },
    )
}
