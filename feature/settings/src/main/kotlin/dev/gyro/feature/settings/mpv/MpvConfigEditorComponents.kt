package dev.gyro.feature.settings.mpv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.MpvRejectedOption

internal enum class EditorBottomPanel {
    None,
    Presets,
    Diagnostics,
}

/**
 * Horizontal context-aware autocomplete strip displayed directly above the dock bar while the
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
 * Single-row chat-style bottom dock bar combining quick editing tools on the scrollable left side
 * with fixed diagnostics, presets drawer toggle, and save actions on the right.
 */
@Composable
internal fun EditorChatDockBar(
    enabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isModified: Boolean,
    isSaving: Boolean,
    diagnosticCount: Int,
    hasErrorDiagnostics: Boolean,
    activePanel: EditorBottomPanel,
    onToggleComment: () -> Unit,
    onInsertSymbol: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleDiagnostics: () -> Unit,
    onTogglePresets: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = GyroColors.Surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 1.dp,
                color = GyroColors.SurfaceVariant.copy(alpha = 0.8f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccessoryChip(
                        label = "#",
                        enabled = enabled,
                        monospace = true,
                        contentDescription = stringResource(R.string.mpv_config_toggle_comment),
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
                    TextButton(
                        onClick = onUndo,
                        enabled = enabled && canUndo,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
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
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 34.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.mpv_config_redo),
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (diagnosticCount > 0) {
                        val badgeColor = if (hasErrorDiagnostics) GyroColors.Error else GyroColors.AccentOrange
                        val isDiagnosticsOpen = activePanel == EditorBottomPanel.Diagnostics
                        val diagnosticsCd = stringResource(R.string.mpv_config_diagnostics_badge_cd, diagnosticCount)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = badgeColor.copy(alpha = if (isDiagnosticsOpen) 0.24f else 0.14f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = badgeColor.copy(alpha = if (isDiagnosticsOpen) 0.7f else 0.35f),
                            ),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .semantics { contentDescription = diagnosticsCd }
                                .clickable(enabled = enabled, role = Role.Button, onClick = onToggleDiagnostics),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = GyroIcons.Error,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = diagnosticCount.toString(),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = badgeColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    val isPresetsOpen = activePanel == EditorBottomPanel.Presets
                    val presetsCd = stringResource(R.string.mpv_config_quick_presets)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isPresetsOpen) {
                            GyroColors.Primary.copy(alpha = 0.22f)
                        } else {
                            GyroColors.SurfaceVariant.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isPresetsOpen) {
                                GyroColors.PrimaryLight.copy(alpha = 0.55f)
                            } else {
                                GyroColors.SurfaceVariant
                            },
                        ),
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .semantics { contentDescription = presetsCd }
                            .clickable(enabled = enabled, role = Role.Button, onClick = onTogglePresets),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = GyroIcons.Add,
                                contentDescription = null,
                                tint = when {
                                    !enabled -> GyroColors.TextMuted
                                    isPresetsOpen -> GyroColors.PrimaryLight
                                    else -> GyroColors.TextPrimary
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    GyroButton(
                        text = stringResource(R.string.mpv_config_save_short),
                        onClick = onSave,
                        style = if (isModified) GyroButtonStyle.Primary else GyroButtonStyle.Tonal,
                        icon = if (isSaving) null else GyroIcons.Save,
                        enabled = !isSaving,
                        height = 36.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    )
                }
            }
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
    contentDescription: String? = null,
) {
    val containerColor = GyroColors.SurfaceVariant.copy(alpha = 0.55f)
    val contentColor = GyroColors.TextPrimary
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, GyroColors.SurfaceVariant),
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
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
 * Keyboard-height mutually exclusive drawer sitting beneath [EditorChatDockBar] to host presets
 * and diagnostics without obstructing the upper config editor viewport.
 */
@Composable
internal fun EditorBottomDrawer(
    activePanel: EditorBottomPanel,
    parseResult: MpvConfig.Companion.ParseResult,
    lineDiagnostics: MpvConfigLineDiagnostics,
    runtimeRejectedOptions: List<MpvRejectedOption>,
    onSelectSnippet: (String) -> Unit,
    onJumpToLine: (Int) -> Unit,
    onCommentProtected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (activePanel == EditorBottomPanel.None) return

    Surface(
        modifier = modifier.fillMaxSize(),
        color = GyroColors.Surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (activePanel) {
                EditorBottomPanel.Presets -> EditorPresetsDrawerContent(
                    onSelectSnippet = onSelectSnippet,
                )
                EditorBottomPanel.Diagnostics -> EditorDiagnosticsDrawerContent(
                    parseResult = parseResult,
                    lineDiagnostics = lineDiagnostics,
                    runtimeRejectedOptions = runtimeRejectedOptions,
                    onJumpToLine = onJumpToLine,
                    onCommentProtected = onCommentProtected,
                )
                EditorBottomPanel.None -> Unit
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorPresetsDrawerContent(
    onSelectSnippet: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.mpv_config_presets_scenarios),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextSecondary,
        )
        MPV_SCENARIO_PRESETS.chunked(2).forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowPresets.forEach { preset ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = GyroColors.SurfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, GyroColors.PrimaryLight.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { onSelectSnippet(preset.snippet) },
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(preset.titleRes),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GyroColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(preset.descriptionRes),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = GyroColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (rowPresets.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.mpv_config_presets_single),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextSecondary,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MPV_QUICK_PRESETS.forEach { preset ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = GyroColors.SurfaceVariant.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, GyroColors.SurfaceVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onSelectSnippet(preset.snippet) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = GyroIcons.Add,
                            contentDescription = null,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = preset.label,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = GyroColors.PrimaryLight,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorDiagnosticsDrawerContent(
    parseResult: MpvConfig.Companion.ParseResult,
    lineDiagnostics: MpvConfigLineDiagnostics,
    runtimeRejectedOptions: List<MpvRejectedOption>,
    onJumpToLine: (Int) -> Unit,
    onCommentProtected: () -> Unit,
) {
    val ignoredProtected = parseResult.ignoredProtectedKeys
    val overridingUi = parseResult.overridingUiKeys
    val skippedSections = parseResult.skippedSections
    val repeatedListKeys = parseResult.repeatedListKeys
    val activeRejected = runtimeRejectedOptions.filter { it.key in parseResult.options }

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

@Composable
private fun DiagnosticRow(
    text: String,
    color: Color,
    line: Int?,
    onJumpToLine: (Int) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = GyroColors.SurfaceVariant.copy(alpha = 0.38f),
        border = BorderStroke(1.dp, GyroColors.SurfaceVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (line != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onJumpToLine(line) }
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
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
}
